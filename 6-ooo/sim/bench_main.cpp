// SPDX-License-Identifier: MIT
// C++ harness for benchmark runs on CoreSystem (D-102): load an ELF through io.memInit, run to the SimCtrl EXIT and
// print the program's output and the whole-run counters. It does what runElf in EmbenchRunSpec / BenchRunSpec does,
// cycle for cycle, without a Scala round trip per signal per cycle. One process per program, so memory starts clean.
//
// Usage: bench-sim <program.elf> [max cycles, default 80000000] [+verilator+rand+reset+2 +verilator+seed+<n>]
// +events=<file> writes one line per event: `X pc` mispredict found at execute, `D pc` redirect found at decode, and
// with +commits=<from>:<to> also `C cycle pc` for every instruction that commits in those cycles;
// +full adds `inst rd rdVal memValid memWrite memAddr memBytes memData` to each (scripts/spike-compare.py).
// +states=<file> writes how many cycles had each `CycleState` with each number of commits: `commits state cycles`
// (scripts/cycle-partition.py).
// `events:` counts ooo.csr.CoreEvents over the whole run, `region:` between the first two SimCtrl MARK writes (the timed
// region of every benchmark).
// State without a reset value starts at 0; the +verilator options start it at random instead.
// Exit status: the program's own EXIT code; 124 if it did not exit in time; 2 for a bad ELF; 3 if the
// partition events do not add up to the cycles without a commit.
#include <cinttypes>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <memory>
#include <string>
#include <unordered_map>
#include <vector>

#include "VCoreSystem.h"
#include "verilated.h"

namespace {

// Commit slot i as a line of the events file.
#define PRINT_COMMIT(i)                                                                                         \
  if (t.io_commitTrace_##i##_valid) {                                                                           \
    std::fprintf(events, "C %" PRIu64 " %08x", cycles, t.io_commitTrace_##i##_bits_pc);                         \
    if (full)                                                                                                   \
      std::fprintf(events, " %08x %u %08x %u %u %08x %u %08x", t.io_commitTrace_##i##_bits_inst,                \
                   t.io_commitTrace_##i##_bits_rd, t.io_commitTrace_##i##_bits_rdVal,                           \
                   t.io_commitTrace_##i##_bits_mem_valid, t.io_commitTrace_##i##_bits_mem_bits_write,           \
                   t.io_commitTrace_##i##_bits_mem_bits_addr, t.io_commitTrace_##i##_bits_mem_bits_bytes,       \
                   t.io_commitTrace_##i##_bits_mem_bits_data);                                                  \
    std::fputc('\n', events);                                                                                   \
  }

// `ooo.csr.CoreEvents.names`, in the same order.
const char* const kEvents[] = {"none", "commit_cycle", "commit_below_width", "serial_trap",
                               "front_empty", "rob_full", "iq_full", "lsq_full",
                               "head_dcache_miss", "head_device", "head_executing", "other",
                               "replay_load_miss", "replay_load_late", "replay_chain", "replay_fencei",
                               "misp_cond", "misp_btb", "misp_ras", "icache_miss",
                               "dcache_miss", "mshrs_busy", "order_violation", "load_forwarded"};
constexpr int kNumEvents = sizeof kEvents / sizeof *kEvents, kSerialTrap = 3, kOther = 11;  // the partition is 3 to 11
static_assert(sizeof(VCoreSystem::io_events) * 2 == kNumEvents, "the list of events is not that of CoreEvents");

// Prints the counts and whether the partition adds up to the cycles without a commit.
bool report(const char* what, const uint64_t* ev, uint64_t cycles) {
  std::printf("%s: cycles %" PRIu64, what, cycles);
  uint64_t partition = 0;
  for (int e = 1; e < kNumEvents; e++) {
    std::printf(" %s %" PRIu64, kEvents[e], ev[e]);
    if (e >= kSerialTrap && e <= kOther) partition += ev[e];
  }
  const bool exact = cycles - ev[1] == partition;
  std::printf("\npartition of %s: cycles - commit_cycle %" PRIu64 ", sum %" PRIu64 ": %s\n", what, cycles - ev[1], partition,
              exact ? "equal" : "NOT EQUAL");
  return exact;
}

// Instructions that commit in this cycle. COMMIT_WIDTH: set by scripts/build-bench-sim.sh, 2, 3 or 4.
unsigned commits(const VCoreSystem& t) {
#if COMMIT_WIDTH == 4
  return t.io_commitTrace_0_valid + t.io_commitTrace_1_valid + t.io_commitTrace_2_valid + t.io_commitTrace_3_valid;
#elif COMMIT_WIDTH == 3
  return t.io_commitTrace_0_valid + t.io_commitTrace_1_valid + t.io_commitTrace_2_valid;
#elif COMMIT_WIDTH == 2
  return t.io_commitTrace_0_valid + t.io_commitTrace_1_valid;
#else
#error "COMMIT_WIDTH must be 2, 3 or 4"
#endif
}

void step(VCoreSystem& t) {
  t.clock = 1;
  t.eval();
  t.clock = 0;
  t.eval();
}

struct Segment {
  uint32_t paddr;
  std::vector<uint8_t> bytes;  // .bss included, as zeros
};

template <typename T>
T rd(const std::vector<uint8_t>& f, size_t off) {
  if (off + sizeof(T) > f.size()) throw std::string("truncated ELF");
  T v;
  std::memcpy(&v, f.data() + off, sizeof v);
  return v;
}

std::vector<Segment> loadElf(const char* path) {
  std::ifstream in(path, std::ios::binary);
  if (!in) throw std::string("cannot open the file");
  const std::vector<uint8_t> f((std::istreambuf_iterator<char>(in)), {});
  if (f.size() < 52 || std::memcmp(f.data(), "\x7f" "ELF\x01\x01", 6) != 0) throw std::string("not ELF32 little-endian");
  const uint32_t phoff = rd<uint32_t>(f, 28);
  const uint16_t phsz = rd<uint16_t>(f, 42), phn = rd<uint16_t>(f, 44);
  std::vector<Segment> segs;
  for (int k = 0; k < phn; k++) {
    const size_t p = phoff + size_t(k) * phsz;
    if (rd<uint32_t>(f, p) != 1) continue;  // PT_LOAD
    const uint32_t off = rd<uint32_t>(f, p + 4), fsz = rd<uint32_t>(f, p + 16), msz = rd<uint32_t>(f, p + 20);
    if (size_t(off) + fsz > f.size() || msz < fsz) throw std::string("bad program header");
    Segment s{rd<uint32_t>(f, p + 12), std::vector<uint8_t>(msz, 0)};
    std::copy(f.begin() + off, f.begin() + off + fsz, s.bytes.begin());
    segs.push_back(std::move(s));
  }
  return segs;
}

}  // namespace

int main(int argc, char** argv) {
  if (argc < 2) {
    std::fprintf(stderr, "usage: %s <program.elf> [max cycles]\n", argv[0]);
    return 2;
  }
  uint64_t maxCycles = 80000000, commitFrom = 0, commitTo = 0;
  FILE* events = nullptr;
  bool full = false;
  const char* statesPath = nullptr;
  for (int i = 2; i < argc; i++)
    if (std::strncmp(argv[i], "+events=", 8) == 0) events = std::fopen(argv[i] + 8, "w");
    else if (std::strncmp(argv[i], "+states=", 8) == 0) statesPath = argv[i] + 8;
    else if (std::strncmp(argv[i], "+commits=", 9) == 0) std::sscanf(argv[i] + 9, "%" SCNu64 ":%" SCNu64, &commitFrom, &commitTo);
    else if (std::strcmp(argv[i], "+full") == 0) full = true;
    else if (argv[i][0] != '+') maxCycles = std::strtoull(argv[i], nullptr, 0);  // +verilator+... is for Verilator
  std::vector<Segment> segs;
  try {
    segs = loadElf(argv[1]);
  } catch (const std::string& e) {
    std::fprintf(stderr, "%s: %s\n", argv[1], e.c_str());
    return 2;
  }

  VerilatedContext ctx;
  ctx.commandArgs(argc, argv);
  auto top = std::make_unique<VCoreSystem>(&ctx);
  VCoreSystem& t = *top;
  t.clock = 0;
  t.io_active = 0;
  t.io_rxd = 1;
  t.io_memInit_valid = 0;
  t.io_memInit_bits_dataSide = 0;
  t.reset = 1;
  t.eval();
  step(t);
  t.reset = 0;
  t.io_memInit_valid = 1;
  for (const Segment& s : segs) {  // 64-bit entries
    const uint32_t lo = s.paddr & ~7u, pad = s.paddr - lo;
    for (size_t e = 0; e < pad + s.bytes.size(); e += 8) {
      uint64_t v = 0;
      for (size_t i = 0; i < 8; i++)
        if (e + i >= pad && e + i - pad < s.bytes.size()) v |= uint64_t(s.bytes[e + i - pad]) << (8 * i);
      t.io_memInit_bits_addr = uint32_t(lo + e);
      t.io_memInit_bits_data = v;
      step(t);
    }
  }
  t.io_memInit_valid = 0;
  t.io_active = 1;
  t.eval();

  int exitCode = -1;
  uint64_t cycles = 0, retired = 0, brExec = 0, brCommit = 0, brDecode = 0, icMiss = 0, dcMiss = 0, fetchGroups = 0, fetched = 0;
  std::unordered_map<uint64_t, uint64_t> states;  // commits << 32 | CycleState -> cycles
  uint64_t ev[kNumEvents] = {}, region[kNumEvents] = {}, regionCycles = 0;
  int marks = 0;
  while (exitCode < 0 && cycles < maxCycles && !ctx.gotFinish()) {
    if (t.io_putc_valid) std::putchar(t.io_putc_bits);
    if (t.io_exit_valid) exitCode = t.io_exit_bits;
    retired += commits(t);
    if (statesPath) states[(uint64_t(commits(t)) << 32) | t.io_cycleState]++;
    for (int w = 0; w < kNumEvents / 8; w++)
      for (uint32_t v = t.io_events[w], e = w * 8; v; v >>= 4, e++) ev[e] += v & 15;
    if (t.io_mark && ++marks <= 2) {  // counts from the cycle after the first mark to that of the second
      for (int e = 0; e < kNumEvents; e++) region[e] = ev[e] - region[e];
      regionCycles = cycles - regionCycles;
    }
    brExec += t.io_brMissExec;
    brCommit += __builtin_popcount(t.io_commitMisp);
    brDecode += t.io_brMissDecode;
    icMiss += t.io_icMiss;
    fetchGroups += t.io_fetched != 0;
    fetched += t.io_fetched;
    dcMiss += t.io_dcMiss;
    if (events) {
      if (t.io_brMissExec) std::fprintf(events, "X %08x\n", t.io_brMissExecPc);
      if (t.io_brMissDecode) std::fprintf(events, "D %08x\n", t.io_brDecodePc);
      if (cycles >= commitFrom && cycles < commitTo) {
        PRINT_COMMIT(0)
        PRINT_COMMIT(1)
#if COMMIT_WIDTH >= 3
        PRINT_COMMIT(2)
#endif
#if COMMIT_WIDTH == 4
        PRINT_COMMIT(3)
#endif
        if (full && t.io_trapTrace_valid)
          std::fprintf(events, "T %" PRIu64 " %08x %08x %08x %08x %08x\n", cycles, t.io_trapTrace_bits_pc, t.io_trapTrace_bits_inst,
                       t.io_trapTrace_bits_nextPc, t.io_trapTrace_bits_cause, t.io_trapTrace_bits_tval);
      }
    }
    step(t);
    cycles++;
  }
  std::printf("\nsim: exit %d cycles %" PRIu64 " retired %" PRIu64 " br_miss_exec %" PRIu64 " br_miss_decode %" PRIu64
              " ic_miss %" PRIu64 " dc_load_miss %" PRIu64 " violations %u"
              " fetch_groups %" PRIu64 " fetched %" PRIu64 " br_miss_commit %" PRIu64 "\n",
              exitCode, cycles, retired, brExec, brDecode, icMiss, dcMiss, t.io_violationCount, fetchGroups, fetched, brCommit);
  bool exact = report("events", ev, cycles);
  if (marks >= 2) exact &= report("region", region, regionCycles);
  if (events) std::fclose(events);
  if (statesPath) {
    FILE* f = std::fopen(statesPath, "w");
    for (const auto& s : states)
      if (f) std::fprintf(f, "%u %08x %" PRIu64 "\n", unsigned(s.first >> 32), unsigned(s.first), s.second);
    if (f) std::fclose(f);
  }
  t.final();
  return exitCode < 0 ? 124 : exact ? exitCode : 3;
}
