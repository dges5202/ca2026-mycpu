# Decision log

Every decision the student (吳東岳) makes on this project, in date order. This is the record for
the development log and the defense: what was chosen, what the alternatives were, and why.

Rules (see [`AGENTS.md`](AGENTS.md)):

- One entry per decision, appended at the bottom; never rewrite an old entry. If a decision
  changes, add a new entry that says which one it supersedes, and mark the old one `Superseded by D-NNN`.
- Record only what the student decided, in their words where possible. Options an AI proposed are
  listed as options; the reason is the student's. If the student gave no reason, write "not stated".
- Microarchitecture decisions also get an ADR in [`docs/decisions/`](docs/decisions/); link it here.

## Entry template

```markdown
## D-NNN: Short title

- Date: YYYY-MM-DD
- Status: Decided | Superseded by D-NNN
- Area: tooling | RTL | verification | comparison | synthesis | process
- Options considered: ...
- Decision: ...
- Reason: ...
- Proposed by / decided by: (e.g. options listed by Claude Code; decided by student)
- Affects: files, milestones, ADRs
```

---

## D-001: Keep Chisel for the core (no switch to Verilog)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) write the OoO core in Chisel 7 as the spec says; (b) switch to Verilog.
- Decision: (a) Chisel 7. Learning Verilog is left for later, outside this project.
- Reason: the spec requires "MyCPU in Chisel 7", and changing a requirement needs the instructor's
  approval. Student: 「這個我到時候自己學Verilog再弄好了」.
- Proposed by / decided by: spec constraint pointed out by Claude Code; decided by student.
- Affects: all RTL; `AGENTS.md` Chisel pin.

## D-002: One compiler for both cores, xPack GCC 15.2.0

- Date: 2026-12-08
- Status: Superseded by D-005
- Area: comparison
- Options considered: (a) RSD's default Ubuntu `riscv64-unknown-elf-gcc` for RSD and xPack for
  MyCPU; (b) xPack `riscv-none-elf-gcc` 15.2.0 for both; (c) Ubuntu GCC for both.
- Decision: (b) xPack `riscv-none-elf-gcc` 15.2.0 (`~/riscv/toolchain`, multilib `rv32im/ilp32`)
  for MyCPU and RSD. RSD is pointed at it with `RSD_GCC_PATH` / `RSD_GCC_PREFIX`.
- Reason: the spec requires one GCC version and one flag set for both cores; xPack is already the
  Lab 3 compiler.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: `docs/05-toolchain.md` §2, `third_party/rsd` setup (`MySetEnv.sh`), M0, M6.

## D-003: Set RSD up directly in WSL, not in its dev container

- Date: 2026-12-08
- Status: Decided
- Area: tooling
- Options considered: (a) RSD's Docker dev container (`./RunContainer.sh`); (b) manual setup in
  WSL Ubuntu-24.04 with `Processor/Tools/SetEnv/MySetEnv.sh`.
- Decision: (b) manual setup in WSL, sharing Verilator 5.054, Python and xPack GCC with MyCPU.
- Reason: everything in one place is more convenient (student: 「直接裝WSL」).
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: `docs/05-toolchain.md` §2, M0.

## D-004: Install Vivado in WSL

- Date: 2026-12-08
- Status: Decided (version still open)
- Area: synthesis
- Options considered: (a) Vivado on Windows; (b) Vivado in WSL Ubuntu-24.04.
- Decision: (b) Vivado in WSL, so all tools live in WSL. The version is not chosen yet; all three
  designs (RSD default, MyCPU RSD-matched, best MyCPU) must use the same version and flow.
- Reason: keep everything in WSL for convenience (student: 「都扔在WSL 這樣方便」).
- Proposed by / decided by: options listed by Claude Code; decided by student. Setup to be done
  with Cursor.
- Affects: `docs/05-toolchain.md` §5, M9.

## D-005: Same Ubuntu RISC-V GCC + picolibc for MyCPU and RSD (supersedes D-002)

- Date: 2026-12-08
- Status: Decided
- Area: comparison
- Options considered: (a) patch RSD Makefiles off `picolibc.specs` and keep xPack newlib;
  (b) Ubuntu `riscv64-unknown-elf-gcc` + picolibc for RSD harness only, xPack for MyCPU comparison
  software; (c) Ubuntu `riscv64-unknown-elf-gcc` + picolibc for **both** cores' comparison builds.
- Decision: (c). Term-project comparison software for MyCPU OoO and RSD uses the same Ubuntu
  packages: `gcc-riscv64-unknown-elf` (+ binutils) and `picolibc-riscv64-unknown-elf`. RSD
  `MySetEnv.sh` uses `RSD_GCC_PATH=/usr/bin`, `RSD_GCC_PREFIX=riscv64-unknown-elf-`. Lab 3
  MyCPU may keep xPack for course labs; it is outside this comparison freeze.
- Reason: student wants the DUT and the control group on the same environment
  (「讓我的東西與對照組採用相同的環境 所以可能要選3」).
- Proposed by / decided by: options listed by Cursor after the picolibc blocker; decided by student.
- Affects: supersedes D-002; `MySetEnv.sh`, `scripts/ooo-env.sh`, `docs/05-toolchain.md`,
  `third_party/README.md`, M6 software freeze.

## D-006: Vivado ML 2024.2 (Linux) for all three designs

- Date: 2026-12-08
- Status: Decided (installer download pending AMD export-control clearance)
- Area: synthesis
- Options considered: (a) Vivado 2019.2 as in old RSD templates; (b) Vivado ML **2024.2** on
  Ubuntu 24.04; (c) Vivado ML 2025.1.
- Decision: (b) **Vivado ML Standard 2024.2**, Linux Unified Installer
  `FPGAs_AdaptiveSoCs_Unified_2024.2_1113_1122_Lin64.bin`. Install **Vivado only** (not full
  Vitis), devices **Zynq-7000** only, under `~/.local/opt/Xilinx` (so
  `RSD_VIVADO_ROOT=$HOME/.local/opt/Xilinx/Vivado/2024.2`). Use this **same** version/flow for
  RSD default, MyCPU RSD-matched, and best MyCPU. Continues D-004 (WSL install).
- Reason: official Ubuntu 24.04 support; enough for `xc7z020` post-impl; student confirmed the
  2024.2 download page and the `..._Lin64.bin` installer name.
- Proposed by / decided by: version recommended by Cursor; page/installer confirmed by student
  (「這個嗎?」). Download currently blocked by AMD export regulations; student emailed AMD and
  will resume install when cleared.
- Affects: `docs/05-toolchain.md` §5 / §7.3, `docs/06-vivado-install.md`, `scripts/ooo-env.sh`,
  RSD `MySetEnv.sh`, M9.

## D-007: Finish Lab 3 T4 pipeline before ADR-0001 / M1; vendor T1–T3 now

- Date: 2026-12-08
- Status: Superseded by D-018 (number collision: this process entry and item A both used D-007)
- Area: process
- Options considered: (a) choose ADR-0001 and start M1 sbt now; (b) wait until Lab 3 **T4
  pipeline** is written, meanwhile `git init`, RSD freeze patch, and copy completed T1–T3
  reusable modules into `vendor/mycpu-lab3/`.
- Decision: (b). Do not finalize ADR-0001 or start the OoO Chisel skeleton until the student
  finishes the Lab 3 pipeline. Proceed with git + RSD patch + vendor snapshot of done pieces
  (UART, CLINT, HPM, mul/div, CSR file, co-sim helpers, lint.vlt, hpm-events doc).
- Reason: student: Lab 3 pipeline not started yet, will finish in the next days; 「應該要先等我
  把我的pipeline寫完」; 「可以留的就搬過來」.
- Proposed by / decided by: plan aligned with Claude’s next-step note; decided by student.
- Affects: `vendor/mycpu-lab3/`, `notes/learning/baseline-mycpu.md`, defers ADR-0001 and M1;
  recovery/replay ADRs still deferred to M2/M4. **Renumbered to D-018** so item A keeps D-007
  (aligned with `docs/01-architecture.md` §6).

## D-007: Unified physical register file (item A)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) unified physical register file (R10000 / RSD style); (b) results kept in the ROB and copied to the architectural file at commit (P6 style).
- Decision: (a) unified PRF.
- Reason: not stated (student: 「A統一」). Option list and the note that RSD-matched needs 64 physical registers came from Claude Code's draft `docs/01-architecture.md` §4.2.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: rename, PRF, `docs/01-architecture.md` §4.2, M2.

## D-008: Recover from mispredictions with a ROB walk first (item B)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) ROB walk (RSD default, `RECOVERY_FROM_RRMT = FALSE`); (b) copy the commit map once the branch reaches the ROB head; (c) rename-map checkpoints per branch.
- Decision: (a) ROB walk first (student: 「B先走ROB」). "First" leaves room for checkpoints later; that would be a new entry.
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: rename, ROB, recovery; ADR to be written (M2); misprediction-penalty measurement.

## D-009: Issue-queue wakeup by CAM tag compare (item C)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) CAM tag compare on broadcast physical-register tags; (b) dependency matrix (RSD `ProducerMatrix`).
- Decision: (a) CAM (student: 「C CAM」). The issue queue itself stays unified, 16 entries, as in RSD.
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: `IssueQueue`, M4. Differs from RSD; list under "cannot match / differs" in `docs/02-rsd-matched-params.md` if it changes timing.

## D-010: Oldest-first select (item D)

- Date: 2026-12-08
- Status: Superseded by D-023
- Area: RTL
- Options considered: (a) oldest first (age-based); (b) position-based priority.
- Decision: (a) oldest first (student: 「D 最舊的」).
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: `IssueQueue` select logic, M4.

## D-011: Load-miss replay squashes everything issued after the load (item E)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) selective replay of dependents (and their dependents); (b) replay everything issued after the load, as RSD does.
- Decision: (b) (student: 「E 全部」). Replays counted by cause (spec).
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: scheduler, replay queue, M4; ADR to be written (spec asks to state the replay scheme).

## D-012: Full RAS snapshot for recovery (item F)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) save the top pointer (and top entry) per branch; (b) save a snapshot of the whole RAS per branch.
- Decision: (b) whole-RAS snapshot (student: 「F 我是想要整個快照欸」). Claude Code had suggested (a); the student chose (b).
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: RAS, branch metadata carried down the pipeline, M2. Snapshot size grows with RAS depth (4 entries × 32 bit + pointer for RSD-matched).

## D-013: 3-cycle pipelined multiplier (item G, multiplier)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: 2-stage or 3-stage pipelined multiplier.
- Decision: 3 stages (student: 「G 3cycle」). RSD v1.2.0 also uses 3 (`MULDIV_STAGE_DEPTH = 3` in `BasicTypes.sv`), so RSD-matched matches.
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: complex pipe, M4.

## D-014: Divider with early termination instead of a fixed 32 iterations (item G, divider)

- Date: 2026-12-08
- Status: Superseded by D-017
- Area: RTL
- Options considered: (a) T2's iterative divider as is: fixed 32 iterations, 34 cycles with the steps before and after; (b) an "aligned" divider that skips the leading zero bits so small operands finish sooner, at the cost of a variable latency.
- Decision: (b) (student: 「我們如果採用對齊除法 不用固定32次 應該可以降低除法的cycle數 但是缺點就是指令cycle數不固定 看大小」).
- Reason: fewer cycles per divide on typical operands; the student accepts the variable latency.
- Proposed by / decided by: idea and decision by the student.
- Notes from Claude Code (not part of the decision):
  - RSD v1.2.0 already does this: its `QuickDivider` (`Primitives/Divider.sv`) counts the significant bits of the operands, so a variable-latency divider is closer to RSD than a fixed 34-cycle one.
  - The spec says "T2's iterative divider behind a handshake". Building (b) from T2's divider and keeping the valid/ready handshake looks consistent with that, but it is a reading of the spec; ask the TA if unsure.
  - The scheduler must not assume a fixed divide latency: the result wakes dependents only when the divider raises done.
- Affects: complex pipe, M4.

## D-015: Ordering violation recovers from the violating load (item H)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) re-execute from the violating load; (b) flush everything after the store.
- Decision: (a) from the load (student: 「H 從load重來」).
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: LSQ, recovery, M5.

## D-016: Front-end and pipeline depth as in RSD (item I)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) RSD's stage split (NextPC, Fetch, Decode, Rename, Dispatch, Schedule, Issue/RegRead, Execute, Writeback, Commit); (b) a shallower pipeline.
- Decision: (a) as RSD (student: 「I 照RSD」). Depth stays a Scala parameter.
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: all stages, `docs/01-architecture.md` §3, M1.

## D-017: Divider choice deferred to M4 (revises D-014)

- Date: 2026-12-08
- Status: Superseded by D-059
- Area: RTL
- Options considered: (a) keep T2's iterative divider as is (fixed 32 iterations, 34 cycles);
  (b) early-termination ("aligned") divider with variable latency, built from T2's divider (D-014).
- Decision: not final yet. The student still prefers (b) for its lower cycle count, but the term
  project starts from MyCPU, whose divider today is the fixed (a), and the spec names "T2's iterative
  divider". Decide when the complex pipe is built (M4). Until then, design the scheduler so divide
  latency is not assumed fixed (wake dependents on the divider's done signal), which works for both.
- Reason: student: 「我們如果是要從myCPU改 那邊目前不是這樣 所以就不好說 到時候再看看」.
- Proposed by / decided by: deferral by the student; the "design for both" note is Claude Code's.
- Affects: supersedes D-014's status; complex pipe, M4.

## D-018: Finish Lab 3 T4 before ADR-0001 / M1; vendor T1–T3 (renumbers process D-007)

- Date: 2026-12-08
- Status: Decided
- Area: process
- Options considered: same as the process entry formerly numbered D-007.
- Decision: Wait until Lab 3 **T4 pipeline** is done before finalizing ADR-0001 or starting M1;
  meanwhile keep git hygiene, RSD freeze patch, and `vendor/mycpu-lab3/` from completed T1–T3.
- Reason: same as superseded process D-007; renumber agreed by student (「OK 我同意 3」) so
  architecture item A retains D-007 and this process decision is D-018.
- Proposed by / decided by: collision fix proposed by Cursor; approved by student.
- Affects: supersedes the *number* of the process D-007 entry; `PROGRESS.md`,
  `notes/learning/baseline-mycpu.md`, M1 hold.

## D-019: Back-to-back wakeup with bypass

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) back-to-back: broadcast the producer's tag when it is selected/issued,
  timed by its known latency (ALU 1, MUL 3), and feed the consumer through the bypass network;
  (b) broadcast only after Writeback has written the PRF, consumer reads the PRF next cycle
  (2 to 3 extra cycles per dependence).
- Decision: (a) back-to-back (student: 「好 我同意背靠背」).
- Reason: not stated beyond agreeing. The question came from an external review (Gemini) the student
  relayed; the options and the recommendation came from Claude Code (`docs/01-architecture.md` 6.1(7)).
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Consequences noted by Claude Code: wakeup point is select/issue, not Writeback; consistent with
  D-011 (speculative load wakeup); needs a bypass network into RegRead/Execute; the divider (D-017)
  cannot use a fixed latency and wakes dependents on its done signal; the wakeup-select loop is the
  timing risk in 6.1(6).
- Affects: scheduler, bypass network, M4.

## D-020: Bypass scope as in RSD; full bypass as an optional comparison

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) as RSD: bypass sources integer EX, integer WB, memory MA, memory WB
  (`RegisterFile/BypassController.sv`), no bypass from the complex (mul/div) pipe; (b) full bypass:
  (a) plus complex-pipe results; (c) fewer sources (integer EX only).
- Decision: (a) for the design and for RSD-matched. (b) is kept as an optional parameter, to be
  compared against (a) if time allows (student: 「我感覺是a b可以如果有時間 用來做對照」).
- Reason: (a) matches RSD; (b) is a candidate improvement to measure, not a default.
- Proposed by / decided by: options listed by Claude Code from RSD source; decided by student.
- Affects: bypass network, scheduler wakeup latencies (complex-pipe consumers wait for the PRF write
  under (a)), M4; optional attribution experiment after M6.

## D-021: Age tags with a wrap bit for circular queues

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) index plus one wrap bit that flips on every wrap-around (compare two tags
  without the head pointer); (b) RSD style: range check of an index against the head and tail
  pointers (`RenameLogic/ActiveListIndexTypes.sv`, `SelectiveFlushDetector`).
- Decision: (a) wrap bit (student: 「我的選擇就是折返位元」).
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Details (Claude Code's proposal, adopted with the choice): every instruction carries a ROB age tag
  (6-bit index + wrap bit for 64 entries) from dispatch; all flush checks use one compare function.
  LQ/SQ use the same scheme: a load records the SQ tail at dispatch (older stores for forwarding),
  a store records the LQ tail (younger loads for violation checks).
- Affects: ROB, LQ, SQ, IQ, recovery (6.1(1) "one flush-range representation"), M2-M5.

## D-022: Age matrix for issue-queue age order

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (a) age matrix (N x N bits, row i col j = "i is older than j", set at
  dispatch); (b) comparator tree over the entries' age tags; (c) collapsing (compacting) queue.
- Decision: (a) age matrix (student: 「年齡矩陣」).
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Notes: 16 x 16 = 256 flip-flops for RSD-matched; picking two oldest per cycle for two ALUs needs
  deeper logic than picking one.
- Affects: `IssueQueue` select, M4. Used by the oldest-first policy of D-023.

## D-023: Select policy is a parameter: RSD's picker for RSD-matched, oldest-first as an improvement (revises D-010)

- Date: 2026-12-08
- Status: Decided
- Area: RTL / comparison
- Context: RSD's select is not oldest-first. It picks by position and interleaves the queue between
  the two integer pipes (`Scheduler/SelectLogic.sv`, `InterleavedPicker`; its comment says this
  trades a little performance for less complexity). D-010 (oldest-first) would make RSD-matched
  differ from RSD.
- Options considered: (a) make the select policy a parameter: RSD-matched uses RSD's position-based
  interleaved picker, other configurations may use oldest-first; (b) keep D-010 for every
  configuration and list the difference under "cannot match".
- Decision: (a) now; oldest-first select (via the D-022 age matrix) is recorded as an improvement
  to evaluate against RSD-matched (student: 「可以 先A 然後把B這個 寫說是可以改進的部分」).
  Claude Code's reading of "B" here is "oldest-first as an improvement item"; correct this entry
  with a new one if that reading is wrong.
- Reason: keep RSD-matched faithful to RSD; oldest-first becomes a measurable improvement.
- Proposed by / decided by: mismatch found and options listed by Claude Code; decided by student.
- Affects: supersedes D-010; `IssueQueue` select; `docs/02-rsd-matched-params.md`; attribution list
  (extra item beyond the spec's four); M4, M7.

## D-024: Hybrid flow control: global stall/clear in the core pipeline, ready/valid at variable-latency boundaries

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: (1) global stall/clear from a central controller (T4 hazard unit style; RSD
  `Controller`); (2) ready/valid back-pressure (`Decoupled`) between every pair of stages;
  (3) hybrid: (1) inside the core pipeline from Fetch to Commit, (2) at variable-latency
  boundaries (I$, D$, bus, memory, divider, devices).
- Decision: (3) hybrid (student: 「好 我選混合型」).
- Reason: not stated beyond the choice. Claude Code's explanation listed: matches D-016 (pipeline as
  RSD) and the T4 hazard-unit model; stall causes stay in one place, which helps the cycle-accounting
  partition; variable-latency units and the spec's divider handshake fit ready/valid.
- Proposed by / decided by: options and recommendation by Claude Code; decided by student.
- Affects: every module interface (`docs/07-implementation-outline.md` section 4), a central
  controller module, Hpm partition, M1.

## D-025: sbt project at the repository root (ADR-0001)

- Date: 2026-12-08
- Status: Decided
- Area: process / RTL
- Options considered: (a) the term-project root is the sbt project, sources in `src/main/scala/ooo/...`;
  (b) a separate sbt project under `rtl/`; (c) inside the Lab 3 tree `ca2026-mycpu` (rejected in
  ADR-0001: mixes graded lab gates with the term project).
- Decision: (a) root sbt project (student: 「1a」). Lab 3 code is copied in with provenance (already
  under `vendor/mycpu-lab3`, done by Cursor); T4 is copied in after the student finishes it.
  D-018's order stands: building M1 waits for T4; only the layout is fixed now.
- Reason: not stated beyond the choice; Claude Code's note was that sbt, Verilator and tests all run
  from one root.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: ADR-0001 (now Accepted), `rtl/` placeholder (to be retired or kept for notes), M1.

## D-026: Physical register file as a flip-flop array first; evaluate with Vivado later

- Date: 2026-12-08
- Status: Decided
- Area: RTL / synthesis
- Options considered: (a) register array (`Reg(Vec(physRegs, UInt(32.W)))`), any number of ports;
  (b) Live Value Table multiport RAM, as RSD (`Primitives/RAM.sv`, `DistributedMultiPortRAM`);
  (c) XOR-based multiport RAM.
- Decision: (a) first, kept behind a parameter; evaluate area/timing with Vivado before deciding on
  (b) or (c) (student: 「可以 先A 然後再用vivado做評估」).
- Reason: get the function right first; judge the cost with real Vivado numbers.
- Proposed by / decided by: options and recommendation by Claude Code; decided by student.
- Affects: `exec/Prf`, `docs/01-architecture.md` 6.1(5), M4, M9.

## D-027: RSD-matched copies RSD's branch prediction exactly, except RAS recovery (BP-1)

- Date: 2026-12-08
- Status: Decided
- Area: RTL / comparison
- Options considered: (a) copy RSD's prediction behavior exactly: 1024-entry BTB with a 4-bit
  partial tag and a 13-bit target field, BTB written only on taken branches, gshare 2048 x 2-bit
  with RSD's index (10-bit history XORed into the high index bits), history advanced only on BTB-hit
  conditional branches, weakly-taken reset, RAS used at decode; (b) copy with partial improvements.
- Decision: (a) copy exactly (student: 「1.照抄」). The only intended difference is that our RAS is
  restored on misprediction (spec requirement; D-012 full snapshot).
- Reason: not stated; Claude Code's note was that an exact copy makes the "tie" baseline measurable.
- Proposed by / decided by: options listed by Claude Code from RSD source (`docs/08-branch-prediction.md` 2); decided by student.
- Affects: `frontend/` (Btb, Gshare, Ras placement), RSD-matched config, M2.

## D-028: Order branch-prediction improvements only after measuring RSD (BP-2)

- Date: 2026-12-08
- Status: Decided
- Area: comparison / process
- Options considered: (a) fix an order now (Claude Code's tentative: return prediction at fetch,
  TAGE, checkpoint recovery, decode-stage prediction for BTB misses); (b) measure RSD's conditional,
  BTB and RAS mispredictions first (M6), then order the improvements.
- Decision: (b) measure first (student: 「2.先量好了」).
- Reason: not stated beyond the choice.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: `docs/08-branch-prediction.md` 4, M6, M7.

## D-029: PHT update timing as RSD for now (BP-3)

- Date: 2026-12-08
- Status: Decided
- Area: RTL
- Options considered: update the PHT from executed branches (RSD) or at commit.
- Decision: same as RSD for now; revisit later (student: 「3.OK 先跟RSD相同 之後再說」).
- Reason: not stated.
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: `frontend/Gshare`, M2. Whether RSD also updates from wrong-path branches is still to be
  checked in its source.

## D-030: TAGE table layout decided later (BP-4)

- Date: 2026-12-08
- Status: Superseded by [D-041](#d-041-tinytage-4-kbit-layout--first-rsd-probe-coremark-regresses) (4 Kbit layout + RSD probe)
- Area: RTL
- Options considered: choose TAGE table count, sizes and history lengths now, or after BP-1/BP-2.
- Decision: deferred at the time (student: 「4.OK」). Constraint: same-storage vs gshare = 4 Kbit.
- Follow-up: D-041 chose Base512+T1/T2/T3 and measured on RSD.
- Proposed by / decided by: suggestion by Claude Code; agreed by student.
- Affects: `frontend/Tage`, M7.

## D-031: Indirect-jump predictor listed as a stretch goal only (BP-5)

- Date: 2026-12-08
- Status: Decided
- Area: RTL / scope
- Options considered: build an indirect-jump predictor (ITTAGE or history-indexed) or not.
- Decision: not planned; listed in the plan as a stretch goal that is not expected to be reached
  (student: 「5.這個難度應該太高 我感覺做不到 可以寫在預計 但是應該達不到」).
- Reason: too difficult for the time available (student's judgment).
- Proposed by / decided by: options listed by Claude Code; decided by student.
- Affects: `docs/08-branch-prediction.md` 4 item 8; MILESTONES optional list.

## D-032: While waiting on Lab T4, probe BP fixes by patching RSD (not MyCPU)

- Date: 2026-12-08
- Status: Decided
- Area: process / comparison
- Options considered: (a) only docs until T4; (b) use stock RSD benches + optional one-at-a-time
  SystemVerilog experiment patches under `comparison/rsd-patches/experiments/` to rank BPW items
  before MyCPU M1; (c) start MyCPU Chisel BP without T4.
- Decision: (b). MyCPU M1 / OoO pipeline still waits on T4 ([D-018](decision.md)). RSD remains
  the experiment vehicle; freeze patch stays the control; experiments never redefine RSD-matched.
- Reason: student: 「先做非RTL的事情…先把東西插在RSD上面看效果? 分支預測之類的可以先走?」then
  「都可以 你決定」.
- Proposed by / decided by: options framed by Cursor; decided by student (delegate first pick).
- Affects: `comparison/rsd-patches/experiments/`, `scripts/rsd-*.sh|py`, `comparison/results/`,
  advances the spirit of D-028 without waiting for M6 on MyCPU.

## D-033: First RSD BP experiment is BPW-3 (BTB tag 4→8); full RAS restore later

- Date: 2026-12-08
- Status: Decided
- Area: comparison
- Options considered: (a) BPW-7 full RAS snapshot restore first; (b) BPW-3 widen BTB tag first;
  (c) BPW-6 fetch-time RAS first.
- Decision: (b) first. BPW-7 needs recovery plumbing into `DecodedBranchResolver` (no RAS
  snapshot on `BranchPred` today) — defer as the next experiment once the harness exists.
  BPW-3 is a one-parameter change (`BTB_TAG_WIDTH`), rebuild, and A/B on CoreMark/Dhrystone;
  baseline already shows large `br@decode` MPKI on those suites.
- Reason: student delegated the first pick (「都可以 你決定」); Cursor chose lowest-risk
  measurable experiment that matches the baseline pain (decode-detected misses).
- Proposed by / decided by: Cursor; authority from student's delegation under D-032.
- Affects: `comparison/rsd-patches/experiments/BPW-3-btb-tag8.patch`, results tables.
- Follow-up: BPW-3 showed **no gain**; BPW-7 run as D-034.

## D-034: Second RSD BP experiment — BPW-7 RAS snapshot restore (mixed IPC)

- Date: 2026-12-08
- Status: Decided (experiment completed)
- Area: comparison
- Options considered: after BPW-3 null result, (a) BPW-7 RAS restore; (b) BPW-6 fetch-time RAS;
  (c) stop probing until T4.
- Decision: (a). Implement full RAS snapshot on `BranchPred`/`BranchResult` and restore on
  execute mispredict; measure CoreMark/Dhrystone; revert RSD afterward. Student asked to keep
  going while T4 takes 1–2 days (「就繼續 我的T4還要大概一到兩天」).
- Result: CoreMark/MHz **+0.8%**; Dhrystone DMIPS/MHz **−4.0%** with higher br / br@decode MPKI.
  See `comparison/results/rsd-bpw7-ras-restore.md`.
- Implication: MyCPU still must restore RAS (spec / D-012 / D-027); do not count on restore
  alone to beat RSD geo-mean. Next probe: BPW-6 or restore+fetch-RAS.
- Proposed by / decided by: Cursor under D-032 delegation.
- Affects: `comparison/rsd-patches/experiments/BPW-7-ras-restore.patch`, results, BPW table.
- Follow-up: combined with fetch-time RAS as D-035.

## D-035: Third RSD BP experiment — BPW-6 fetch RAS + BPW-7 restore (both suites up)

- Date: 2026-12-08
- Status: Decided (experiment completed)
- Area: comparison
- Context: BPW-7 alone regressed Dhrystone; student still on T4 for ~1–2 days — continue RSD probes.
- Decision: Implement fetch-time RAS for BTB-marked returns on top of BPW-7; measure; revert.
- Result: vs freeze default — CoreMark/MHz **+1.21%**, Dhrystone DMIPS/MHz **+1.90%**;
  Dhrystone br@decode MPKI **−38%**. See `comparison/results/rsd-bpw6-7-fetch-ras.md`.
- Implication for MyCPU: after RSD-matched, prioritize **fetch-time RAS together with RAS
  restore** as an early attribution win (ahead of BTB tag widen).
- Proposed by / decided by: Cursor under D-032.
- Affects: `comparison/rsd-patches/experiments/BPW-6-7-fetch-ras.patch`, BPW table, M7 ordering notes.

## D-036: RSD BPW-4 BTB allocate-on-not-taken — regression (do not use alone)

- Date: 2026-12-08
- Status: Decided (experiment completed)
- Area: comparison
- Decision: Try allocating BTB on not-taken conditionals with stored taken-target (BPW-4 variant).
- Result: CoreMark **−4.7%**, Dhrystone **−0.5%**. Weak-taken PHT init makes new BTB hits
  predict Taken incorrectly. See `comparison/results/rsd-bpw4-btb-alloc-nt.md`.
- Implication: skip for MyCPU unless PHT policy changes.
- Proposed by / decided by: Cursor under D-032.
- Affects: experiment patch + leaderboard.

## D-037: RSD BPW-1 filter wrong-path PHT/BTB updates — CoreMark up

- Date: 2026-12-08
- Status: Decided (experiment completed)
- Area: comparison
- Decision: On mispredict bundles, only mispredicted ops update PHT/BTB; discard pending queues.
- Result: CoreMark **+1.11%**, Dhrystone **−0.36%**. See
  `comparison/results/rsd-bpw1-no-wrongpath-update.md`.
- Implication: optional cheap knob **as an alternative**, not a default stack on fetch-RAS
  (see D-038). Leaderboard #2 behind BPW-6+7 when measured alone.
- Proposed by / decided by: Cursor under D-032.
- Affects: experiment patch + leaderboard.

## D-038: RSD BPW-6+7+1 stack is not additive (CoreMark regresses vs BPW-6+7)

- Date: 2026-12-08
- Status: Decided (experiment completed)
- Area: comparison
- Decision: Manually merge BPW-1 onto BPW-6+7 (`BTB.sv` conflict); measure stack.
- Result: CoreMark **+0.40%** / Dhrystone **+1.97%** vs freeze — **worse CoreMark than
  BPW-6+7 alone (+1.21%)**. See `comparison/results/rsd-bpw6-7-1-stack.md`.
- Implication: MyCPU should not blindly compose BPW-1 with fetch-RAS; prefer BPW-6+7 first;
  BPW-1 remains a solo/alternate lever (or redesign to commit-time update).
- Proposed by / decided by: Cursor under D-032.
- Affects: leaderboard + MyCPU BP priority; stacked patch kept for reproduction.

## D-039: RSD BPW-2 PHT RMW — modest CoreMark only

- Date: 2026-12-08
- Status: Decided (experiment completed)
- Area: comparison
- Decision: Re-read live PHT counter on update (`RegisterMultiPortRAM` + extra read ports;
  registered pred view for timing).
- Result: CoreMark **+0.72%**, Dhrystone **−0.32%**. See
  `comparison/results/rsd-bpw2-pht-rmw.md`.
- Implication: behind fetch-RAS and solo BPW-1; low priority for MyCPU (and needs a
  BRAM-friendly delayed-RMW if ported).
- Proposed by / decided by: Cursor under D-032.
- Affects: experiment patch + leaderboard.

## D-040: Longer CoreMark (10 iters) confirms BPW-6+7 ranking

- Date: 2026-12-08
- Status: Decided (measurement completed)
- Area: comparison
- Decision: Re-run freeze vs BPW-6+7 at CoreMark `ITERATIONS=10` via
  `scripts/rsd-run-coremark-iters.sh` (score from RSD mcycle line; serial.ref stays ITER=1).
- Result: freeze 3.093 / BPW-6+7 **3.128** → **+1.14%** (1-iter was +1.21%); br@decode MPKI
  −18%. See `comparison/results/rsd-bpw6-7-cm10.md`.
- Implication: leaderboard #1 is not a 1-iter fluke; optional 10-iter when quoting steadier
  numbers. Embench still open.
- Proposed by / decided by: Cursor under D-032.
- Affects: leaderboard note + script.

## D-041: TinyTAGE 4 Kbit layout + first RSD probe (CoreMark regresses)

- Date: 2026-12-08
- Status: Decided (layout + first measurement; **scores provisional** — see D-042)
- Area: comparison / BP-4 (closes D-030 deferral for the 4 Kbit point)
- Decision: Base 512×2 + T1 128×12 (h=5) + T2/T3 64×12 (h=15/44) = **4096 bit**; GH=44;
  replace gshare via `USE_TAGE` for the probe.
- Result: CoreMark **−14.4%**, Dhrystone **+2.1%** vs freeze gshare. See
  `comparison/results/rsd-bpw8-tage4k.md`.
- Implication: same-storage TAGE is **not** an easy IPC win on RSD/CoreMark; keep for
  attribution paper data; MyCPU priority stays fetch-RAS (BPW-6+7). Optional later: retune
  base size / 16–64 Kbit.
- Proposed by / decided by: Cursor under D-032 (student previously deferred layout to later).
- Affects: experiment patch, leaderboard, `docs/08-branch-prediction.md` BPW-8 / BP-4.

## D-042: Freeze RSD memory latency fluctuation to 1 (fixed delay)

- Date: 2026-12-08
- Status: Decided (re-run **complete**)
- Area: comparison
- Options considered: keep range 10 (RSD default); set to 1 (spec fixed delay); change base
  `MEMORY_*_PROCESS_LATENCY` as well.
- Decision: Set `MEM_LATENCY_SIM_LATENCY_FLUCTUATION_RANGE = 1` in
  `Processor/Src/Memory/MemoryTypes.sv` and fold into
  `comparison/rsd-patches/0001-ca2026-freeze.patch`. Leave base process latencies unchanged.
  With range 1, the simulator always pops at count 0 → **0 extra** cycles (deterministic).
- Re-run: every BPW + freeze under fixed latency; each passed `test/level-1/run`. New baseline
  CM **3.177** / Dhry **2.476**. Leaderboard regenerated
  ([`rsd-bp-experiments-leaderboard.md`](comparison/results/rsd-bp-experiments-leaderboard.md));
  old random-latency numbers kept as “superseded”.
- Key corrections vs random-latency table: BPW-7 Dhry −4% → **+0.25%** (noise);
  BPW-2 +0.7% → **−0.93%** (noise); BPW-6+7 still #1 (**+0.74% / +2.10%**); BPW-8 still loses.
- Follow-up: fair IPC instrumentation in [D-043](#d-043-fair-ipc-via-minstret-in-rsd-bench-ports).
- Reason: Claude Code review; student approved (「動手」).
- Proposed by: Claude Code; decided by student; applied by Cursor.
- Affects: freeze patch; all BP re-runs; leaderboard.

## D-043: Fair IPC via minstret in RSD bench ports

- Date: 2026-12-08
- Status: Decided (instrumentation done; full BPW re-run under 0002 still optional)
- Area: comparison
- Decision: Patch CoreMark / Dhrystone ports to read `minstret` with `mcycle` in the timed
  region; extend serial + `RunTest.py` to print `Fair IPC (Δminstret/Δmcycle)`. Patch file
  `comparison/rsd-patches/0002-ca2026-bench-minstret.patch` (apply on top of freeze).
- Baseline (freeze+0002): CoreMark IPC **0.949**, Dhrystone IPC **1.433**. See
  `comparison/results/rsd-fair-ipc-fixedlat.md`.
- Spot-check BPW-6+7: CM IPC **+0.09%**, Dhry IPC **−0.91%** vs that baseline — do not
  overturn D-042 mcycle ranking until a full suite re-run under 0001+0002.
- Counters remain 32-bit on RSD; MyCPU uses 64-bit high/low/high per spec.
- Proposed by / decided by: Cursor (ordered pre-T4 work); student 「照順序開始執行」.
- Affects: bench ports, RunTest.py, extract/run scripts, comparison results.

## D-044: Code-layout noise floor via .text padding (freeze)

- Date: 2026-12-08
- Status: Decided (measured)
- Area: comparison methodology
- Decision: Under freeze (no RTL change), insert `.skip N` after `_end` in `rsd-crt.s` for
  **N ∈ {0,4,8,16,32,64}** (PC_GOAL stays @ 0x1004) and re-run CoreMark + Dhrystone. Observed
  score/IPC spread is the **layout noise floor** (~**±2.1%** on both suites). Later BP /
  µarch deltas **smaller than ~2%** on a single 1-iter run are **not** claimed as wins.
- Result: see [`comparison/results/rsd-pad-noise.md`](comparison/results/rsd-pad-noise.md).
  Notable: D-042 BPW-6+7 CM **+0.74%** is **inside** this floor; Dhry **+2.10%** is at the edge.
  BPW-4 / BPW-8 large regresses remain outside the floor.
- Tool: `scripts/rsd-run-pad-noise.sh`.
- Proposed by: Claude Code review; student forwarded; Cursor executed.
- Affects: leaderboard interpretation; M6 fair comparison checklist; raise bar for “IPC win”.

## D-045: Longer CoreMark for BP / TAGE; do not abandon TAGE on 1-iter data

- Date: 2026-12-08
- Status: Decided (CM×10 measured)
- Area: comparison / BP
- Decision: Prefer **≥10 CoreMark iterations** when ranking predictors (warm-up). Do **not**
  drop TAGE from the plan — spec requires same-storage TAGE vs gshare attribution — but do
  **not** expect 1-iter warm-up alone to flip TinyTAGE into a win.
- Result (freeze vs BPW-8 @ CM×10, fixed lat): freeze **3.200** / IPC **0.960** → TAGE
  **2.711** / IPC **0.813** → **−15.3%** (worse than 1-iter −7.55%). Same timed `instret`,
  more cycles. See `comparison/results/rsd-bpw8-tage4k-cm10.md`. Outside D-044 ~2% floor.
- Implication: TinyTAGE@4Kbit as implemented is a real regress on CoreMark; keep for
  attribution / retune (16–64 Kbit or better tables), not as default IPC win. P1 remains
  fetch-RAS (still subject to D-044 noise bar + Embench).
- Proposed by: Claude Code; student forwarded; Cursor measured.
- Affects: BPW-8 interpretation; `docs/08` §10; leaderboard footnotes.

## D-046: Embench required for comparison breadth

- Date: 2026-12-08
- Status: Decided (size/link probe done; timed runs pending)
- Area: comparison
- Decision: CoreMark + Dhrystone alone are **insufficient**. Embench-IoT (`embench-1.0` @
  `0466a18`, see `bench/embench.md`) is in-scope for geo-mean reporting; soft-float benches
  stay a separate group.
- Size probe: link 15 integer benches with RSD crt/loader/`rsd-ld.script` (32 KiB ROM region) —
  **all OK**; largest ROM load wikisort ~29.6 KiB. Soft-float (cubic/minver/nbody/st) still
  excluded. See `comparison/results/rsd-embench-size.md`.
- Timed baseline (`comparison/results/rsd-embench-run.md`):
  - **15/15 integer** — geo-mean fair IPC **0.825** (lowest nsichneu **0.149**)
  - **4/4 soft-float** — geo-mean **0.587**; needs `-lm` + full-ROM `rsd-ld-embench.script`
    (32 KiB cap overflows with libm)
- Harness: `bench/embench-rsd/`, `scripts/rsd-run-embench.sh`.
- Embench A/B BPW-6+7 **full integer 15/15**: geo-mean **+0.884%** — see
  `comparison/results/rsd-embench-bpw6-7.md`. Suite-wide **inside** D-044 ~2% bar.
  - Outlier: **slre +11%**; picojpeg +2.3% at pad=0 only; most others ~0%; statemate −1.2%.
- Pad-stable follow-up (`comparison/results/rsd-embench-pad-ab.md`, pads 0/8/16/32):
  - **slre:** Δ **+11.1% … +12.6%** at every pad → **pad-stable YES**
  - **picojpeg:** Δ **+1.72% … +2.33%** → **pad-stable NO**
- Implication: fetch-RAS remains MyCPU P1 **direction** for call/ret-heavy kernels; do **not**
  claim Embench suite geo win from BPW-6+7 alone.
- Next: student T4 → M1.
- Proposed by: Claude Code; student forwarded; Cursor size-probed + timed.
- Affects: M6 schedule; `bench/`, `third_party/`.

## D-047: Software TinyTAGE beats gshare → RTL BPW-8 likely buggy

- Date: 2026-12-09
- Status: Decided (measurement)
- Area: comparison / BP
- Context: Claude flagged D-045 (TinyTAGE worse at CM×10 than CM×1) as suspicious RTL bug;
  student approved a software-model check on RSD's BP-update branch stream.
- Method: `+BRTRACE` dump (`BRTRACE-dump.patch`) of `brResult.valid && isCondBr` from
  IntegerRegisterWriteStage; Python RSD-exact gshare vs BPW-8 4 Kbit TinyTAGE
  (`scripts/rsd-bp-sw-models.py`).
- Result (`comparison/results/rsd-bp-sw-tage-vs-gshare.md`):
  - CoreMark×10: gshare **164.1** vs TinyTAGE **79.3** branch-MPKI (TAGE better)
  - Dhrystone: gshare **19.2** vs TinyTAGE **16.0** (TAGE better)
- Decision: treat BPW-8 RTL as **buggy / not trustworthy**; keep TAGE on the MyCPU roadmap
  pending an RTL fix matched to the software model. Do not conclude “TAGE loses at 4 Kbit”
  from D-041/D-045 alone.
- Follow-up cycle accounting (event-based estimate): `comparison/results/rsd-cycle-accounting.md`
  — nsichneu dominated by **I$** (MPKI ~645); CoreMark/slre/huffbench by **br_miss**.
- Next: fix Tage.sv (done in D-048).
- Proposed by: Claude Code; student forwarded; Cursor measured.
- Affects: `docs/08` §10; BPW-8 / D-041 / D-045 interpretation; MyCPU BP plan.

## D-048: TinyTAGE v2 fixes RTL bug — CoreMark +13.8%

- Date: 2026-12-09
- Status: Decided (measurement)
- Area: comparison / BP
- Context: D-047 software model beat gshare; v1 RTL lost (D-041/D-045).
- Root cause in v1: **extra register stage** on prediction vs Gshare/BTB (direction lagged
  one cycle); delayed GH snapshot; no valid bit (false hits on tag 0); useful-bit always set.
- Fix: `BPW-8-tage4k-v2.patch` / `experiments/Tage.sv` — Gshare-matched 1-cycle table read,
  undelayed GH snapshot, valid bit, classic useful-bit.
- Result (`comparison/results/rsd-bpw8-tage4k-v2.md`), level-1 PASS:
  - CoreMark ×10: **+13.759%** (v1 was **−15.287%**)
  - CoreMark ×1: **+12.90%** (v1 was **−7.55%**)
  - Dhrystone: **−4.93%** (br MPKI up) — still prefer RAS for call-ret
- Decision: **D-041/D-045 do not condemn TAGE**; MyCPU may use a v2-class TinyTAGE for
  direction. Keep fetch-RAS as balanced/P1 for Embench-style call-ret. Do not ship v1 RTL.
- Proposed by: Cursor (following D-047); student said continue.
- Affects: leaderboard; `docs/08` §10; MyCPU BP composition.

## D-049: T4 done — vendor sync + M1 scaffold unblocked

- Date: 2026-12-09
- Status: Decided
- Area: process / M1
- Context: Student finished Lab 3 T4; D-018 hold no longer applies.
- Actions:
  - Refresh `vendor/mycpu-lab3/` with T4 `pipeline/*.scala` (+ T2/T3 seeds); update README / PROVENANCE / baseline inventory.
  - Start M1: root `build.sbt` (Chisel 7.16.0 / sbt 1.13.1 / Scala 2.13.18), `CoreConfig` (`RsdMatched` / `BestIpc`), stub hierarchy, `ElaborateSpec`.
- Decision: **M1 in progress.** T5 SoC not required for M1. Vendor sources remain reference-only (not on the compile path).
- Affects: `PROGRESS.md`; ADR-0001 layout; D-018 superseded for start gating.

## D-050: Copy riscv-tests rv32um from Lab 3 into `verif/`

- Date: 2026-12-09
- Status: Decided
- Area: verification
- Options considered: (a) copy the generated `rv32um` tests from `ca2026-mycpu/tests/riscv-tests/` into this tree; (b) regenerate them from upstream riscv-tests with the import script; (c) wait for `rv32ui`.
- Decision: (a) copy `rv32um/*.S` (8 tests) plus `LICENSE`, `LICENSE.chisel-bootcamp`, `README.md` to `verif/riscv-tests/`, unmodified (`diff -r` identical to the Lab 3 copy). `rv32ui` is not in that Lab 3 directory and is not copied by this decision.
- Reason: student said 「這個可以搬過來 這應該是沒有差的 從LAB3搬過來我同意」.
- Proposed by / decided by: options listed by Cursor; copy approved by student.
- Affects: `verif/riscv-tests/`; gate step toward the riscv-tests co-sim (Claude review item 2, not yet decided by student).

## D-051: Co-sim golden = both ISA reference and RSD retire trace (any mismatch fails)

- Date: 2026-12-09
- Status: Decided
- Area: verification / comparison
- Options considered: (a) ISA reference model (spike or in-tree ISS) is golden; RSD trace only compares instruction stream and IPC; (b) RSD retire trace is golden (Cursor's question: "以RSD作為目標 那就拿trace當標準?"); (c) both are golden, any disagreement counts as failure.
- Decision: (c) **both are golden**; a per-commit mismatch against either one fails the check.
- Reason: student chose 「both_equal」 in the question form, after Cursor noted RSD trace suits instruction-stream and fair-comparison use but RSD itself may have bugs. Student's first framing: 「如果要以RSD作為目標 那就拿trace當標準?」.
- Proposed by / decided by: options listed by Cursor; decided by student.
- Consequence to watch: if RSD and the ISA reference disagree, the RSD trace (or RSD) may be wrong; the check then needs a manual triage step, which this decision does not yet define.
- Affects: co-sim harness design (gate, `verif/`), comparison method in `docs/` and `comparison/`; PROGRESS.md gate item.

## D-052: ISA reference model = spike built from source

- Date: 2026-12-09
- Status: Decided
- Area: verification
- Options considered: (a) spike (riscv-isa-sim) built from source; (b) in-tree rv32im Python ISS; (c) Python ISS first, spike later.
- Decision: (a) **spike built from source** as the ISA reference, used together with the RSD retire trace (D-051).
- Reason: student chose 「spike_source」 from the question form (recommended option).
- Proposed by / decided by: options listed by Cursor; decided by student.
- Not yet decided by student (Cursor proposal, follows the existing `~/.local/opt` convention in `scripts/ooo-env.sh`): install prefix `~/.local/opt/spike`; source clone at `third_party/riscv-isa-sim`.
- Affects: `scripts/` (build script to add), `verif/` co-sim harness, `third_party/`, gate step in `PROGRESS.md`.

## D-053: spike install and clone paths (decided by Cursor under student delegation)

- Date: 2026-12-09
- Status: Decided (by Cursor; student delegated: 「這個我是沒有關係 你決定就好 記得標住在文件裡面」)
- Area: tooling
- Options considered: (a) `~/.local/opt/spike` + `third_party/riscv-isa-sim` (follows the `~/.local/opt` convention in `scripts/ooo-env.sh`); (b) install under the workspace (e.g. `tools/`).
- Decision: (a). Source clone at `third_party/riscv-isa-sim/` (git-ignored, with `berkeley-softfloat-3` submodule). Install prefix `~/.local/opt/spike` (spike 1.1.1-dev). `dtc` built from source into `~/.local/bin/dtc` (no `sudo apt`).
- Reason: student did not care about the location and asked Cursor to decide and mark it. Install needs write access outside the sandbox (home directory); no system packages changed.
- Proposed by / decided by: Cursor decided; student delegated.
- Affects: `scripts/run-riscv-tests-spike.sh` (`SPIKE` default), `.gitignore`, D-052.

## D-054: riscv-tests on spike via own env (tohost), 8/8 rv32um pass

- Date: 2026-12-09
- Status: Decided
- Area: verification
- Options considered: (a) own M-mode env that sets `mtvec`, writes `tohost` in the trap handler (riscv-tests convention); (b) use the bootcamp env / MyCPU testbench exit; (c) patch the generated tests (not allowed: generated, do not edit).
- Decision: (a). `verif/spike/env.S` owns `_env_start` (sets `mtvec`, jumps to test `_start`) and `tohost`; trap handler writes `a0` (pass: 1). Spike exit code = `tohost >> 1`: 0 = pass, n = failing test number. Runner `scripts/run-riscv-tests-spike.sh` builds with `-march=rv32im_zicsr`, `-Ttext-segment=0x80000000`.
- Evidence: 8/8 rv32um PASS on spike; negative control (`mul` test 2 expected value changed) gives FAIL, exit 2.
- Reason: student chose 「這個可以」 for the endpoint mechanism proposed in the previous turn.
- Proposed by / decided by: options listed by Cursor; approved by student.
- Affects: `verif/spike/`, `scripts/run-riscv-tests-spike.sh`, gate step (rv32ui not yet run).

## D-055: Claude review of D-047..D-049 + M1–M3 accepted

- Date: 2026-12-09
- Status: Decided
- Area: process
- Context: Claude review recorded in PROGRESS.md (Next actions 2, 2a, 3). Student earlier said「CLAUDE有先審視了 你要不要看看?」 and asked to decide after reading it.
- Decision: accepted by student with 「4.PASS」 (in reply to the item listing the PROGRESS.md review text). Next action 2 (riscv-tests + co-sim gate before M4) stands.
- Caveat: 2a (nsichneu `ic_miss` counting) is accepted as a check to do; Cursor's check found RSD counts stall-start events where lane 0 misses (`FetchStage.sv:63`), not miss fills, so the doc's "645 implausible" is not established. Fix not yet applied.
- Proposed by: Claude (review); decided by student.
- Affects: `PROGRESS.md`, `comparison/results/rsd-cycle-accounting.md` (pending 2a).

## D-056: Spike vs RSD mismatch triage rule (correctness follows ISA/Spike)

- Date: 2026-12-09
- Status: Decided
- Area: verification / comparison
- Context: D-051 uses both Spike and RSD retire traces as golden. Student asked which has broader coverage and which takes priority on disagreement.
- Decision: Never silently ignore a mismatch; inspect and classify every disagreement:
  1. Boot / memory-map / env difference → align harness.
  2. CSR / HPM implementation difference → document explicitly.
  3. Standard RV32IM instruction semantics / architectural result → **Spike (ISA spec) takes priority**; do not copy an RSD bug into MyCPU. RSD trace is used to verify identical instruction stream for fair IPC comparison.
- Reason: Spike covers the full RISC-V ISA spec while RSD is one implementation. Student agreed (「同意 然後開始繼續進行M*」).
- Proposed by / decided by: Cursor explained and proposed; student approved.
- Affects: `verif/` co-sim triage, `scripts/cosim_trace.py`, D-051 follow-up.

## D-057: Maintain living module specification in `docs/09-module-spec.md`

- Date: 2026-12-09
- Status: Decided
- Area: process / RTL
- Decision: Create `docs/09-module-spec.md` documenting every RTL module's architecture, I/O signals, parameters, and cycle/latency timing. Require updating it in the same commit whenever any RTL module is added or modified (added to `AGENTS.md` and `.cursor/rules/ooo-mycpu.mdc`).
- Reason: Student requested a centralized module spec for better evaluation and planning (「我希望可以寫一個MD 將各個模組的架構 I/O的線路 Cycle數 等等的 都寫上去 然後後面實作的時候 新增一個就要在裡面進行添加 之後修改也要改 這樣比較好評估與規劃?」).
- Proposed by / decided by: requested and decided by student.
- Affects: `docs/09-module-spec.md`, `AGENTS.md`, `.cursor/rules/ooo-mycpu.mdc`.

## D-058: RV32M (mul) issues only on issue port 0 (complex port), proposed

- Date: 2026-12-09
- Status: Open, implemented provisionally; awaiting student confirmation
- Area: RTL
- Context: Student said 「開始」 (start RV32UM) after D-013 (3-stage multiplier). Routing of the multiplier
  into the issue stage was not decided by the student, so this entry records the proposal and what is in the tree.
- Options considered: (a) RV32M ops issue only on issue port 0 (`complexIssueWidth = 1`, RSD-matched; port 1
  stays ALU/mem only); (b) RV32M ops may issue on any port, needing arbitration between the two ALU ports.
- Implemented now: option (a). `MicroOp.isComplex` / `isDivOp` added (`Decode`), `IssueQueue` masks complex
  entries out of ports ≥ 1, `MulUnit` (3 stages, `Core` `prf.write(3)` / `rob.complete(3)`). Div/rem trip a
  Chisel `assert` (D-017 still open).
- Decision: not yet made by the student. Pending confirmation of (a) or (b).
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor; not yet decided by student.
- Affects: `src/main/scala/ooo/exec/IssueQueue.scala`, `src/main/scala/ooo/exec/MulUnit.scala`,
  `src/main/scala/ooo/Core.scala`, `src/main/scala/ooo/frontend/Decode.scala`, ADR-0003, M4.

## D-059: Divider with early termination (variable latency); resolves D-017

- Date: 2026-12-09
- Status: Superseded by D-063 (renumbering only; same decision, see D-063)
- Area: RTL
- Context: D-017 was Open until M4. Student answered the divider question with option (b).
- Options considered: (a) fixed 32-iteration divider as in MyCPU T2 (34 cycles); (b) early-termination ("aligned") divider with variable latency, as proposed earlier in D-014.
- Decision: (b) early termination. The scheduler wakes dependents only when the result is written (PRF write), so latency is not assumed fixed.
- Reason: not stated in this answer. Earlier, in D-014, the student wrote 「我們如果採用對齊除法 不用固定32次 應該可以降低除法的cycle數 但是缺點就是指令cycle數不固定 看大小」 (fewer cycles, variable latency accepted).
- Proposed by / decided by: options listed by Cursor; decided by student (answer (b) to the D-017 question).
- Note: D-017's own text is left unchanged (not edited); this entry is its resolution.
- Affects: `src/main/scala/ooo/exec/Divider.scala`, `IssueQueue` (divider-busy gating), `Core`, ADR-0003, M4.

## D-060: RV32M ops issue only on the complex port (confirms D-058)

- Date: 2026-12-09
- Status: Decided
- Area: RTL
- Options considered: (a) RV32M ops issue only on issue port 0 (`complexIssueWidth = 1`, RSD-matched); (b) RV32M ops may issue on any port with arbitration between the two ALU ports.
- Decision: (a), as implemented in commit `6d19f42` (D-058).
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor; decided by student (answer (a)).
- Affects: `IssueQueue`, `Core`, ADR-0003.

## D-061: Divider writeback on its own PRF/ROB port; restoring radix-2 with alignment (proposed)

- Date: 2026-12-09
- Status: Open, implemented provisionally; awaiting student confirmation
- Area: RTL
- Options considered: (a) divider result shares PRF write port 3 / ROB slot 3 with `MulUnit` (needs arbitration; the multiplier cannot stall without a buffer); (b) separate writeback: PRF write port 4 and the spare ROB complete slot 4 (`nCmp = 5`). For the algorithm: restoring radix-2, one quotient bit per cycle, start at bit `bitlen(|x|) - bitlen(|y|)` (leading-zero alignment from D-059); latency 2 cycles for divide-by-zero, overflow, or |x| < |y|, otherwise 3 + (bitlen difference), 2..34 cycles.
- Decision: not yet made by the student. Implemented: (b) and the algorithm above.
- Reason: not stated.
- Proposed by / decided by: options and algorithm proposed by Cursor; not yet confirmed by student.
- Cost: one more PRF write port (5 total) and one more ROB-complete input.
- Affects: `Divider.scala`, `Core.scala` (`prf` write ports, `rob.complete(4)`), `docs/09-module-spec.md`, ADR-0003.

## D-059: Divider is early-termination with variable latency (resolves D-017)

- Date: 2026-12-09
- Status: Decided
- Area: RTL
- Context: Claude Code listed the execute latencies: ALU 1 cycle, multiplier 3 cycles pipelined (D-013),
  divider either fixed (~32 iterations, ~34 cycles) or early-termination with variable latency (D-017 options).
- Options considered: (a) fixed iterative divider, 32 iterations / ~34 cycles, not pipelined;
  (b) early-termination ("aligned") divider, latency depends on operand size, not pipelined.
- Decision: (b) variable-latency early-termination divider. Dependents wake on the divider's done
  signal; the divider uses ready/valid (D-024). RSD's QuickDivider is the reference behavior.
- Reason: student: 「我選不固定 寫進決策吧」. Earlier reason from D-014/D-017: fewer cycles than a fixed 32.
- Proposed by / decided by: options listed by Claude Code (from D-017); decided by the student.
- Affects: supersedes D-017; complex pipe / divider unit; removes the div/rem `assert` placeholder noted in D-058; M4.

## D-062: Divider keeps its own writeback port 4 (confirms D-061 option a)

- Date: 2026-12-09
- Status: Decided
- Area: RTL
- Options considered: (a) separate PRF write port 4 and ROB complete slot 4 for the divider (current implementation); (b) share PRF write port 3 with the multiplier and add arbitration.
- Decision: (a), as implemented in commit `36fb76e` (D-061).
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor; decided by student (answer (a)).
- Cost (accepted with the decision): 5 PRF write ports, 5 ROB complete slots.
- Affects: `Core.scala` (`prf` write ports, `rob.complete(4)`), `docs/09-module-spec.md`, ADR-0003.

## D-063: Renumbering of the early-termination divider entry (correction of D-059 collision)

- Date: 2026-12-09
- Status: Decided
- Area: process
- Context: two entries were numbered D-059. The entry headed "Divider is early-termination with variable latency (resolves D-017)" (attributed to Claude Code, quoting the student 「我選不固定 寫進決策吧」) was already in the file. The entry headed "Divider with early termination (variable latency); resolves D-017" (written by Cursor, committed in `36fb76e`) collided with it.
- Options considered: (a) keep both numbers and add a note; (b) renumber the Cursor entry to D-063 and mark the old one `Superseded by D-063`; (c) leave it.
- Decision: (b), chosen by student (「renumber」). The Claude Code entry keeps D-059. The Cursor entry is superseded by D-063 for numbering only. Both record the same decision (variable-latency early-termination divider, resolving D-017). D-060, D-061 and D-062 keep their numbers.
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor; decided by student.
- Affects: `decision.md` only. Code comments and `docs/decisions/ADR-0003-complex-pipe.md` that say "D-059" refer to the divider decision, which is D-059 (Claude Code entry) and D-063 (renumbering).

## D-064: Speculative load wakeup now (before M5), with a controllable miss-latency model for tests

- Date: 2026-12-10
- Status: Decided
- Area: RTL / verification
- Context: M4 requires speculative load wakeup with a stated replay scheme and a ChiselSim load-miss test. Current data memory is ideal (no misses), so the miss case needs a model.
- Options considered: (a) do speculative load wakeup now, right after rv32ui, with a controllable miss-latency model for the test; (b) finish rv32ui and the M3 items first, and do speculative wakeup after the cache model (M5).
- Decision: (a). The replay scheme is the one already decided in D-011 (load-miss replay squashes everything issued after the load); no new replay scheme is introduced by this entry.
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor; decided by student (answer (a)).
- Affects: `src/main/scala/ooo/exec/IssueQueue.scala`, `src/main/scala/ooo/mem/Lsq.scala`, `src/main/scala/ooo/Core.scala`, a miss-latency option on the ideal data memory (test-only), `docs/09-module-spec.md`, M4 exit criteria, ADR (speculative wakeup / replay, to be written).

## D-065: RSD retire-trace leg harness layout (proposed; RSD as the second golden of D-051)

- Date: 2026-12-10
- Status: Open, implemented provisionally; awaiting student confirmation
- Area: verification / harness
- Context: D-051 makes RSD a second golden: every test must match Spike on PC and the full 32-entry integer register file per commit. RSD writes that state through `+REG_CSV_FILE` (one row per commit). Three harness facts constrained the layout: (1) RSD's `PC_GOAL` ends the run when a commit has PC[15:0] = 0x1004; (2) RSD loads `code.hex` from physical 0, first 64 KB as ROM, rest as RAM; (3) a copy loop that writes code with ordinary stores, followed by `fence.i` in the reset stub, did not work on RSD (self-modifying code not visible to fetch, and `fence.i` stalled the core).
- Options considered: (a) image placed directly in RSD RAM through `code.hex`, reset stub only (implemented); (b) reset stub copies the image from ROM into RAM (tried; stalls on `fence.i`, and without it the fetch read stale zeros); (c) compare from the first commit with no register clearing (rejected: Spike's boot-ROM residue differs from RSD's reset state).
- Implemented choices (all in `scripts/rsd_cosim.py`, `verif/spike/env.S`, `RiscvTestsCosimSpec.scala`):
  1. The RSD ELF's `.text` is linked at 0x80002000 (not 0x80000000), and `.rsd_end` (`j .`) at 0x80001004, so no test code sits at PC[15:0] = 0x1004. Spike runs on the same RSD ELF.
  2. `_env_start` clears x5 first, then x1..x31 (`verif/spike/env.S`). Spike's replay starts from zero, so the registers must be zero on both sides. The DUT leg starts at `_start` and is not affected.
  3. Each RSD row is the register state before that instruction commits. Row 0 checks only the PC: RSD still holds the reset stub's t0 there, which the first instruction overwrites.
  4. The trapping `ecall` (RVTEST_PASS/FAIL) is the one extra RSD row; Spike's `--log-commits` does not log it. Allowed only as the last row, only if it is an `ecall`.
  5. A failing RSD leg fails the test (no skip). `RiscvTestsCosimSpec` runs it after the DUT leg for each of the 48 tests.
- Reason: not stated.
- Proposed by / decided by: options and implementation by Cursor; the student has not chosen among them yet.
- Affects: `scripts/rsd_cosim.py`, `verif/spike/env.S` (prologue applies to all Spike golden logs), `src/test/scala/ooo/RiscvTestsCosimSpec.scala`, `third_party/rsd` (read-only use: `obj_dir/VTestMain`), `PROGRESS.md`.

## D-066: Decode-time behaviour behind an unpredicted jalr (proposed; surfaced by rv32ui/jalr)

- Date: 2026-12-10
- Status: Open, implemented provisionally; awaiting student confirmation
- Area: RTL (frontend)
- Context: an unpredicted `jalr` (no BTB/RAS prediction) has its target known only at execute. Fetch kills younger slots only after predicted-taken slots, so the slots after such a `jalr` in the same fetch group are wrong-path. Before this entry, `DecodeRedirect` still let a `jal` in the next slot redirect the frontend to its own target (in the jalr test: the fall-through `j fail`), so a wrong-path redirect was taken at decode.
- Options considered: (a) decode kills younger slots after an unpredicted `jalr` and they neither redirect nor rename; EX recovers the `jalr` (implemented; same kill mechanism as predicted-taken); (b) stall fetch after an unpredicted `jalr` until EX resolves it (no wrong-path fetch, costs cycles on every indirect jump); (c) keep the old behaviour (wrong-path decode redirect allowed).
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor; the student has not chosen yet.
- Affects: `src/main/scala/ooo/frontend/DecodeRedirect.scala`, `DecodeRedirectSpec.scala`, `docs/09-module-spec.md` (DecodeRedirect row), PROGRESS. Not a claim about IPC: no sweep was run.

## D-067: Decode kills slots behind an unpredicted jalr (confirms D-066 option a)

- Date: 2026-12-10
- Status: Decided
- Area: RTL (frontend)
- Options considered: (a) decode kills younger slots after an unpredicted `jalr`; they neither redirect nor rename, and EX recovers the `jalr` (implemented in `ba5533f`); (b) stall fetch after an unpredicted `jalr` until EX resolves it.
- Decision: (a), chosen by student.
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor (D-066); decided by student (answer (a)).
- Affects: `src/main/scala/ooo/frontend/DecodeRedirect.scala`, `DecodeRedirectSpec.scala`, `docs/09-module-spec.md`.

## D-068: RSD harness layout (D-065) not accepted yet; to be revisited

- Date: 2026-12-10
- Status: Decided (student keeps D-065 open; it is not accepted as is)
- Area: verification / harness
- Options considered: (a) accept the layout in D-065 as implemented and mark D-065 Decided; (b) keep D-065 Open and revisit the layout before relying on it.
- Decision: (b), chosen by student ("revisit"). The implementation stays in the tree and the RSD leg keeps running in the gate; D-065 stays `Open` until the student revisits it.
- Reason: not stated.
- Proposed by / decided by: options listed by Cursor; decided by student.
- Affects: `scripts/rsd_cosim.py`, `verif/spike/env.S`, `RiscvTestsCosimSpec.scala` (unchanged by this entry).

## D-069: Keep Vivado 2024.2 at `~/Xilinx/Vivado/2024.2` and update docs/scripts

- Date: 2026-12-11
- Status: Decided
- Area: toolchain / environment
- Context: D-006 planned for Vivado 2024.2 under `~/.local/opt/Xilinx`, but the installer placed it at the default `~/Xilinx/Vivado/2024.2`, where both batch Tcl and GUI smoke tests pass (with user-space `LOCPATH="$HOME/locale"` for `en_US.UTF-8`).
- Options considered: (a) keep the working installation at `~/Xilinx/Vivado/2024.2` and update `docs/06-vivado-install.md`, `docs/05-toolchain.md`, `scripts/ooo-env.sh`, and `scripts/check-env.sh`; (b) move/reinstall Vivado under `~/.local/opt/Xilinx`.
- Decision: (a), chosen by student.
- Reason: 「改安裝路徑就好 安裝好了就不要動它 不然出問題要排查很麻煩」
- Proposed by / decided by: options raised by Cursor; decided by student.
- Affects: `docs/06-vivado-install.md`, `docs/05-toolchain.md`, `scripts/ooo-env.sh`, `scripts/check-env.sh`, `PROGRESS.md`.


## D-070: Finish the complete core first; swap modules / algorithms later

- Date: 2026-12-12
- Status: Decided
- Area: process / BP
- Context: Claude Code compared MyCPU's branch predictor with RSD's by reading source (no simulation) and
  suggested an order: connect training and match RSD, compare misprediction rates, then TAGE v2 + fetch RAS.
- Decision: complete the whole core first and confirm that the architecture and wiring are correct.
  Changing modules or algorithms comes after that.
- Reason: student: 「我打算到時候先往完整做出來再說 要換模組或是算法之後再換 先確定這樣的架構與線路是沒有問題的」.
- Open point (not decided by the student): whether connecting predictor training (`bpUpdValid` is tied to
  `false.B` in `Core.scala`) counts as wiring to fix now. Asked on 2026-12-12.
- Proposed by / decided by: decided by the student.
- Affects: order of BP improvements (TAGE v2, fetch RAS) relative to core completion; D-027 unchanged.

## D-071: Connect predictor training and EX-mispredict RAS restore now (resolves D-070's open point)

- Date: 2026-12-12
- Status: Decided (training portion Superseded by D-073; RAS restore still applies)
- Area: RTL / BP
- Context: `Core.scala` ties `bpUpdValid` to `false.B`, and `frontend.io.rasRestore` is driven only by
  `RecoveryManager`, not by an EX mispredict. Found by reading source.
- Options considered: (a) connect both now; (b) connect them after M4.
- Decision: (a) now.
- Reason: not stated by the student (「2.RAS與學習 現在吧」). Claude Code's argument for (a): until connected,
  correctly predicted taken paths are barely exercised, so bugs there would surface late.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `Core.scala`, `Bundles.scala` (`MicroOp` metadata), `Frontend.scala`; implements D-012 / D-027.

## D-072: Loop predictor (the "L" in TAGE-L) to be evaluated later

- Date: 2026-12-12
- Status: Deferred, evaluate later
- Area: BP
- Options considered: add a loop predictor with TAGE; leave it out for now and evaluate later.
- Decision: evaluate later.
- Reason: not stated by the student (「1.之後評估」). Claude Code's points: it helps only fixed-count loops too
  long for TAGE's history; its counters need speculative restore; TAGE is not in MyCPU yet (D-070).
- Evaluation idea (Claude Code): use the RSD branch traces and the Python model to measure what share of TAGE
  mispredicts are fixed-count loop exits, before writing any RTL. Not measured yet.
- Proposed by / decided by: question raised by the student; deferral decided by the student.
- Affects: TAGE work after core completion.

## D-073: Wire existing BP disconnects now; defer training; no remote push yet

- Date: 2026-12-12
- Status: Decided
- Area: process / RTL / BP
- Context: After D-071 (connect training + EX-mispredict RAS restore now), the student asked to push then
  write a rough CPU framework. Clarified: (1) do not push — keep work local; (2) reconnect dangling wires
  only (option B), not new M4–M6 stubs; training can wait.
- Options considered: (a) push to a new GitHub remote; (b) local only. Framework: (A) stub skeleton for
  missing modules; (B) wire existing disconnects; (C) A+B. Training: do now (D-071) vs defer.
- Decision: local only (no push). Framework = (B). RAS restore + slot-1 speculative RAS wiring now;
  `bpUpd*` training deferred. Partially supersedes D-071's "training now".
- Reason: student: 「1.推送這個先不用 我們先本地就好 2.先階斷線」and earlier 「訓練可以暫緩 我們先把東西都先接起來」.
- Proposed by / decided by: decided by the student.
- Affects: `Core.scala`, `Bundles.scala` (`MicroOp.rasSnap`), `Frontend.scala`; D-071 training portion deferred.

## D-074: Note a larger PRF (about 96) as a later improvement

- Date: 2026-12-13
- Status: Deferred, noted for later
- Area: RTL / window size
- Context: PRF and ROB are both 64, as in RSD. 32 physical registers hold architectural state, so at most 32
  in-flight instructions can write a register; rename can stall on an empty FreeList before the ROB fills.
- Options considered: keep 64; enlarge to 96 (32 + ROB 64); more than 96.
- Decision: note it for now; nothing changes yet. The final size is not decided.
- Reason: student: 「我就在研究亂序執行的整體架構的時候 發現這邊可能會卡住 可能要96以上? 但是一樣可以先註記」.
- Notes (Claude Code): with ROB 64, 96 already removes FreeList stalls, so more than 96 helps only if the ROB
  grows too. Size is the `physRegs` parameter; no hard-coded 64 / 6-bit register number found by grep, but 96 has
  not been elaborated or tested. `RsdMatched` stays at 64 for a fair comparison. Before choosing, count cycles
  stalled on FreeList-empty vs ROB-full.
- Proposed by / decided by: raised by the student; 96 figure and notes by Claude Code; deferral by the student.
- Affects: `CoreConfig` (an improved config, not `RsdMatched`), `docs/01-architecture.md` section 6.1 (4); see D-070.

## D-075: Finish CSR/`mret`/`wfi` at ROB head + trap/IRQ flush; BP training still deferred

- Date: 2026-12-13
- Status: Decided
- Area: RTL / M3
- Context: Student asked to finish half-finished diagram items. Options listed: (1) CSR/`mret`/`wfi` at ROB
  head; (2) trap/interrupt flush + restart PC; (3) BP training; (4) bypass; (5) separate load/store issue;
  (6) TAGE. Training was deferred by D-073.
- Options considered for this turn: A which of 1–6; B whether to unfreeze BP training.
- Decision: do **1 + 2** now. BP training stays deferred (B). TAGE / bypass / separate LS issue not in this
  slice. WFI at head retires as a nop when `!irq.valid`; if `irq.valid`, take the interrupt path instead
  (no CLINT yet).
- Reason: student: 「A1+2好了 B可以先暫緩」.
- Proposed by / decided by: decided by the student.
- Affects: `Decode`, `MicroOp`, `Rob`, `IssueQueue`, `Core`, `CsrFile` wiring; `PROGRESS.md`; D-073 training
  deferral unchanged.

## D-076: Lab T5 PASS — refresh vendor with SoC/AXI; bring MemMap + Axi4Lite into OoO

- Date: 2026-12-13
- Status: Decided
- Area: vendor / M5 seed
- Context: Student reported Lab T5 full verify PASS (`build/t5-verify/`: bus 69/69, seeds 116/116, riscv-tests,
  mutants FAIL as expected, UART/VGA/QR/shell, ACT4, lint clean) and asked to pull useful pieces into the
  OoO tree.
- Decision: (1) refresh `vendor/mycpu-lab3/` with T5 `soc/*` (working-tree AXI that passed verify) plus
  refreshed Uart/SimCtrl/Clint/Iss/CoSim2/RetireLog/Sim(MemMap)/StudentConfig; (2) add compiling
  `ooo.common.MemMap` (D12 defaults) and `ooo.soc.Axi4Lite` bundles into the sbt tree; (3) do **not** yet
  wire full Soc/AXI into `Core` (still IdealDMem) — Master/Xbar/Ram/MemPortSlave stay vendor seeds until
  M5 device/path work.
- Reason: student: 「T5的 PASS了 你可以去裡面撈有用的東西過來用」.
- Proposed by / decided by: decided by the student.
- Affects: `vendor/mycpu-lab3/`, `ooo.common.MemMap`, `ooo.soc.Axi4Lite`, `docs/07-lab3-reuse-by-milestone.md`,
  `PROGRESS.md`.

## D-077: M5 order (LSQ first) and memory/device path over AXI4-Lite now

- Date: 2026-12-13
- Status: Decided
- Area: RTL / M5
- Options considered: order (a) LSQ violation + dependence predictor, then devices / `fence.i`, then caches;
  (b) devices first; (c) caches first. Bus: (1) direct MMIO decode inside `Core` first, AXI later;
  (2) adapt the T5 AXI4-Lite Master/Xbar (D-076 vendor seeds) now, with D$ and devices on AXI.
- Decision: order (a); bus (2).
- Reason: not stated (student picked the options).
- Proposed by / decided by: options listed by the AI; decided by the student.
- Affects: M5 slices in `MILESTONES.md`; `Lsq`, `Core`; later `ooo.soc` AXI wiring.

## D-078: Make load wakeup truly speculative (fixes D-064 regression)

- Date: 2026-12-13
- Status: Decided
- Area: RTL / M4–M5
- Context: full riscv-tests co-sim after D-064 was 44/48 (`sw`, `sh`, `ld_st` time out; `sb` wrong value).
  Cause: the D-064 "speculative" ready was set at issue+1, the same cycle as the real load writeback, so no
  dependent was ever woken early; but spurious "misses" (load blocked by an unknown older store, or losing
  LQ arbitration) ran a replay path that cleared `addrValid` of younger stores that are never re-issued,
  age-flushed mul/div ops outside the replay set, and used a history that stopped recording after 20 issues.
- Options considered: (1) keep the timing, fix the replay bugs; (2) true speculation: wake at the issue cycle,
  PRF bypass from the load port, squash window that covers everything issued before the clear takes effect;
  (3) disable replay until the D$ exists.
- Decision: (2).
- Reason: not stated (student picked the option).
- Proposed by / decided by: problem found and options listed by the AI; decided by the student.
- Affects: `Core`, `ReplayQueue`, `Lsq`, `PhysicalRegFile`, `IssueQueue`, `MulUnit`, `Divider`, `Rob`;
  ADR-0005 (supersedes the timing part of ADR-0004).

## D-079: Split the pipeline and add the issue ports before devices and caches (revises D-077's order)

- Date: 2026-12-14
- Status: Decided
- Area: RTL / M4-M5 order
- Context: Claude Code compared the RTL with the decisions by reading source (commit `32c7560`). Issue, register
  read, ALU and writeback are combinational in one cycle; decode, branch prediction and rename share another
  (D-016 asks for RSD's stage split). All ops share 2 issue ports instead of 2 int + 1 complex + 1 load + 1 store.
- Options considered: (a) split the pipeline and add the issue ports first, then devices and caches;
  (b) keep D-077's order and do devices next.
- Decision: (a).
- Reason: student: 「先切好了 這樣不用重新調」 (replay, bypass and flush timing depend on pipeline length, so
  splitting after the caches would mean retuning them).
- Proposed by / decided by: problem, options and recommendation by Claude Code; decided by the student.
- Affects: `Core`, `IssueQueue`, `PhysicalRegFile`, `ReplayQueue`, `Lsq`, `MulUnit`, `Divider`, `Frontend`;
  ADR-0005 timing; D-077 order (its AXI choice is unchanged). Implements D-016, D-019, D-020, D-023.

## D-080: Caches use a 64-bit memory port, not AXI4-Lite (revises D-077's bus choice for the caches)

- Date: 2026-12-14
- Status: Decided
- Area: RTL / M5 / comparison
- Context: spec, Method, "Memory timing": one 64-bit entry per access on both cores; MyCPU runs in a core-level
  Verilator harness with a 64-bit memory port, "not in the T5 AXI4-Lite system-on-chip". D-077 put the D$ and
  devices on AXI4-Lite.
- Options considered: (a) caches on a 64-bit memory port, AXI4-Lite at most for devices; (b) keep D-077.
- Decision: (a).
- Reason: not stated by the student (「1.可以 改」); Claude Code's reason was the spec text above.
- Proposed by / decided by: conflict found and recommended by Claude Code; decided by the student.
- Not decided: whether devices stay on AXI4-Lite. D-077 still says yes for devices.
- Affects: I$/D$ refill and write-back, harness, `docs/ooo-harness.md` (to be written), D-077.

## D-081: Also build T2's fixed iterative divider as a separate unit and compare

- Date: 2026-12-14
- Status: Decided
- Area: RTL / comparison
- Context: the spec says "T2's iterative divider behind a handshake"; D-059 chose an early-termination divider.
  RSD v1.2.0 instantiates `QuickDivider` (`ExecUnit/DividerUnit.sv`), which shortens its iteration count.
- Options considered: ask the instructor about the early-termination divider; build both and compare.
- Decision: build the other divider as an independent unit and compare the two later.
- Reason: student: 「除法器 我們可以獨立做一個?就是到時候做比較 這個應該可以」.
- Proposed by / decided by: conflict found by Claude Code; building both proposed and decided by the student.
- Not decided: which divider `RsdMatched` and the best configuration use. Until then the core keeps D-059's.
- Affects: `Divider`, `CoreConfig.divEarlyOut` (exists, read by no RTL today), M4, attribution. D-059 stands.

## D-082: Repository layout and Vivado version are not raised with the instructor now

- Date: 2026-12-14
- Status: Deferred
- Area: process
- Context: the spec names a `6-ooo/` task directory with Makefile targets (D-025 chose a standalone repository)
  and says the instructor fixes the Vivado version (D-006 chose 2024.2).
- Options considered: email the instructor now; handle it later.
- Decision: handle later; no email now.
- Reason: student: 「獨立專案這個是小事吧 這感覺不是很重要 Vivado這個我感覺也不重要 可以之後再處理」.
- Proposed by / decided by: question raised by Claude Code; deferred by the student.
- Reminder (Claude Code): the spec says requirements may not change without the instructor's approval, so confirm
  the Vivado version before the M9 synthesis runs and the layout before delivery (M10).
- Affects: M9, M10; D-006 and D-025 unchanged.

## D-083: `RsdMatched` uses the early-termination divider; T2's divider is the comparison (resolves D-081's open point)

- Date: 2026-12-14
- Status: Decided
- Area: RTL / comparison
- Options considered: `RsdMatched` with the early-termination divider (D-059), or with T2's fixed iterative divider.
- Decision: early-termination in `RsdMatched`; T2's fixed divider is the comparison unit.
- Reason: student agreed with Claude Code's suggestion (「可以 我也是這樣想」), which was that RSD itself uses a
  shortened-iteration divider (`QuickDivider`), so this keeps the comparison fair.
- Proposed by / decided by: suggested by Claude Code; decided by the student.
- Not decided: the divider of the best configuration.
- Affects: `CoreConfig.divEarlyOut` (true for `RsdMatched`), `docs/02-rsd-matched-params.md`, PROGRESS item 02.

## D-084: Two phases: match RSD first, then ablation and module replacement; keep an ideas list

- Date: 2026-12-14
- Status: Decided
- Area: process / comparison
- Context: discussion of overriding prediction and of techniques from current x86 cores. None of those techniques
  was chosen for implementation.
- Decision: (1) first bring `RsdMatched` level with RSD, then run ablation experiments and swap modules;
  (2) update the documents to say so; (3) record the discussed techniques as ideas, in `docs/10-ideas.md`.
- Reason: student: 「所以這個可以寫在想法 可能的作法處? 我們目前是要先打平RSD 那我們可能要改我們的文件
  先讓我們達成打平RSD 然後後面再做消融實驗與模組置換?」.
- Proposed by / decided by: phase order by the student; consistent with D-070.
- Not decided: what counts as "level" with RSD.
- Affects: `MILESTONES.md` (phases; M6, M7), `docs/10-ideas.md`, `PROGRESS.md`.

## D-085: "Level with RSD" means within 5% IPC (resolves D-084's open point)

- Date: 2026-12-14
- Status: Decided
- Area: comparison / M6
- Options considered: within 5% per workload with larger gaps explained; identical numbers (not recommended:
  layout noise is about 2%, D-044, and some differences from RSD are intentional).
- Decision: 5%. Larger gaps must be explained.
- Reason: student: 「可以 這個我覺得老師應該也會同意 就是5%好了?」. The instructor has not been asked.
- Proposed by / decided by: 5% suggested by Claude Code; decided by the student.
- How it is applied (Claude Code's reading, correct with a new entry if wrong): relative IPC difference of
  `RsdMatched` vs RSD default, faster or slower, for CoreMark, Dhrystone and the Embench geometric mean. This is an
  internal gate for leaving phase 1; the spec still asks to explain **each** difference, also below 5%.
- Affects: M6 exit criteria.

## D-086: Oldest-first select is reserved for the student to write by hand, after matching RSD

- Date: 2026-12-14
- Status: Decided
- Area: process / RTL ownership
- Context: student: 「打算等到我們打平之後 我想要手改一部分? 來試試看? 或是在結案之後 我在往後練習 向後手寫
  而且我還要讓我自己可以完全掌握這裏面的模組」.
- Decision (plan proposed by Claude Code, student: 「好啊 寫進去」):
  1. Until `RsdMatched` is level with RSD: Cursor implements; the student aims to understand each module.
  2. After that: the student writes the oldest-first select (D-022 age matrix, D-023) by hand. AI tools do not
     implement it; they may explain, review and run tests.
  3. If parity comes too late for the 2027-01-19 deadline, step 2 moves to after the project.
  4. After the project (outside this repo's deliverables): the student rewrites modules from scratch, suggested order
     FreeList, RenameMap, IssueQueue, ROB, LSQ, suggested language SystemVerilog, checked with the existing tests.
- Not affected: RSD's interleaved picker for `RsdMatched` (PROGRESS item 00e) stays with Cursor.
- Reason: the student wants full command of the modules; also for job interviews.
- Proposed by / decided by: the student raised hand-writing; module, order and language suggested by Claude Code;
  accepted by the student.
- Affects: `PROGRESS.md`, `docs/10-ideas.md` (I-10), M7.

## D-087: Replay only uops with invalid operands, as RSD really does (supersedes D-011)

- Date: 2026-12-14
- Status: Decided
- Area: RTL
- Context: D-011 chose "replay everything issued after the load, as RSD does". Reading the RSD v1.2.0 source for
  slice 00b showed that RSD does not do that: results carry a valid bit, and only uops that received invalid data
  (and the load itself) enter the replay queue (`IntegerRegisterWriteStage.sv:148`,
  `intRecordEntry = update && !regValid`; the complex and memory pipes do the same). The wrong description came
  from Claude Code's option list in D-011; the HackMD spec words it the same way.
- Options considered: (A) as the RSD source: a valid bit travels with the data, only affected uops are replayed;
  (B) keep D-011's squash-all, allowed by the spec, and mark it as a difference in `docs/02`.
- Decision: (A) (student: 「A」).
- Reason: not stated. Claude Code's recommendation listed: it matches RSD, and in a deeper pipeline squash-all would
  also re-run many independent uops.
- Proposed by / decided by: problem found, options and recommendation by Claude Code; decided by the student.
- Affects: `ReplayQueue`, `PhysicalRegFile`, `Core`, `Lsq`, `Rob`; ADR-0006 (supersedes the replay parts of
  ADR-0004 and ADR-0005); `docs/01-architecture.md` replay text.

## D-088: IQ entries come from a first-in, first-out free list, as in RSD

- Date: 2026-12-15
- Status: Decided
- Area: RTL
- Context: slice 00e and the latency probe showed that our IQ gives new uops the lowest free entries, while RSD uses a
  free list in release order. With the interleaved picker this changes what is selected, and old uops can starve.
- Options considered: copy RSD's free list (recommended by Claude Code; stated cost: about 3% more cycles in an
  earlier probe on ten tests); keep the lowest free entry and record the difference.
- Decision: copy RSD first; experiments with it may come later (student: 「好 先改 先對齊 然後可以之後再考慮實驗?」).
- Reason: to align with RSD first.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- How it is applied (Claude Code's reading, correct with a new entry if wrong): "align" includes how RSD returns
  entries. After a flush they go back two per cycle for 8 cycles, and rename waits for that. This makes a mispredict
  in a nearly empty pipeline slower than before.
- Affects: `IssueQueue`, `Core` (rename stall), ADR-0007, `docs/02`, `docs/10-ideas.md` (I-12).

## D-089: CSR and fence keep waiting in the IQ; RSD's rename stall is not copied for now

- Date: 2026-12-15
- Status: Decided
- Area: RTL
- Context: RSD stops rename at a CSR op or fence until the ROB is empty and refetches what follows it. Ours waits in
  the IQ for the ROB head (D-075) and lets younger uops go on. Same probe: 21 cycles on RSD, 9 on ours.
- Options considered: copy RSD; keep ours (recommended by Claude Code: CSR ops are rare, and copying only costs cycles).
- Decision: keep ours for now (student: 「也先不改」).
- Reason: not stated.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `docs/02` (stays a known difference), ADR-0008.

## D-090: Serialize CSR ops as RSD does (supersedes D-089); planned, not done yet

- Date: 2026-12-15
- Status: Decided (planned change)
- Area: RTL
- Context: the spec ("Commit and precise state") says CSR instructions, `mret` and `wfi` execute at the ROB head
  "with no younger instruction executed past them". Ours lets younger uops execute while the CSR op waits in the IQ
  (D-075, kept by D-089). Claude Code had not checked this sentence when it recommended D-089.
- Options considered: A copy RSD: rename stops at a serialized op until the ROB is empty, and what follows is
  fetched again (recommended by Claude Code: matches the spec and RSD; CSR ops are rare; about 12 more cycles each,
  21 against 9 in the latency probe); B keep D-089.
- Decision: A, put in the list of planned changes (student: 「A 這個改動 可以放在預計執行的改動」).
- Reason: not stated.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `Core` / `RenameStage` (rename stall), `docs/02` (row becomes "yes"), ADR-0008, PROGRESS item 01c.

## D-091: Devices on a simple device port, not AXI4-Lite (revises D-077's bus choice for devices)

- Date: 2026-12-16
- Status: Decided
- Area: RTL / M5
- Context: D-080 moved the caches to a 64-bit memory port and left open whether devices stay on AXI4-Lite (D-077).
  The spec ("Requirements", "Method") runs MyCPU's core in a core-level Verilator harness with a 64-bit memory port,
  "not in the T5 AXI4-Lite system-on-chip".
- Options considered: A devices on AXI4-Lite with T5's Master and Xbar (D-077); B a simple device port, one request
  at a time, with T5's UART, CLINT and SimCtrl modules behind it and CLINT's interrupt lines wired to the core
  (recommended by Claude Code: matches the spec's harness and is simpler).
- Decision: B (student: 「第一題選B」).
- Reason: not stated.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `Core` (`io.dev`), `Lsq`, the harness (`docs/ooo-harness.md`), D-077.

## D-092: Device loads as RSD: refetch from the load and serialize it

- Date: 2026-12-16
- Status: Decided
- Area: RTL / M5
- Context: spec "Devices": accesses to the UART, CLINT and SimCtrl are performed only at the ROB head, in program
  order, never speculatively. RSD (`MemoryTagAccessStage.sv`) marks a device load that is not serialized
  `EXEC_STATE_REFETCH_THIS_SERIALIZED`; at commit everything from the load is flushed and the load is fetched again
  and renamed as a serialized op, so it runs alone. Stores go out after commit in both designs.
- Options considered: A copy RSD (recommended by Claude Code: the RSD-matched configuration copies RSD); B the load
  waits in the LQ until it is the ROB head, with no flush (faster than RSD; a difference from RSD).
- Decision: A; B goes to the ideas list, to try after M6 has measured (student: 「第二題先A B等量完在改進 放進想法清單中」).
- Reason: not stated.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `Lsq`, `Rob`, `Core` (head refetch), `Frontend` (serialize the refetched load), `docs/10-ideas.md` (I-16).

## D-093: A load that missed the D$ waits in the LQ and reads again 4 cycles after the MSHR has the line

- Date: 2026-12-16
- Status: Decided
- Area: RTL / M5
- Context: with RSD's D$ and MSHRs in place, the latency probe `dcmiss` (load to load address, a D$ miss on every
  load) gave RSD 21 cycles per step and MyCPU 17. The MSHRs follow RSD and get the line in the same cycle. RSD puts
  the missed load in its replay queue, which issues it again once the MSHR has the line (`ReplayQueue.sv`,
  `mshrNotReady`); the load goes through IS, RR, EX again and gets the line in MT. MyCPU keeps the missed load in the
  LQ (since D-078), which reads again in the cycle the MSHR has the line. Claude Code's reading is that the 4 cycles
  are RSD's way back through those stages; this was counted from the stages, not traced cycle by cycle.
- Options considered: A copy RSD: a missed load goes to the replay queue and waits there for the MSHR (closest to
  RSD, including loads that hold up the in-order replay queue; a large change); B keep the LQ wait and read again
  4 cycles after the MSHR has the line (recommended by Claude Code: the same miss latency as RSD with a small change;
  the replay queue effects are not modelled, which docs/02 states); C keep reading at once, 4 cycles faster than RSD
  (an improvement; D-084 says match RSD first).
- Decision: B; C goes to the ideas list (student: 「B C記成想法」).
- Reason: not stated.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `Lsq`, `DCache`, `docs/02-rsd-matched-params.md`, `docs/10-ideas.md` (I-20).

## D-094: Simulation tests compile the core once and load each program at run time

- Date: 2026-12-17
- Status: Decided
- Area: Verification
- Context: with the caches, the 48 co-sim tests took about 1 h 40 min in 3 parallel jobs (50 min before). Almost all
  of it is the Verilator build: each test passes its program as initial register values, so each test elaborates
  and compiles a different model (`add`: about 5.5 minutes, for 2088 simulated cycles). Arrays held in registers
  make the Verilog large (`BpTables.sv` 4.2 MB, `DCache.sv` 2.4 MB, `ICache.sv` 1.1 MB, `MainMemory.sv` 0.5 MB).
- Options considered: A build one model without the program and write each program into memory when its test
  starts (recommended by Claude Code: changes only the test setup, the largest gain, and M6's harness loads programs
  too); B hold the arrays in `Mem` / `SyncReadMem` (smaller Verilog, closer to SRAM; every table's timing must be
  checked against RSD again).
- Decision: A, now, before fence.i (student: 「好 先做A」).
- Reason: not stated.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `MainMemory`, `Core` (a port that writes memory before the run), `RiscvTestsCosimSpec`, `t1-tidy` run scripts.

## D-095: The other core-level specs also compile the core once (D-094's way)

- Date: 2026-12-17
- Status: Decided
- Area: Verification
- Context: after D-094 the co-sim takes 10 minutes, but the specs that build a whole `Core` still compile one
  model per test, and some tests two (`InterruptSpec` runs each program without and with interrupts). With the
  caches one `InterruptSpec` test takes about 14 minutes, so its 12 tests did not finish within the full run's
  2.5-hour limit. Claude Code offered to use D-094's way for them too.
- Decision: do it (student: 「好 用D-094解決好了」).
- Reason: not stated.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Affects: `InterruptSpec`, `CoreExecSpec`, `BackendPipeSpec`, `CoreSystemSpec` and the other specs that build `Core`;
  the loader ports they need.

## D-096: `RsdMatched` uses a port of RSD's `QuickDivider`; the early-termination divider is commented out (revises D-083)

- Date: 2026-12-18
- Status: Decided
- Area: RTL / comparison
- Context: with the early-termination divider (D-059 / D-083) the Embench `ud` bench ran +34% faster than on RSD (917887 instructions on both cores; 681489 vs 917403 cycles), outside the 5% bar (D-085). The latency probe showed why: `div16` 38 cycles on RSD, 22 on MyCPU.
- Options considered: (a) keep D-083's divider and record `ud` as an intentional difference; (b) match RSD's divider timing in `RsdMatched`.
- Decision: (b). `Divider` is now a port of RSD `QuickDivider` (non-restoring, 33-bit, digit count from the significant bits of the dividend, divide by zero and signed overflow take the same time). The former early-termination `Divider` is kept in `Divider.scala` as a block comment (disabled), not deleted. `IterDivider` (T2) is unchanged.
- Reason: student: 「改回RSD等級 這個先用註解先駐掉」 (answer to Claude Code's list of gaps to RSD).
- Proposed by / decided by: gap found by Claude Code; decided by the student.
- Result: `DividerSpec` 6/6 (reference results and latency n + 2, n = significant bits of the 33-bit dividend); latency probe `div1` 8 / 8 and `div16` 38 / 38 (RSD / MyCPU); `IssueQueueSpec`, `CoreExecSpec` pass.
- Affects: `src/main/scala/ooo/exec/Divider.scala`, `DividerSpec`, `docs/02`, supersedes D-083's "keep early termination". Phase 2 may bring the old divider back as a replacement module (D-084).

## D-097: Comparison binaries share source, flags and link order; Embench and CoreMark run the MyCPU sources on RSD

- Date: 2026-12-18
- Status: Decided
- Area: comparison
- Context: with "the same Embench source" the instruction counts still differed (crc32 -4.4%, matmult -16%, sha256 -8%). Cause: Lab `link.ld` defines `gp`, so the linker relaxed global accesses to `gp`-relative ones, one instruction less per access on MyCPU only (RSD's script has no `gp`). The IPC compare was then wrong, not the cores.
- Options considered: compare cycles instead of IPC when the counts differ; or make both builds the same.
- Decision: the same build on both cores. MyCPU links with `--no-relax-gp`; RSD runs the MyCPU sources (`scripts/rsd-run-embench-mycpu.sh`, `scripts/rsd-run-coremark-mycpu.sh`: same `main.c`, `boardsupport.c`, Lab libc / printf, flags, link order; only the platform glue differs). Result: Δinstret equal within 8 instructions on every bench.
- Reason: student: 「同一份binary吧」. CoreMark layout A/B (same pads on both cores, 10 layouts) replaced the uniform-shift pad noise of D-044.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Not done: `picojpeg` and `wikisort` do not fit RSD's 64 KiB ROM with Lab's libc; they are reported for MyCPU only and left out of the geo-mean.
- Affects: `comparison/results/ipc.csv`, `docs/ooo-harness.md`, M6 exit.

## D-098: `RsdMatched` gates jal / jalr / ret by the PHT as RSD; keep following RSD as closely as we can

- Date: 2026-12-19
- Status: Decided (RTL change not made yet: PROGRESS item 3c, for Cursor)
- Area: RTL / branch prediction
- Context: the same-binary CoreMark trace (`comparison/results/coremark-gap.md`, commit `e4236b4`) showed that RSD predicts a branch taken only when the BTB hits **and** the PHT counter's MSB is set, for every branch, `jal`, `jalr` and `ret` included (`Gshare.sv`: `brPredTaken[i] = phtRV[i][PHT_ENTRY_WIDTH - 1] && next.btbHit[i]`). MyCPU predicted a BTB-hit `jal` / `jalr` / `ret` taken regardless of the PHT, which was not a recorded decision. Cursor added `gateUncondByPht` (default off); with it on: CoreMark 276290 → 277567 cycles (-0.5 %), slre IPC 1.2081 → 1.1833 (RSD 0.9288), Dhrystone and ud unchanged. The larger part of the gap (RSD's PHT counters at these entries are lower: < 2 on 30 % of BTB-hit unconditional lookups, MyCPU 8 %) is still open.
- Options considered: keep the gate off and record it as a difference; or turn it on in `RsdMatched` (D-027: copy RSD except RAS recovery).
- Decision: turn it on in `RsdMatched` (`gateUncondByPht = true` by default); and in phase 1 keep following RSD's route, as close to RSD as we can.
- Reason: student: 「打開 記決定 然後我們先走RSD的路線 所以盡量差不多? 你註記在工作那邊 我讓CURSOR跑」 (answer to Claude Code's question whether to turn it on per D-027).
- Proposed by / decided by: gap found by Cursor; question by Claude Code; decided by the student. Cursor makes the RTL change and runs the measurements.
- Affects: `CoreConfig.gateUncondByPht`, `docs/02`, `BenchRunSpec` / `EmbenchRunSpec`, co-sim cycle baseline, `comparison/results/ipc.csv`.
- Follow-up (2026-12-19, Cursor, under this decision's "follow RSD as closely as we can"): the PHT write trace (PROGRESS 3c)
  found the main cause of the CoreMark gap in RSD's global history, not in the PHT write path. Two RSD behaviours from
  `Gshare.sv` / `FetchStage.sv` / `RecoveryManager.sv` are copied, each behind a `CoreConfig` flag, on by default:
  - `ghShiftOnRestore`: RSD restores the history at the mispredicted branch's WB and redirects fetch one cycle later
    (`PHASE_RECOVER_0`); the IF group of that cycle shifts the restored history again. In the RSD trace, 1541 + 40 of
    the 7100 EX mispredicts were followed by such a shift.
  - `ghShiftAfterJump`: RSD's IF lanes all shift the history (only a predicted-taken conditional branch stops it), so
    a BTB-hit conditional branch in the slot after a predicted-taken `jal` / `jalr` / `ret` shifts it too; MyCPU's
    fetch had already killed that slot.
  With both on, CoreMark (pad0) 277567 -> 312789 cycles, IPC 0.9588 vs RSD 0.9217 (+4.0 %, was +17.2 %); EX mispredicts
  6672 vs RSD 7394. Not a new choice by the student; recorded here because it follows from this decision.


## D-099: `picojpeg` and `wikisort` are exceptions in the Embench comparison

- Date: 2026-12-19
- Status: Decided
- Area: comparison
- Context: with Lab's libc and printf, `picojpeg` and `wikisort` do not fit RSD's 64 KiB ROM (D-097), so they have no RSD number. MyCPU runs both.
- Options considered: (1) list them as exceptions and take the geo-mean over the 13 that run on both; (2) a bigger ROM on RSD; (3) a smaller printf on both cores.
- Decision: option 1. The two are run and reported on MyCPU only, marked "no RSD side" in `ipc.csv`, and left out of the geo-mean against RSD.
- Reason: student: 「用例外吧」. Changing RSD's ROM or the shared libc would move the comparison away from the frozen RSD.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Affects: `comparison/results/ipc.csv` (`embench-geo`), `MILESTONES.md` (M6 exit).

## D-100: MyCPU's Embench is built at RSD's code addresses for the comparison

- Date: 2026-12-19
- Status: Decided
- Area: comparison
- Context: the two linker scripts put the same code `0x15e4` bytes apart (4 modulo 8), so the I$ lines, fetch groups,
  I$ sets and PHT / BTB indexes differ. nsichneu's whole +15.2 % is this (RSD with its code at MyCPU's alignment:
  +0.0 %), and the layout alone moves other benches by up to 14 points (`comparison/results/embench-gap.md`).
- Options considered: (1) build MyCPU's Embench with `bench/coremark-mycpu/link-rsdlayout.ld` (code at RSD's
  addresses modulo 64 KiB) and rerun MyCPU; (2) pad RSD to MyCPU's alignment (qrduino no longer fits RSD's ROM, data
  addresses still differ); (3) keep both layouts and report an average over several pads.
- Decision: option 1. RSD stays as it is. Data addresses still differ (RSD `.data` at `0x80000000`).
- Reason: student chose option 1 (Cursor's recommendation) when asked.
- Proposed by / decided by: options by Cursor; decided by the student.
- Affects: `scripts/build-embench-mycpu.sh` (`LDSCRIPT`), MyCPU Embench rows in `comparison/results/ipc.csv`,
  `docs/02` checklist (timed code address).

## D-101: ud's gap is recorded as an intended difference (RSD's replay releases a dependent load)

- Date: 2026-12-19
- Status: Decided
- Area: comparison / RTL
- Context: on ud RSD has 1478 store-load order violations, MyCPU 4. In RSD a store whose data is a divide result issues
  early and goes to the replay queue; a load the MDT predicts dependent waits only on the issue-queue bits of older
  stores, so it is released when the store issues and runs before the replayed store. MyCPU's predicted-dependent load
  waits in the LSQ until every older store has its address, and a divide wakes its consumers only at write-back
  (D-019). Not the predictor and not the layout (`comparison/results/embench-gap.md`).
- Options considered: (1) an exception like D-099; (2) copy RSD's behaviour into `RsdMatched` (release at the store's
  issue, wake divide consumers early with a replay); (3) record it as an intended difference and keep ud in the
  geo-mean.
- Decision: option 3. MyCPU's scheduler stays as it is; ud stays in the geo-mean, with this difference noted.
- Reason: student chose option 3 when asked.
- Proposed by / decided by: options by Cursor; decided by the student.
- Affects: `comparison/results/ipc.csv` (ud note), `comparison/results/embench-gap.md`.

## D-102: MyCPU benchmark IPC is measured with a C++ Verilator harness

- Date: 2026-12-19
- Status: Decided
- Area: verification / comparison
- Context: `EmbenchRunSpec` / `BenchRunSpec` (ChiselSim) read several signals from Scala every cycle, a round trip to
  the simulator process each. They run 1400 to 1800 cycles/s, so the 15 Embench benches take about 9 hours for one
  code layout. A C++ harness around the same `CoreSystem` gives the same timed cycles (CoreMark 312789, Dhrystone
  773463, ud 816441, slre 2256252) at about 25000 cycles/s with three other simulations running.
- Decision: benchmark numbers for MyCPU come from the C++ harness (`sim/bench_main.cpp`,
  `scripts/build-bench-sim.sh`, `scripts/run-bench-sim.py`). Co-simulation and the unit tests stay on ChiselSim. The
  D-100 rerun of Embench uses the new harness in place of Cursor's ChiselSim runs.
- Reason: student: 「可以 我其實可以讓CURSOR那邊停下來 重新跑這個 因為那邊要跑的東西真的太久了」.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Affects: `docs/ooo-harness.md`, `comparison/results/ipc.csv`. `EmbenchRunSpec` / `BenchRunSpec` stay as a cross-check.

## D-103: each M7 change is measured on three code layouts, CoreMark first

- Date: 2026-12-19
- Status: Decided
- Area: comparison
- Context: the code layout alone moves a bench by up to 14 points (`comparison/results/embench-gap.md`), more than the
  gain expected from one M7 change, so a single layout can show luck as a gain. With the C++ harness (D-102) three
  layouts are affordable: CoreMark takes seconds per run, the Embench set about 8 minutes per layout.
- Decision: run CoreMark on 3 layouts for every M7 change; run Embench on 3 layouts only for the changes that look
  promising on CoreMark. The same binaries are used before and after a change.
- Reason: student agreed (「同意」) to Claude Code's recommendation.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Not decided yet: which three layouts, and what CoreMark gain counts as promising.
- Affects: `MILESTONES.md` (M7), `docs/ooo-harness.md`.

## D-104: remaining gaps to RSD are explained, not tuned away

- Date: 2026-12-19
- Status: Decided
- Area: comparison / M6
- Context: after the D-100 rerun the suites are within D-085's 5 % (CoreMark +4.0 %, Dhrystone +3.3 %, Embench geo-mean
  +4.78 %), but 6 of 13 Embench benches are outside it: slre, ud, sglib-combined, qrduino, nettle-aes, crc32.
- Decision: stop changing `RsdMatched` to push single benches under 5 %. Find the cause of each gap and write it down.
- Reason: student: 「不要一直壓超過的地方了 我感覺 就把問題找出來 寫原因就好 因為我們就不是直接把RSD的架構 根據他的SV轉成Chisel
  是我們自己搞得 所以有差距是必然 有辦法解釋即可嗎?」. Claude Code confirmed that D-085 already allows larger gaps that are explained.
- Proposed by / decided by: the student.
- Affects: M6 exit criterion (`MILESTONES.md`), `comparison/results/embench-gap.md`.

## D-105: M7 picks its configuration on CoreMark alone; Embench runs only after that commit (changes D-103)

- Date: 2026-12-19
- Status: Decided
- Area: comparison / M7
- Context: D-103 let promising changes run Embench before the choice. That conflicts with the M7 rule (`MILESTONES.md`):
  the best configuration is chosen by CoreMark IPC alone and committed before the other suites run. Claude Code missed
  this when proposing D-103.
- Decision: (1) each change runs CoreMark only, on 3 code layouts, judged by the average; (2) the best configuration is
  chosen on that and committed; (3) only then do Dhrystone and Embench run, also on 3 layouts, for the best configuration and
  for the single changes. Those results explain the contributions and do not change the choice.
- Reason: student: 「可以 GOGO」 to Claude Code's corrected proposal.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Supersedes: the Embench part of D-103.
- Affects: `docs/ooo-harness.md`, `PROGRESS.md` (M7).

## D-106: RSD's rule for predicted-dependent loads is an M7 candidate, not a change to `RsdMatched` now

- Date: 2026-12-19
- Status: Decided (candidate, not implemented)
- Area: RTL / M7
- Context: crc32 is 5.3 % slower than RSD because MyCPU wakes the users of a predicted-dependent load only when its data is back,
  while RSD keeps the load in the issue queue until the older stores have issued and then wakes its users as for a hit. A control build with RSD's
  rule (`verif/probe/held-load-wait-in-iq.patch`): crc32 -6.3 % cycles, ud -1.1 %, Dhrystone 0, CoreMark +1.0 %, one layout each; it matches
  Spike on every commit (`comparison/results/embench-gap.md`).
- Options considered: (a) put it in the core now: closer to RSD, but all M6 numbers have to be rerun; (b) record it as an M7
  candidate and measure it with the other items.
- Decision: (b) (student: 「候選好了」).
- Reason: not stated by the student. Claude Code's recommendation was (b) because M7 chooses on CoreMark alone (D-105) and CoreMark gets slower.
- Proposed by / decided by: options and recommendation by Claude Code; decided by the student.
- Affects: `docs/10-ideas.md` (I-22), `docs/01-architecture.md` 2.2, `PROGRESS.md`.

## D-107: the three code layouts of M7 are CoreMark padded by 0, 640 and 1280 bytes

- Date: 2026-12-19
- Status: Decided
- Area: comparison / M7
- Context: D-103 and D-105 need three layouts, chosen before the first measurement of a change.
- Options considered: pads of 0, 640 and 1280 bytes (about evenly spread over the 2 KiB of an I$ way; both cores' CoreMark was
  already built and RSD's already run).
- Decision: 0, 640, 1280 (student: 「同意 GOGO」).
- Reason: student agreed to Claude Code's recommendation.
- Correction to what the student was told: Claude Code said the padding goes in front of the program. It goes between `core_matrix.o` and
  `core_state.o`, so the list and matrix code and `main` stay where they are and the state, CRC and library code moves. All three pads
  are multiples of 8, so none changes which instructions share an 8-byte fetch line. Pads of 4, 644 and 1284 were run for
  comparison (`comparison/results/m7-baseline.csv`); replacing 640 by 644 is proposed to the student, not decided.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Not decided yet: the matching layouts for Embench and Dhrystone.
- Affects: `docs/ooo-harness.md`, `PROGRESS.md` (M7).

## D-108: M7 layouts are pads 0, 644 and 1280; TAGE is the first M7 item

- Date: 2026-12-19
- Status: Decided
- Area: comparison / M7
- Context: the pads of D-107 are all multiples of 8, so none changes which instructions share an 8-byte fetch line. 644 does.
- Options considered: keep 0, 640, 1280; or replace 640 by 644 (both cores already measured there).
- Decision: 0, 644, 1280, and TAGE first (student: 「可以 換吧 然後先TAGE」).
- Reason: student agreed to Claude Code's recommendation.
- Supersedes: the pads of D-107.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Affects: `docs/ooo-harness.md`, `comparison/results/m7-baseline.csv`, `PROGRESS.md` (M7).

## D-109: fetch across lines, at most 2 lines a cycle, is the second M7 item

- Date: 2026-12-19
- Status: Decided
- Area: RTL / M7
- Context: the spec requires fetch across lines as one of the four attribution changes, and asks to state how many lines a fetch may span.
  With 8-byte lines a fetch that starts at the second word of a line delivers one instruction.
- Options considered: one proposal, at most 2 lines a cycle, which is enough for 2 instructions from any start.
- Decision: do it next, with 2 lines (student: 「好 開始」).
- Reason: student agreed to Claude Code's recommendation.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Affects: `Fetch`, `ICache`, `CoreConfig.CrossLine`, `docs/ooo-configs.md`.

## D-110: the M7 window is twice RSD's: ROB 128, IQ 32, LQ 32, SQ 32, 128 physical registers

- Date: 2026-12-19
- Status: Decided
- Area: RTL / M7
- Context: the spec's "window" change scales reorder buffer, issue queue, load and store queues and physical registers together.
- Options considered: one proposal, all of them doubled.
- Decision: doubled (student: 「可以」).
- Risk named by the student: 「這個就真的是VIVADO上面最大的影響要出來了 這個只要加大 時序收斂與面積功耗絕對是最大的問題」. The configuration is still chosen on
  CoreMark IPC alone (D-105, the spec's rule); area and timing are measured at M9 and reported as IPC times frequency.
- Proposed by / decided by: sizes by Claude Code; decided by the student.
- Affects: `CoreConfig.Window`, `docs/ooo-configs.md`, M9.

## D-111: cycle accounting asks for a full structure before the reason at the head

- Date: 2026-12-19
- Status: Decided
- Area: Measurement / M7
- Context: a cycle without a commit counts in one category only, and the spec wants a stated priority. In its list "reorder buffer full", "issue queue full" and
  "load or store queue full" come after the reasons at the ROB head; in that order they are almost always 0.
- Options considered: the list's order; full structures first.
- Decision: full structures first (student: 「1.可以」 to the recommendation). Order: serialization or trap, front end empty, reorder buffer full, issue queue full,
  load or store queue full, head waits on a D$ miss, on a device, head executes, other.
- Proposed by / decided by: proposed by Claude Code; decided by the student.
- Affects: `scripts/cycle-partition.py` (`--priority window`, the default), `comparison/results/m7-cycle-accounting.md`; later `HpmClassifier`.

## D-112: the M7 width is 4

- Date: 2026-12-19
- Status: Decided
- Area: RTL / M7
- Context: the spec's "width" change widens fetch, rename and commit together, with the issue classes stated.
- Options considered: 3, recommended by Claude Code because two 8-byte lines always hold 3 instructions from any start, and timing is easier; 4.
- Decision: 4 (student: 「我是想要試試看4寬」). A fetch that starts in the middle of a line delivers at most 3, as a fetch spans at most 2 lines (D-109).
- Open: the number of int ALUs was not chosen. Claude Code measures 3 (its proposal) and 4.
- Decided by: the student.
- Affects: `CoreConfig.Width4` and the configurations built on it.

## D-113: per-slot branch history (I-23, `ghPerSlot`) is a candidate for the best configuration

- Date: 2026-12-19
- Status: Decided
- Area: RTL / M7
- Context: with RSD's rule every slot of a fetch group is looked up with the history from before the group. Letting a slot see the branches before it gives +4.6 % CoreMark IPC
  with gshare at 4 wide, and with TAGE at 4 wide -0.1 % (3 int ALUs) or +1.6 % (4), about the size of the layout noise.
- Options considered: a candidate (recommended by Claude Code); an experiment only.
- Decision: a candidate (student: 「同意 反正我們可以列一個表格出來做對照啊」). All measured configurations are listed in one table.
- Cost named with the proposal: the lookup waits for the number of branches in the earlier slots, so the path in the fetch cycle gets longer; Vivado has to show it (M9).
- Decided by: the student.
- Affects: `docs/ooo-configs.md`, `docs/10-ideas.md` I-23.

## D-114: the 4-wide core has 4 int ALUs

- Date: 2026-12-20
- Status: Decided
- Area: RTL / M7
- Context: left open in D-112. Mean CoreMark IPC with TAGE at 4 wide: 1.2130 with 3 int ALUs, 1.2234 with 4; with per-slot history (I-23) 1.2113 and 1.2429.
- Options considered: 3; 4, recommended by Claude Code.
- Decision: 4 (student: 「四個吧 我感覺計算是重要的 所以四個我是感覺會好一些?」).
- Cost named with the proposal: one more set of register-file ports and bypass paths; area and timing have to be shown by Vivado (M9).
- Decided by: the student.
- Affects: the candidates for the best configuration in `docs/ooo-configs.md`.

## D-115: the larger window is not a candidate; the best configuration is `TageWidth4Alu4Slot`

- Date: 2026-12-20
- Status: Decided
- Area: M7, choice of the best configuration
- Context: the spec takes the candidate with the highest CoreMark IPC. With the larger window the mean of three layouts is 1.2476, without it 1.2429 (+0.4 %), but two of the three layouts are slower with it.
- Options considered: A, the larger window is not a candidate (recommended by Claude Code: the difference is inside the layout noise, and it doubles ROB, IQ, LSQ and registers); B, it is a candidate and then has to be chosen.
- Decision: A (student: 「A吧」). The best configuration is `TageWidth4Alu4Slot`.
- To be stated in the report: the window was left out after its CoreMark result was seen. No Dhrystone or Embench IPC had been looked at for any M7 configuration.
- Decided by: the student.
- Affects: `docs/ooo-configs.md`. The window stays in the ablation results.

## D-116: `mhpmevent` gets 5 bits, and `mhpmcounter3` to `mhpmcounter31` are all implemented

- Date: 2026-12-20
- Status: Decided
- Area: RTL / M7, counters
- Context: the new partition and the event counters of the spec are 23 events. T3's field has 4 bits and 8 counters. The spec asks for one of two ways, and to state which.
- Options considered: A, widen the field and implement more counters, so that one run counts everything (recommended by Claude Code); B, keep 4 bits and 8 counters and collect over several runs.
- Decision: A (student: 「A」).
- Area is not an argument against it: the spec disables the performance counters for synthesis.
- Decided by: the student.
- Affects: `CoreEvents`, `CsrFile`, `CoreConfig.hpmCounters`; T3's event IDs 1 to 8 no longer apply to this core.

## D-117: schedule to the deadline: BRAM and a first Vivado run first, then more performance work, RTL freeze on 2027-01-05

- Date: 2026-12-21
- Status: Decided
- Area: M7 to M10, order of work
- Context: student: 「其實我們應該還有時間做更多? 因為現在才21號 但是實際要交是下個月19號 其實還有時間」. The spec asks for the caches in BRAM; the I$, D$ and BTB are flip-flops now.
- Decision: the schedule proposed by Claude Code (student: 「可以」):
  - 12/21 to 12/27: caches (and the BTB) out of flip-flops, the caches into BRAM, with the same cycles as far as possible; first Vivado run.
  - 12/28 to 1/4: further performance changes, chosen when the area and timing are known.
  - 1/5: RTL freeze, only bug fixes after it.
  - 1/5 to 1/8: every listed configuration through all tests; IPC and Vivado again.
  - 1/9 to 1/17: report, development log, the student's video. 1/18 is spare.
- The full verification of the other configurations waits for the freeze, as it would have to be repeated.
- To be stated in the report if the best configuration changes: the Dhrystone and Embench results of `TageWidth4Alu4Slot` were known by then. The choice is still made on CoreMark alone (D-103), and nothing is tuned for single Embench programs.
- Decided by: the student.
- Affects: `PROGRESS.md`, `MILESTONES.md` (M8 is finished after the freeze).

## D-118: the physical register file goes from flip-flops to LUT RAM with a live value table

- Date: 2026-12-21
- Status: Decided
- Area: RTL / synthesis
- Context: D-026 kept flip-flops until Vivado showed the cost. The second synthesis of the whole core (xc7z020, out of context) gives 7,975 LUTs for `RsdMatched` and 10,232 for `TageWidth4Alu4Slot`, one of the largest modules of each; the best configuration does not fit the chip yet.
- Options considered: keep the register array; (b) of D-026, one LUT RAM copy per write port and a table that says which copy was written last for each register, as RSD (recommended by Claude Code).
- Decision: (b) (student: 「可以 改」). Read and write timing stay the same, so the cycles do too.
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `exec/PhysicalRegFile`, `common/Ram` (`MultiWriteRam`); supersedes the first part of D-026.

## D-119: the best configuration becomes 3 wide (`TageWidth3Alu3Slot`), a trade-off for area and timing

- Date: 2026-12-21
- Status: Decided
- Area: configuration / synthesis
- Context: after the M9 area work (same cycles), out-of-context synthesis on the xc7z020 (53,200 LUTs) gives `TageWidth4Alu4Slot` 55,524 LUTs (104%, 53,679 with `-directive AreaOptimized_high`) and a slowest path of 31.3 ns, so it cannot be placed and routed on the chip. The student asked what a 3-wide core gives. `TageWidth3Alu3Slot` is `TageWidth4Alu4Slot` with fetch, rename and commit 3 wide and 3 int ALUs: CoreMark IPC 1.191 (mean of the three layouts, D-108) against 1.243 (-4.2%), 44,993 LUTs (85%), slowest path 27.4 ns (synthesis estimate). By IPC over the path delay it is about 10% faster than the 4-wide core.
- Options considered: keep `TageWidth4Alu4Slot` and (A) shrink it further, (B) place and route it on a larger chip, (C) report only its synthesis on the xc7z020 (Claude Code recommended C with B); or make the 3-wide configuration the best one.
- Decision: the 3-wide configuration is the best one (student: 「先這樣 而且這個也可以說是比較 就完全可以說是為了權衡做出的決定」). The report presents it as a trade-off and compares it with the 4-wide core.
- To be stated in the report: the 3-wide configuration was measured on all 19 programs (Dhrystone and Embench included) in the same run as CoreMark, and the choice was made after seeing the area; D-103/D-105 choose on CoreMark alone, and the reason here is the chip's size.
- Proposed by / decided by: question by the student, measurement by Claude Code; decided by the student.
- Affects: `config/CoreConfig` (`TageWidth3Alu3Slot`), `sim/bench_main.cpp` (3 commit slots), `docs/ooo-configs.md`, `PROGRESS.md`; supersedes the choice of the best configuration in D-115 (and D-112/D-114 for the best configuration; `TageWidth4Alu4Slot` stays as a comparison).

## D-120: start cutting the long single-cycle chains for a higher clock now, as exploration

- Date: 2026-12-21
- Status: Decided
- Area: RTL / timing
- Context: after place and route (comparison/results/m9-vivado.md) RSD runs at 63.6 MHz or more, `RsdMatched` at 41.6 MHz and `TageWidth3Alu3Slot` at 35.6 MHz, so the best configuration is behind RSD in IPC × Fmax (42.4 against 59.0). The student asked whether to split the pipeline further ("14 stages or more"). Of the 3000 worst paths almost all are chains through several modules in one cycle: ROB commit and flush → freed registers → free list → rename ready → fetch stall and next PC → I$ tag and hit → I$ replacement bits; ROB → LSQ; LSQ load pick → D$ address → MSHR line check → replay → violation record. More stages leave these chains in one cycle; a register has to cut each chain. Proposed cuts (Claude Code): (1) registers freed at commit reach the free list a cycle later; (2) a queue between fetch and rename (idea I-18); (3) I$ replacement bits a cycle later; (4) LSQ load pick and D$ conflict check from the previous cycle's state. Each may cost cycles, so each is measured in IPC and Fmax and kept by IPC × Fmax.
- Options considered: start the cuts now; or wait for 12/28-1/4 as in D-117.
- Decision: start now (student: 「開始切 不然現在也不確定要做啥 就當探索方向」), as exploration.
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `rename/FreeList`, `frontend/*`, `cache/ICache`, `lsu/Lsq`, `cache/DCache`; changes are kept only by measurement.

## D-121: the HackMD development log is updated every working day by the agent, with the token kept outside the repo

- Date: 2026-12-21
- Status: Decided
- Area: process / deliverables
- Context: the instructor's mail of 2026-12-20 requires at least five meaningful, incremental HackMD updates a week until 2027-01-19, with public images and no replacing of the whole document. The student's note is https://hackmd.io/@dges5202/arch2026-term-project (first version 2026-12-21). The student had put the HackMD API token in `docs/00-requirements.md`; it was moved to `~/.config/hackmd.token` before any commit, and the student knows it also appears in this chat.
- Options considered: the student pastes each update by hand; the agent appends an entry every working day through the API (`scripts/hackmd-push.py`, mirror in `notes/hackmd/`) and the rule goes into `AGENTS.md` (Claude Code recommended); regenerate the token now.
- Decision: the second, so that no day is forgotten (student: 「是不是要寫一下AGENT.MD 讓我們每天都會更新一次 避免忘記?」). The student accepts the risk of the token having been in the chat and does not regenerate it now (student: 「沒差 我可以接受這個資安風險」).
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `AGENTS.md` (new section), `scripts/hackmd-push.py`, `notes/hackmd/`; M10 (HackMD development log).

## D-122: the aim of the timing work is IPC × Fmax at or above RSD's; RSD's Fmax is measured at tighter clock targets

- Date: 2026-12-21
- Status: Decided
- Area: M7 / M9, goal and method
- Context: after place and route (`comparison/results/m9-vivado.md`) `TageWidth3Alu3Slot` has IPC × Fmax 42.4 against RSD's 59.0 (RSD 63.6 MHz is a lower bound: RSD met its 16 ns target, and Vivado stops improving a path once the target is met). To match RSD's 59.0 at the same IPC the clock would have to be about 49.5 MHz, a slowest path of about 20 ns instead of 28.1 ns. The student explained the reason for doing this now: 「目前還有時間 所以我才打算開始對這個做優化與權衡 1/19才交 所以還有時間」.
- Options considered: (a) aim for IPC × Fmax at or above RSD's and spend the time until the RTL freeze (D-117) on it; (b) accept "IPC higher, clock lower" and report it as a trade-off. For the method: run RSD again at tighter clock targets so that its Fmax is a value and not a bound, or keep 63.6 MHz as a lower bound (Claude Code recommended running it).
- Decision: (a), as a wish, not a promise (student: 「IPC × Fmax 追到 RSD 以上 這是我希望 但是能不能 就不好說」); and RSD is measured at tighter targets (student: 「可以啊」). If the aim is not reached, the report states the result as it is.
- Rules kept from D-120: every cut is kept by IPC × Fmax; every kept cut is checked against Spike (CoreMark, Dhrystone, some Embench) and the 49 co-simulation tests before the next; anything chosen after seeing results is written as such in the report.
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `comparison/results/m9-vivado.md` (RSD's row), RTL timing work until the freeze on 2027-01-05, the HackMD log.

## D-123: next timing steps: first the cuts that keep the cycles, then a deeper load pipeline

- Date: 2026-12-21
- Status: Decided
- Area: RTL / timing (D-120, D-122)
- Context: after five cuts (commits up to `3aa1b9c`) `TageWidth3Alu3Slot` is at 21.0 ns, 47.7 MHz (timing directives, 19 ns target), IPC × Fmax 57.1 against RSD's 71.1. Parity needs about 16.8 ns. The slowest paths are now in the LSQ: the load pick, the store-to-load forwarding check and the hit decision in one cycle; then the recovery signals that the dispatch waits on in the same cycle. Splitting the load path adds a cycle of load latency (wakeup, bypass, replay and violation timing change), several hours of work with an IPC cost.
- Options considered (Claude Code): (A) a load pipeline one stage deeper; (B) stop the timing work here and report it as it is; (C) first the changes that keep every cycle (D$ MSHR state worked out a cycle ahead, dispatch not waiting on this cycle's recovery signals), about 1 ns, then decide on A (recommended).
- Decision: C, then A (student: 「先C再A?」).
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `mem/DCache`, `mem/Lsq`, `Core` (dispatch), then the memory pipeline; each change measured and checked as in D-122.

## D-124: build the real one-stage-deeper load pipeline, as exploration

- Date: 2026-12-22
- Status: Decided
- Area: RTL / timing (D-120, D-122, D-123)
- Context: the cycle-keeping cuts of D-123 C are in (`361b9b2`); `TageWidth3Alu3Slot` is at best 20.1 ns, 49.7 MHz (timing directives, 20 ns target), IPC × Fmax 59.5 against RSD's 71.1 (84%). Smaller load-path cuts (a fresh load asking the D$ directly; late loads waking a cycle later) changed the timing by less than the run-to-run spread of place and route (up to 0.8 ns) and were dropped. The slowest path is fixed: the load's address against the 16 SQ entries, the decision that every byte is forwarded, and the wakeup, in one cycle. Cutting it means the data of every load comes a cycle later (load-to-use latency +1); simply setting the wake latency to 4 breaks programs, because the bypass is built for 3, so the LSQ, bypass and replay need changing, with an IPC cost.
- Options considered (Claude Code): (1) stop here, report the path and its cost (recommended); (2) build the real deeper load pipeline, a day or two, then measure.
- Decision: (2) (student: 「試試看做真的load多一級 反正目前還有時間 而且目前的也可以使用 就嘗試看看新的方向」). The current design stays usable; the new one is kept only if IPC × Fmax is better, measured and checked as in D-122.
- Proposed by / decided by: options by Claude Code; decided by the student.
- Affects: `mem/Lsq`, `Core` (load pipeline, wakeup, bypass, replay, violation timing), `exec/WakeLatency`.

## D-125: try two architecture ideas of our own: a two-speed load and a decoupled front end (FTQ)

- Date: 2026-12-22
- Status: Decided (exploration)
- Area: microarchitecture / timing (D-122, D-124)
- Context: the deeper load pipeline of D-124 (`TageWidth3Alu3SlotDL`, not committed) runs every program correctly but costs 7.5% CoreMark IPC; best 19.4 ns, 51.6 MHz, IPC × Fmax 57.1, below the committed design's 60.7 (19.74 ns, 50.7 MHz, 85% of RSD). The slowest paths are now the I$ hit → branch predictor tables → next PC, and the LQ pick → SQ compare / D$ request. The student asked for ideas of our own rather than known structures; Claude Code proposed four directions (decoupled front end, a separate memory pipeline, clusters, predicted forwarding) and three ideas drawn from our own measurements (a two-speed load, an adaptive replay state machine, FPGA-specific synchronous-read structures), noting that "never done before" cannot be guaranteed, so the report names the closest related work. Measured: loads that take every byte from the SQ are 6–8 per 1,000 instructions on CoreMark and Dhrystone (crc32 43, most Embench under 4), a few percent of loads.
- Decision: try both the decoupled front end (FTQ) and the two-speed load (student: 「我感覺可以嘗試上面的FTQ與下面的雙速LOAD 這兩個都可以說」). Two-speed load first: a predictor says whether a load may take bytes from a store; the others answer a cycle after EX without the SQ check on their path (checked a cycle later, a wrong guess is recovered like an ordering violation and trains the predictor); the predicted ones take the deep path of D-124.
- Kept only if IPC × Fmax is better, measured and checked as in D-122; the committed design stays usable.
- Proposed by / decided by: ideas by Claude Code; decided by the student.
- Affects: `mem/Lsq`, `Core` (load lane, wakeup), the dependence predictor; then `frontend/` for the FTQ.

## D-126: the project moves into the Lab fork as `6-ooo/` on branch `ooo`, with its history replayed

- Date: 2026-12-22
- Status: Decided
- Area: repository layout / process
- Context: the spec places the core in a task directory `6-ooo/` of the MyCPU tree (start commit `cac8a96`, an ancestor of the fork's `main`), and names `docs/ooo-harness.md`, `docs/ooo-configs.md` and `results/...` beside it. ADR-0001 (D-025) chose a standalone repository instead. Lab 3 was submitted on 2026-12-22 (fork `main` at `08e310b`, tags `assignment3-submitted` and `defense-2026-12-20`), and the student opened a branch `ooo` there. The fork's hooks and CI require a linear history in which every commit continues the hash chain of Change-Ids, and check every commit message (subject at most 50 characters, capitalized, imperative, no parentheses or `type:` prefix, body wrapped at 72, American spelling, no Chinese). This repository has 190 linear commits whose subjects run up to 207 characters.
- Options considered (Claude Code's list; the first of each was recommended): history: one import commit naming the source hash, keeping this repository as the evidence of development / every commit replayed with a message rewritten to the hook's rules, original author dates kept / every commit replayed as it is (CI fails on the messages). After the move: develop only in the fork / keep developing here and sync. Layout: the files the spec names at the fork's root `docs/` and `results/`, the rest under `6-ooo/` / everything under `6-ooo/`. Push: later / after the move is verified.
- Decision (student, by choosing in the question form): every commit is replayed with a rewritten message, the original author date kept; development continues only in the fork's `6-ooo/` and this repository is frozen; the files the spec names go to the fork's root `docs/` and `results/`, everything else under `6-ooo/`; nothing is pushed until the student decides.
- Rules of the replay, so that the history stays true: each replayed commit has the tree of its original under `6-ooo/` and nothing else; its body quotes the original subject and names the original commit (`Imported-from: <hash>`); author name, e-mail and date are the original's, the committer date is the day of the import. This repository stays as it is, as the evidence of the original messages. The move of the spec's files to the root and the changes it needs come after the replayed commits, as commits of their own.
- Proposed by / decided by: options by Claude Code; decided by the student. Reason: not stated.
- Affects: supersedes ADR-0001 (D-025) by ADR-0010; `AGENTS.md`, `PROGRESS.md`, the HackMD log (the source-code line).

## D-127: some working notes stay local and out of the public history; the Chinese design notes are published and translated later

- Date: 2026-12-22
- Status: Decided
- Area: repository / publication (D-126)
- Context: after the move (D-126) every file in git becomes public when the branch `ooo` is pushed, together with every commit of its history. The spec asks for an English, public development log, report and reproducible source. The student asked to sort the Markdown files of `6-ooo/` into those that stay local and those that are published (「你確認一下OOO裡面的MD 有些是要放在本地的 有些要放上去 你重新檢視一次」). Nothing had been pushed yet. The HackMD token was never in any commit (checked over the whole history of both repositories).
- Options considered (Cursor): for each file, local or public (proposed local: the two early `docs/07-*` drafts, `notes/learning/baseline-mycpu.md`, `docs/papers.md`, `docs/00-requirements.md`, the Cursor rule and `notes/hackmd/state.json`; proposed public: `notes/weekly/` with its AI disclosure, `decision.md`, the results; `PROGRESS.md` left to the student). For `docs/01-architecture.md`, `docs/08-branch-prediction.md` and `docs/10-ideas.md`, mostly Chinese: publish and translate to English later (recommended) / publish as they are / keep local. For the local files: rewrite the unpushed history without them and ignore them (recommended) / delete them in a new commit (their old versions would still be published).
- Decision (student, in the question form): local: `docs/07-implementation-outline.md`, `docs/07-lab3-reuse-by-milestone.md`, `notes/learning/baseline-mycpu.md`, `docs/papers.md`, `docs/00-requirements.md`, `.cursor/rules/ooo-mycpu.mdc`, `notes/hackmd/state.json` and `PROGRESS.md`; `notes/weekly/` stays public. The three Chinese design notes are published and translated to English later. The unpushed history is rewritten without the local files, and they are ignored.
- Done: `scripts/drop-local-files.py` took the eight paths out of every commit after `08e310b` and computed the Change-Ids again; 8 replayed commits that had changed only `PROGRESS.md` were left out (they remain in the frozen standalone repository). The files stay on disk, listed in `.gitignore`; public files no longer link to them.
- Proposed by / decided by: options by Cursor; decided by the student. Reason: not stated.
- Affects: `.gitignore`, `AGENTS.md`, `README.md`, `MILESTONES.md`, `vendor/mycpu-lab3/README.md`, ADR-0010; the translation of `docs/01-architecture.md`, `docs/08-branch-prediction.md`, `docs/10-ideas.md` (to do before the deadline).

## D-128: tidy the Markdown before the first push: one entry point, a results index, the Chinese design notes translated

- Date: 2026-12-22
- Status: Decided
- Area: documentation / publication (D-126, D-127)
- Context: after D-127 the student asked to tidy the Markdown and combine the important parts, after which the branch could be pushed (「我們先整理這邊的MD吧 把重要的整合一下 整合完應該就可以PUSH了?」). Found: the readme described a scaffold that no longer exists; `docs/03` and `docs/04` had unticked boxes and "fill versions" although the runs were done; `rtl/README.md` and `verif/README.md` were pointers; the 22 small `comparison/results/rsd-*.md` files had no map; the weekly notes stopped at 2026-12-16; three design notes were mostly Chinese (D-127 said to translate them later).
- Options considered (Cursor): which of the five tidying steps to do (rewrite the readme; index of the results; update stale documents; merge the 22 small result files; fill the weekly notes), and when to translate (before the push / after).
- Decision (student, in the question form): all five steps, and translate before the push.
- Done, and one deviation: the 22 result files are **not** merged. Ten scripts (`rsd-embench-bpw67-ab.sh`, `rsd-run-tage-v2.sh`, `rsd-run-embench.sh` and others) write them, so a merged file would be overwritten on a rerun and the scripts would have to change; 24 lines of `decision.md`, which is not edited after the fact, mention them. An index with the files grouped ([`comparison/results/README.md`](comparison/results/README.md)) gives the same map and keeps the scripts as they are. Also done: `README.md` rewritten (results, organization, map, build); `docs/03-verification.md` status table, with the best configuration marked as not yet rerun; `docs/04-comparison.md` filled; `AGENTS.md` "where code goes"; `rtl/README.md` and `verif/README.md` removed; `notes/weekly/2026-12-19.md`; `docs/01-architecture.md`, `docs/08-branch-prediction.md` and `docs/10-ideas.md` translated to English (the student's Chinese quotes are kept with an English translation after them); two broken links fixed.
- Proposed by / decided by: options by Cursor; the deviation by Cursor, to be confirmed by the student. Decided by the student. Reason: not stated.
- Affects: `README.md`, `AGENTS.md`, `MILESTONES.md`, `docs/01`, `docs/03`, `docs/04`, `docs/08`, `docs/10`, `comparison/`, `notes/weekly/`.

## D-132: the best configuration stays the 3-wide `TageWidth3Alu3Slot`, against the new spec rule; the difference is stated

- Date: 2026-12-22
- Status: Decided
- Area: method / success rule (D-115, D-119)
- Context: the spec of 2026-12-22 fixes the choice: the best configuration is the one with the highest CoreMark IPC alone among candidates that keep RSD-matched's caches and memory timing, committed in `docs/ooo-configs.md` before Dhrystone and Embench run. By the letter of that rule it is `TageWidth4Alu4SlotWindow` (CoreMark 1.2476, mean of three layouts): the larger window changes no cache, no MSHR and no memory timing, so it is a candidate. D-115 left it out because its gain over `TageWidth4Alu4Slot` (1.2429) is inside the layout noise. `TageWidth4Alu4Slot` does not fit the xc7z020 (55,524 LUTs, 104 %); D-119 made the 3-wide `TageWidth3Alu3Slot` (CoreMark 1.191) the best configuration after the area was known, and it is the one the timing work (D-120 to D-125) improves.
- Options considered (Cursor): (1) follow the rule: the best is `TageWidth4Alu4SlotWindow`, Vivado still runs it and reports that it does not fit, the 3-wide design is listed as a further trade-off design; (2) keep D-119 and state the difference from the rule and the reason in `docs/ooo-configs.md` (risk: judged as not following a fixed rule); (3) ask the instructor first and change nothing until the answer.
- Decision (student, in the question form): (2) keep the 3-wide configuration as the best one.
- Consequence to carry out: `docs/ooo-configs.md` and the report say plainly that the spec's rule picks `TageWidth4Alu4Slot`, give its IPC against RSD next to the 3-wide one, and give the reason (area; the 3-wide design is the one that can be built on the chip). The three ratios of the improvement target are reported for both. The student may still ask the instructor.
- Proposed by / decided by: options by Cursor; decided by the student. Reason: not stated.
- Affects: `docs/ooo-configs.md`, `comparison/results/m9-vivado.md`, the report, `results/synth.csv`.

## D-133: `mhpmevent` becomes 8 bits, as the new spec says

- Date: 2026-12-22
- Status: Decided
- Area: RTL / counters (supersedes the width in D-116)
- Context: D-116 widened `mhpmevent` from 4 to 5 bits for 29 counters. The spec of 2026-12-22 says: widen `mhpmevent` to 8 bits and implement `mhpmcounter3` to `mhpmcounter31` in `6-ooo/` only.
- Options considered (Cursor): widen to 8 bits as the spec says (the ACT4 expectations for this core and the verification are run again); keep 5 bits and record the difference (risk: contradicts the spec's wording).
- Decision (student, in the question form): widen to 8 bits.
- Proposed by / decided by: options by Cursor; decided by the student. Reason: not stated.
- Affects: `ooo.csr.Counters.eventBits`, `CsrFile`, `verif/act4/mycpu-ooo` (yaml, `sail.json`), `docs/09-module-spec.md`, `docs/03-verification.md`; the whole verification list runs again for every configuration after the RTL freeze.
## D-129: try the decoupled front end (FTQ) as an experiment, on a local branch, with the load experiments beside it

- Date: 2026-12-22
- Status: Decided (exploration)
- Area: microarchitecture / timing (D-122, D-125)
- Context: the two-speed load of D-125 (answer only on a D$ hit; a miss with every byte in the SQ answers a cycle later) costs almost no cycles (+0.01% on `TageWidth3Alu3Slot`) but did not raise Fmax: best 20.0 to 20.3 ns against the committed 19.74 ns, IPC × Fmax about 59 against 60.7. Several kinds of path sit at 19.5 to 20.5 ns: I$ hit to fetch, replay queue to PRF ready, LQ pick to D$ tag. A decoupled front end cuts only the first, so Claude Code proposed trying it for a day or two as an experiment, or stopping the timing work.
- Decision: try the FTQ, as an experiment (student: 「LOAD這邊呢 試試看FTQ 繼續 反正就當作嘗試」). The load experiments (deep load, two-speed load) come along as configurations, so that the FTQ can be measured with them.
- Work on a local branch `ftq` of the fork, not on `ooo`; nothing is pushed. Kept only if IPC × Fmax is better, measured and checked as in D-122.
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `frontend/` (fetch, branch predictor), `mem/Lsq`, `Core`, `config/CoreConfig`.

## D-130: measure a 2-wide TAGE configuration and compare the area with RSD module by module

- Date: 2026-12-22
- Status: Decided
- Area: evaluation (D-119, D-122)
- Context: a review by another AI tool (Gemini, pasted by the student) of the first `m9-vivado.md` proposed five changes. Two were already done (the I$ NRU update a cycle later; the violation's pc read a cycle later), the table placement in LUT RAM is deliberate (asynchronous reads keep the cycles). Two were not done: a module-by-module area comparison of `RsdMatched` with RSD (`report_utilization -hierarchical`), and a 2-wide TAGE configuration as a possible better fit for the xc7z020. 2-wide TAGE had a lower CoreMark IPC in M7 (`Tage` 1.110 against 1.1976 for `TageWidth3Alu3Slot`), so it wins on IPC × Fmax only above about 54.7 MHz (18.3 ns).
- Options considered (Claude Code): measure the 2-wide configuration (`TageCrossLineSlot`: the best configuration with one lane and one int ALU fewer) after the running measurement, and do the area comparison.
- Decision: do both (student: 「可以」).
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `comparison/results/m9-vivado.md`; possibly the choice of the best configuration (D-119), which would be a new decision.

## D-131: find out why the LSQ is five times the size of RSD's before going on with the FTQ

- Date: 2026-12-22
- Status: Decided
- Area: evaluation / microarchitecture (D-129, D-130)
- Context: the module-by-module area comparison of D-130 (`comparison/results/m9-vivado.md`) gives `RsdMatched` 13,344 LUTs more than RSD after synthesis; the LSQ is the largest part of it (5,705 against 1,074), and the slowest paths of `TageWidth3Alu3Slot` are now in the LSQ (load pick, store queue to the PRF ready bits). The first FTQ cut of D-129 (the branch predictor not waiting for the I$ hit) cost 0.3 % CoreMark IPC and gave 20.2 ns, no better. Claude Code proposed looking at the LSQ first, as it helps both area and clock, and asked whether to do that or go on with the full FTQ.
- Decision: look at the LSQ first (student: 「好 先查詢」).
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `mem/Lsq`; `comparison/results/m9-vivado.md`.

## D-134: measure the three designs with the spec's Vivado flow before deciding on more LSQ work

- Date: 2026-12-22
- Status: Decided
- Area: evaluation (D-122, D-131)
- Context: the spec of 2026-12-22 fixes the cost step: a 10 ns target with default strategies, frequency 1 / (10 - WNS), throughput from CoreMark IPC, for RSD's default, `RsdMatched` and the best configuration. The timing work so far used timing directives at 19 to 20 ns (RSD at 13 ns). The same spec requires byte-by-byte forwarding from the youngest older store, including partial overlaps, so forwarding from one store only (option A of D-131) is dropped; carrying each op's SQ and LQ position instead of ROB-tag searches (option B) is still allowed. Claude Code proposed running the spec's flow on the three designs first (about an hour) and deciding on option B after.
- Decision: run the spec's flow first (student: 「可以 GOGO」).
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `results/synth.csv`, `comparison/results/m9-vivado.md`.

## D-135: each load and store carries its own LQ / SQ entry instead of being found by ROB tag

- Date: 2026-12-22
- Status: Decided (exploration)
- Area: microarchitecture / area and timing (D-131, D-134)
- Context: with the spec's flow (D-134) `TageWidth3Alu3Slot` reaches 82 % of RSD's throughput (55.0 against 67.4); the slowest path of both our designs goes from an LSQ entry to the PRF ready bits. The LSQ is 5,705 LUTs against RSD's 1,074 (D-130); about 950 of them search all 16 entries by ROB tag (store write, load address, commit, the load at the ROB head) where RSD carries the queue position with the op. Claude Code proposed carrying the positions (option B of D-131), about one or two days, and said that it may lift the 82 % by a few points but will not close the gap (21.8 against 13.75 ns).
- Decision: try it (student: 「可以 嘗試看看 反正我們還有時間」).
- Kept only if every cycle stays the same and the area or the clock improves; checked as in D-122.
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `mem/Lsq`, `commit/Rob`, `common/Bundles` (`MicroOp`, `CommitRecord`), `Core`, `LsqSpec`.

## D-136: the timing work aims at RSD's clock with `RsdMatched` first, so that the wider configurations' IPC counts

- Date: 2026-12-22
- Status: Decided
- Area: method / timing (D-122, D-134)
- Context: grouping the worst path to every endpoint after place and route (`comparison/results/m9-vivado.md`) shows five separate families of paths at 17 to 21 ns in `RsdMatched` already (the flush from the ROB head, the SQ head to the D$, the load answer to the PRF ready bits, the replay queue to issue, the front end), where RSD has none above 13.4 ns. `RsdMatched` runs at 47.3 MHz against RSD's 72.7 MHz with the same parameters; the 3-wide configuration loses only 1.4 MHz more. Asked whether RSD gets its clock by keeping each cycle simple, Claude Code answered that RSD moves work out of the critical path where it costs few cycles (recovery a cycle after commit, positions carried with the ops, forwarding from one store; the last one is not allowed by the spec).
- Decision (student): the reference is RSD; `RsdMatched` must first come close to RSD's clock, so that the gains of the wider configurations (3 wide, TAGE) become real throughput (student: 「我們應該要以RSD為基準 我們應該要先讓RsdMatched進步 讓他可以做到接近RSD 這樣我們3寬之類的進步才有效果不是嗎? … 基礎距離RSD太多了 導致完全追不上不是嗎?」).
- Consequence: each cut is measured on `RsdMatched` with the spec's flow against RSD's 72.7 MHz, and may change cycles only in rare cases; the 3-wide configuration inherits the cuts. Order by breadth: the flush from the ROB head a cycle later first, then the SQ head to the D$, the load answer to the wakeup, the replay queue to issue, the front end. The carried queue positions of D-135 are kept as part of this.
- Proposed by / decided by: the analysis and order by Claude Code; the aim decided by the student.
- Affects: `commit/Rob`, `Core`, `mem/Lsq`, `mem/DCache`, `issue/`, `frontend/`.

## D-137: shrink the modules that RSD stores in LUT RAM or BRAM first, without changing cycles

- Date: 2026-12-22
- Status: Decided
- Area: area and timing (D-136)
- Context: after the flush from the ROB head was moved a cycle later (commit 0548167, every cycle the same, `RsdMatched` 21.12 to 19.76 to 20.56 ns with the spec's flow), six families of paths stay at 17.5 to 20.4 ns, so cutting only the load path would leave the front end and the issue queue at about 18.5 to 19 ns. Module by module after place and route, `RsdMatched` has 32,951 LUTs against RSD's 20,425; the issue queue, scheduler and replay are about the same (+626), the rest is in the ROB (+3,235), the LSQ (+2,770), the D$ (+2,724), the front end and rename (+1,872), the PRF (+1,560) and the multiplier (+1,271). Asked whether `RsdMatched` has too much in it (student: 「RsdMatched目前有點書太多了? 對吧」), Claude Code compared the code: RSD keeps state in LUT RAM or BRAM and leaves only the logic that computes; ours keeps the ROB status bits, the D$ dirty and LRU bits and the PRF status bits in flip-flops, each with a write decoder and a wide read multiplexer, and the multiplier does not use the DSP pipeline registers. Making loads replay instead of waiting in the LQ (D-093) would change cycles and is the largest change; the byte-by-byte forwarding of the spec keeps the SQ data out of LUT RAM in any case. The comparison is in `comparison/results/m9-vivado.md`.
- Decision: first the three changes that keep every cycle: the D$ dirty and LRU bits in LUT RAM, the multiplier on the DSP pipeline registers, the ROB status in LUT RAM with the valid bits from the pointers as in RSD's active list; then measure again before deciding on the LSQ (student: 「可以 GOGOGO 你可以先把這個 紀錄在MD檔案裏面」).
- Kept only if every cycle stays the same; checked as in D-122, measured with the spec's flow as in D-136.
- Proposed by / decided by: comparison and order by Claude Code; decided by the student.
- Affects: `mem/DCache`, `exec/MulUnit`, `commit/Rob`, `Core`, `comparison/results/m9-vivado.md`.

## D-138: a load that misses the D$ is replayed instead of waiting in the LQ (RSD's way)

- Date: 2026-12-22
- Status: Decided (exploration)
- Area: microarchitecture / timing (D-093, D-136, D-137)
- Context: after D-137 (the D$ dirty and LRU bits in LUT RAM, the ROB entries in use from its pointers; every cycle the same, 32,951 to 31,159 LUTs) the slowest family of `RsdMatched` is still the load: in one cycle the LQ chooses one of its 16 entries that may start, the D$ tag is read and compared, the SQ is searched byte by byte, and the wakeup of the dependents is decided (20.4 ns, 23 levels; RSD 13.2 ns). It comes from D-093: a load that missed waits in the LQ for its MSHR, so every load starts from the LQ. The dependents are already replayed as in RSD (replay queue, `pendingMask`); only the load itself waits in the LQ. Claude Code proposed in a draft: the load goes from the pipeline register to the D$ without a choice from the LQ; the byte-by-byte forwarding (required by the spec) is split into the address compare (MT) and the data choice (MA); a load that misses goes into the replay queue with the MSHR it waits for and starts again when that MSHR has the line; device loads stay as they are. Estimate: the same cycles for a hit, a small change for a miss (within about 1 % on CoreMark), 1,000 to 2,000 LUTs less, about 18.5 ns (the front end and the issue queue next), 2 to 4 days.
- Decision: try it (student: 「可以 我們其實還有時間可以嘗試」).
- Unlike D-137 this changes cycles; kept if CoreMark IPC stays within about 1 % and the area and the slowest paths improve; checked as in D-122, measured with the spec's flow as in D-136.
- Proposed by / decided by: proposal by Claude Code; decided by the student.
- Affects: `mem/Lsq`, `exec/ReplayQueue`, `mem/DCache`, `Core`, `LsqSpec`.

## D-139: the goal is stated for each kind of configuration, not only for the best one

- Date: 2026-12-22
- Status: Decided
- Area: goal / evaluation (D-136)
- Context: with the spec's flow (D-134) the 3-wide best configuration was at 82 % of RSD's throughput (CoreMark IPC x frequency) and `RsdMatched` at 68 %; D-136 aims the timing work at `RsdMatched` first. While the load change of D-138 was measured, the student stated what the work is for.
- Decision (student): not only the 3-wide beating RSD; the 2-wide `RsdMatched` close to RSD, the 3-wide stably above RSD, and the TAGE configurations above RSD (student: 「我沒有打算只做到三寬贏過RSD 我是希望做到雙寬接近RSD 三寬穩定超過RSD TAGE超過RSD這種東西」).
- Consequence: each configuration is judged by the spec's throughput (CoreMark IPC x frequency, the spec's Vivado flow), not only by IPC; the timing work continues until the 2-wide is close to RSD, and the 3-wide and the TAGE configurations are measured with the same flow after each step.
- Proposed by / decided by: the student.
- Affects: `results/synth.csv`, `comparison/results/m9-vivado.md`, the report.

## D-140: the oldest-first select is added beside RSD's picker and chosen by a switch; both stay

- Date: 2026-12-24
- Status: Decided
- Area: RTL / process (D-023, D-086)
- Context: the student reads the issue queue before writing the oldest-first select by hand (D-086). The select policy is already a parameter (`CoreConfig.selectPolicy`, `rsdInterleaved` or `oldestFirst`, D-023); only the first has RTL. The slowest path of the three designs now runs from the replay queue through the issue queue's choice to the register ready bits, so a new select may change the clock as well as the IPC.
- Decision (student): keep both and choose by a switch, so that a regression does not mean doing the work again (student: 「我們到時候用開關的方式好了 兩邊都保留 這樣才不會到時候退步又要重搞一次」).
- Consequence: `rsdInterleaved` stays the default and the policy of `RsdMatched`; `oldestFirst` gets its own named configurations, so that each result (IPC on CoreMark, Dhrystone, Embench; the clock with the spec's flow) is measured against the same design with RSD's picker. The unused policy adds no hardware (the choice is made when the design is built). Each policy has its own unit test. The `oldestFirst` RTL is written by the student (D-086); AI tools may explain, review and run tests.
- Proposed by / decided by: the switch is the student's; Cursor listed what the select touches.
- Affects: `exec/IssueQueue`, `config/CoreConfig`, `IssueQueueSpec`, `docs/02-rsd-matched-params.md`.

## D-141: both oldest-first selects are measured on `RsdMatched` and `TageWidth3Alu3Slot`, then the age matrix keeps half its bits

- Date: 2026-12-24
- Status: Decided
- Area: RTL / evaluation (D-022, D-023, D-140)
- Context: the student wrote two oldest-first selects by hand (D-086), both on a 16 x 16 age matrix in flip-flops, written only when an entry enters the queue: `oldestInterleaved` (A) keeps RSD's interleaved groups and takes the oldest ready entry of each group; `oldestFirst` (B) takes the oldest ready entry of the class, then the oldest of the rest, one grant after the other. An assert compares every pair of valid entries with their ROB tags; the random test of `IssueQueueSpec` runs each of the three policies against a model of it.
- Decision (student): first B, then measure both on the 2-wide and the 3-wide configuration; after that, store only one bit of each pair of entries (120 flip-flops instead of 256), as `age(j)(i)` is `!age(i)(j)` for two valid entries (student: 「先做1 2你幫我 做完量測完 就改上三角」).
- Measured as in D-140: IPC on the 19 programs (CoreMark in three layouts, Dhrystone, Embench) with the bench harness, and LUTs and the clock with the spec's flow (D-134), against the same commit with RSD's picker. B chains the grants of a class, so it may cost clock on the 3-wide (three int grants).
- Configurations: `RsdMatchedOldest`, `RsdMatchedOldestFirst`, `TageWidth3Alu3SlotOldest`, `TageWidth3Alu3SlotOldestFirst`.
- Proposed by / decided by: the order is the student's; the configurations, the assert and the tests by Cursor.
- Affects: `exec/IssueQueue`, `config/CoreConfig`, `IssueQueueSpec`, `comparison/results/m9-vivado.md`.

## D-142: the wakeup of the dependents takes its fields from the issue queue's flip-flops, not from the uop RAM

- Date: 2026-12-24
- Status: Decided (to be kept only if every cycle stays the same)
- Area: timing (D-136, D-140, D-141)
- Context: the slowest path of all configurations with an oldest-first select runs through the choice into the register ready bits. After the choice (`oh`), the entry number goes to the address of the LUT RAM that holds the uop (fan-out 270 to 344), the uop is read and multiplexed, and its destination register sets the ready bit in the same cycle (`WakeLatency.Alu` is 1): 3.8 to 3.9 ns of the 17.2 and 20.8 ns of the slowest paths of `RsdMatchedOldestFirst` and `TageWidth3Alu3SlotOldestFirst`. The wakeup uses only `hasRd`, `prd`, `robTag`, `serialize`, `mdpWait` and `isDivOp` of the uop; `robTag`, `serialize` and `isDivOp` are in the entries already.
- Decision (student, on Cursor's proposal: 「先做第 1 項」): add `hasRd`, `prd` and `mdpWait` to the entry (about 16 x 8 flip-flops) and give the wakeup its fields from `Mux1H` of the entries by the chosen entry (`IssueQueue.io.wake`), not from the RAM read; the full uop is still read from the RAM for the stages after. An assert compares the two in simulation.
- Kept only if every cycle of the 19 programs stays the same and the clock or the area improves; measured with the spec's flow as in D-141, on the RSD picker and on both oldest-first selects. The select logic written by the student (D-086) is not touched.
- Proposed by / decided by: proposal by Cursor; decided by the student.
- Affects: `exec/IssueQueue`, `Core`, `IssueQueueSpec`, `comparison/results/m9-vivado.md`.

## D-143: the replay queue's block applies to what the issue queue chose, and the kill check takes the tag from the entries

- Date: 2026-12-24
- Status: Decided (to be kept only if every cycle stays the same)
- Area: timing (D-142)
- Context: with the wake fields from the entries (D-142), every ready-bit path of the configurations with an oldest-first select fell off the top, and the slowest path moved to the valid bit of the IS stage. Two things are in it that are not the choice itself: the replay queue's `issueBlock` (`popFire` or almost full, 5 ns after the clock edge on the 3-wide) sits at the start of the choice, as a term of every entry's ready bit; and `killed(tag)` of the IS stage takes the ROB tag of what was chosen from the RAM that holds the whole uop (fan-out 198), though the entries have it.
- Decision (student, on Cursor's proposal: 「先做第 1 項」, the same line of work): apply `issueBlock` to the choice, not to the entries' ready bits (the grants and the valid bits are zero while it is set; the count of ready and not chosen too), and take the tag for the kill check from `IssueQueue.io.wake`. Nothing changes for the replay queue's own entries.
- Kept only if every cycle of the 19 programs stays the same and the clock or the area improves; the random test of `IssueQueueSpec` now sets `issueBlock` in one cycle of six; measured as in D-141.
- Proposed by / decided by: proposal by Cursor; decided by the student.
- Affects: `exec/IssueQueue`, `Core`, `IssueQueueSpec`.

## D-144: an interrupt is taken with the cause seen a cycle earlier, in `mcause` and the vector too

- Date: 2026-12-25
- Status: Decided
- Area: correctness (D-136)
- Context: since commit `0548167` (D-136, the interrupt a cycle after the pipeline is seen empty) the golden model failed on 8 of the 12 random programs of `RsdMatched` (the last full pass was on 2026-12-22). The core takes the interrupt seen in the previous cycle and its retire record has that cause, but `CsrFile` wrote `mcause` (and chose the vector) from the request of the cycle it is taken. A software interrupt set by a store that had just retired arrives in between: the record said 7 (timer), the handler read 0x80000003 from `mcause`.
- Decision (student: 「先修隨機程式的那個問題」): `TrapPort` gets `irqCause`, the cause the core registered when it saw the request; `CsrFile` writes it into `mcause` and adds it to `mtvec` in vectored mode. Its assert now asks for that interrupt to have been requested in the previous cycle. Not chosen: taking the interrupt only if the request is unchanged, because that puts the CSRs back in front of the flush, the slowest path that D-136 removed. The interrupt is taken as if at the cycle it was seen; one that arrives in between waits for the handler's `mret`, as it would have a cycle earlier.
- Result: golden model 12 of 12 random programs on `RsdMatched` and `TageWidth3Alu3Slot` (8 of 12 failed before); every cycle of the 19 programs the same on both; Spike the same on both. `scripts/verify-config.sh` passes every step on `RsdMatched` (act4 101 of 101 with `InterruptsSm`, unit tests, co-simulation). On `TageWidth3Alu3Slot` the same steps pass except act4 (98 of 101: the `slot PC register` assert of `Fetch` in `ExceptionsSm-00` and two `InterruptsSm_priority` tests) and 7 unit tests in 4 specs. `ExceptionsSm-00` and `InterruptsSm_priority_mie_M-00` fail the same way at `c773e3d` and at the commit before this one, and the same 7 unit tests fail at the commit before this one, so they are not from this change; they stay open.
- Proposed by / decided by: proposal by Cursor; decided by the student.
- Affects: `csr/CsrFile`, `Core`, `CsrFileSpec`.

## D-145: `Fetch` word-aligns a redirect target, and four 2-wide assumptions in the unit tests are fixed

- Date: 2026-12-25
- Status: Decided
- Area: correctness / verification (D-109, D-144)
- Context: the `TageWidth3Alu3Slot` check of D-144 found two open failures that also reproduced at `c773e3d`:
  1. `act4` failed on 3 of 101 tests (`ExceptionsSm-00`, `InterruptsSm_priority_mie_M-00`, `InterruptsSm_priority_mip_M-00`) with the `slot PC register` assert of `Fetch`, which also stopped `InterruptSpec` `t10` (`A misaligned load, store or jump`) and left `t11` and `t12` without a simulator (`SharedSim`). With `fetchMaxLines > 1`, `bufSlotPc(i)` kept `fetchPc(1, 0)` while `lineBase + (wordIdx << 2)` (and `slotPcs` when `fetchMaxLines == 1`) dropped it; `DecodeRedirect` can redirect to a 2-byte-aligned address on a misaligned jump or on wrong-path data after `.text` whose low byte is `0xef` (`0xfffebeef` at `0x80004000` in `InterruptsSm`).
  2. Four unit-test checks assumed 2 lanes or truncated an integer division: `RobSpec` enqueued `n / renameWidth` groups (`8 / 3 = 2`, 6 entries instead of 8); `CounterSpec` recorded a trailing spin jump retired in the same 3-wide commit cycle as `checkPc + 4`; `InterruptSpec` `t6` checked `slot == 1` instead of `slot > 0` (the 15-op loop retires in triplets after the divide, putting group boundaries in slot 2); `BackendPipeSpec` `t6` put 32 `nop`s before its branch, wrapping the 16-entry IQ free list onto `(15, 0, 1)` where `rsdInterleaved` starved slot 15 on lane 0 (`15 % 3 == 0 == 0 % 3`) until the branch flushed rename.
- Options presented:
  - Option A (chosen): word-align `io.redirect.target` at `Fetch` (`Cat(io.redirect.target(31, 2), 0.U(2.W))`, matching `fetchMaxLines == 1`, zero LUTs and zero delay) and fix the four unit tests.
  - Option B: suppress misaligned targets in `DecodeRedirect` too (rejected: could alter wrong-path I$ activity).
  - Fix `Fetch` only, or record without changing code.
- Decision (student: 「3-ISSUE的現在查吧」, then chose Option A): word-align `redirect.target` in `Fetch`, add a 2-byte-aligned redirect check to `FetchCrossLineSpec`, and fix the four unit tests.
- Result: `act4` 101 of 101 on `RsdMatched` and `TageWidth3Alu3Slot`; every cycle of the 19 programs identical on both; `scripts/verify-config.sh` passes every step on both (`lint`, `act4`, `golden`, `random`, `rv32emu`, `cosim`, `unit`).
- Proposed by / decided by: investigated and proposed by Cursor; decided by the student.
- Affects: `frontend/Fetch`, `docs/09-module-spec.md`, `FetchCrossLineSpec`, `RobSpec`, `CounterSpec`, `InterruptSpec`, `BackendPipeSpec`.

## D-146: the run to run spread of the Vivado flow and the cost of the issue queue's return wait are measured; the wait is kept for now

- Date: 2026-12-25
- Status: Decided (the measurement); adopting a shorter wait is open
- Area: measurement / issue queue (D-088, D-110, D-141)
- Context: the oldest-first selects differ from RSD's picker by a few tenths of a ns, and the student could not tell whether that is more than the flow's spread. The student also felt that the 3-wide core should be better (`Tage` to `TageWidth3Alu3Slot` gives +6.9 % CoreMark for 50 % more width), and the issue queue's return wait after a flush (D-088) was the known lever.
- Options presented: measure the noise first, then the critical path (select to uop RAM), and look at the 3-wide issue queue alongside; a shorter return wait only as a measurement until the student decides.
- Decision (student: 「我們先第四項 先確定雜訊的問題 再看第二項 我感覺第三項也一起順便做一做好了 ... 測量看看?」): measure. `CoreConfig.iqRenameHold` (default true, the same logic as before) and named configs `RsdMatched` and `TageWidth3Alu3Slot` with `Ret4`, `Ret8`, `NoHold`, and `TageWidth3Alu3SlotIq32Ret8`. RSD's rule stays in every existing configuration.
- Result: one netlist at three targets (9, 10, 11 ns) gives `Tmin` 16.537 to 16.923 ns for `TageWidth3Alu3Slot` and 16.287 to 16.956 ns for `TageWidth3Alu3SlotOldest` (spread 0.39 and 0.67 ns), so a clock difference below about 0.7 ns cannot be read from one run; throughput 70.11 to 74.83, all above RSD's 67.4 ([m9-vivado.md](comparison/results/m9-vivado.md)). The return wait costs 3.3 to 4.5 % of CoreMark on 3 lanes and 3.9 to 4.2 % on 2; 32 entries at the same wait give +0.9 % ([m7-attribution.md](comparison/results/m7-attribution.md)). The base configurations give the same cycles on the 19 programs as before; `IssueQueueSpec`, `ElaborateSpec`, `CsrFileSpec` pass.
- Not done: Spike, co-simulation and the cost in LUTs and clock of `Ret4`, `Ret8` and `NoHold`, which are needed before any of them can be adopted.
- Proposed by / decided by: proposal by Cursor; decided by the student.
- Affects: `config/CoreConfig`, `exec/IssueQueue`, `comparison/results/m7-attribution.md`, `m9-vivado.md`.

## D-147: rename does not wait for the issue queue's return in `Tage` and every configuration built on it; `RsdMatched` keeps RSD's rule

- Date: 2026-12-25
- Status: Decided
- Area: issue queue / configurations (D-088, D-146)
- Context: D-146 measured that the wait for the return of flushed IQ entries costs 3.3 to 4.5 % of CoreMark on 3 lanes and 3.9 to 4.2 % on 2, and that `iqRenameHold = false` removes a stall term instead of adding ports.
- Options presented: adopt `iqRenameHold = false`, or keep RSD's rule everywhere until the hardware cost is known.
- Decision (student: 「我是感覺RSDmatched這個不要用 但是我們自己做的 可以用 因為我們就是要贏過RSD 因此偏離是正常吧」): `RsdMatched` and the configurations made from it to attribute one change each (`CrossLine`, `Window`, `Width4`, `RsdMatchedOldest`, ...) keep RSD's rule; `Tage`, and so every configuration built on it (`TageWidth3Alu3Slot` and its `Oldest`, `OldestFirst`, `DL`, `FH` variants), sets `iqRenameHold = false`.
- Result: CoreMark IPC `Tage` 1.0978 -> 1.1332, `TageWidth3Alu3Slot` 1.1864 -> 1.2259 (+3.3 %), `TageWidth3Alu3SlotOldest` 1.2188 -> 1.2595 (+3.3 %), `TageWidth3Alu3SlotOldestFirst` 1.2687 -> 1.3162 (+3.7 %); on the 19 programs fewer cycles on 16 or 17, more on 1 or 2 (from -6.9 to +2.8 %). `scripts/verify-config.sh` passes every step on `Tage` and `TageWidth3Alu3Slot` (`lint`, `act4` 101 of 101, `golden`, `random`, `rv32emu`, `cosim`, `unit`); Spike the same on 17 of 17 on both. Vivado, one run at 10 ns: `TageWidth3Alu3Slot` 16.258 ns (61.5 MHz; the spread of D-146 was 16.54 to 16.92 ns), 41,397 LUTs (+983 against 40,414 for the same target, cause not analyzed), 14,863 FFs (-39); CoreMark IPC x MHz 75.4 (112 % of RSD's 67.4). Worst path: the decode valid bit to the write enable of the IQ entries.
- Tests: `BackendPipeSpec` `t6` expects 4 cycles more than the stage table instead of 6 without the wait (the ROB walk of the groups behind the branch then sets when RN goes on; 14 cycles measured on 2 and 3 lanes); `IssueQueueSpec` follows `iqRenameHold`, and its random test now runs every select both with and without the wait on any configuration; `InterruptSpec` `t2` and `t3` run 2000 cycles of the program instead of 1500, as the faster core used up the 1500 before the 40 interrupts.
- Proposed by / decided by: measured and proposed by Cursor; decided by the student.
- Affects: `config/CoreConfig`, `BackendPipeSpec`, `IssueQueueSpec`, `InterruptSpec`, `comparison/results/m7-attribution.md`, `m9-vivado.md`.

## D-148: the interrupt is taken from a register, and the IQ writes an entering group without waiting for the flush decision

- Date: 2026-12-25
- Status: Decided
- Area: timing (D-136, D-144)
- Context: after D-147 the worst path of `TageWidth3Alu3Slot` (10 ns, 16.258 ns) ran from the decode valid bits through the front end's occupancy into `takeIrq := irqSeen && occupiedR === 0`, then `takeTrap`, the flush decision, the kill of the group in DS, the IQ free-list slot, and the write enable of every IQ entry field and the uop RAM (17 levels, 84 % routing). The same family was second before D-147 (-6.65 ns at 10 ns). Of the 3000 worst endpoints, 628 were within 0.5 ns, and the replay queue and LSQ endpoints next in line started from the decode valid bits too.
- Options presented: A, make `takeIrq` a register; B, write the IQ entries and the uop RAM from the DS group alone and let the flush only keep the valid bits clear and the free list in place; both; or neither and look at the I$ to fetch slot PC path next.
- Decision (student chose A and B together, then a Vivado run): A: with fetch stopped while the interrupt is pending and IF to RN empty, only a line taken from the I$ in that cycle can be there in the next, so `irqSeen` also requires `!frontend.io.lineKeep` and `takeIrq := irqSeen`; the old check stays as an assert. B: every uop entering the IQ is younger than anything that can flush (an assert), so `Core` passes `dsV` without the kill; the IQ chooses slots and writes fields without the flush, and the flush keeps `valids` clear and does not pop the free list; `enqReady` no longer looks at the flush. The entries written then are free and are written again when they are taken.
- Result: every cycle of the 19 programs the same on `RsdMatched` and `TageWidth3Alu3Slot`; the interrupt notes of the 7 `InterruptSpec` tests (taken at most N cycles after they arrive) the same on both; `scripts/verify-config.sh` passes every step on both (`act4` 101 of 101, `golden`, `random`, `rv32emu`, `cosim`, `unit`; the IQ random test now also sends groups with a flush). Vivado (spec flow): `TageWidth3Alu3Slot` `Tmin` 15.718, 15.000, 15.489 ns at 9, 10, 11 ns (before D-147 16.537 to 16.923 ns), 40,429 to 40,482 LUTs, CoreMark IPC x MHz 77.99 to 81.73 (116 to 121 % of RSD's 67.4); `RsdMatched` 14.821 ns at 10 ns (14.65 ns before, one run each, within the spread), 29,222 LUTs, 65.08 (97 %). The worst paths are now the LQ's tags to the restart of a load (`lsq/restart_raddr`) on both, the violation to the replay queue head, the global history to TAGE's table address.
- Proposed by / decided by: analysis and both options by Cursor; decided by the student.
- Affects: `Core`, `frontend/Frontend`, `exec/IssueQueue`, `IssueQueueSpec`, `docs/09-module-spec.md`, `comparison/results/m9-vivado.md`.

## D-149: the prerequisite probe of the hooks no longer writes into the repository; four commits keep the author `t`

- Date: 2026-12-25
- Status: Decided
- Area: tooling (Change-Id hash chain, D-001 hooks)
- Context: the pre-push hook runs `scripts/check-prereq.sh`, which probes git in a scratch repository. A hook runs with `GIT_DIR` set, so the probe's `git config user.name t`, `user.email t@example.com` and its test commit ("Subject line here") went into the real repository: each of the three pushes of 2026-12-25 set that identity in the shared configuration and left a stray commit on the checked-out branch. Reproduced in a scratch clone with the old script (a commit by `t`, the name set) and checked with the fixed one (nothing changed).
- Options presented: keep the four pushed commits that carry the author `t` (`40d38c6`, `3329dbc`, `9b9a954`, `8908e49`, contents verified) and record why, or rewrite them with a force push (new hashes and Change-Id chain); push the fix now and clean up after the push, or after `ftq` is rebased, or patch the main worktree's copy first.
- Decision (student): keep the four commits as they are, recorded here; push the fix now and clean up after the push.
- Result: `check-prereq.sh` clears the repository's variables (`git rev-parse --local-env-vars`) before the probe. The identity is restored to the global one; the stray commits were removed before they were pushed; the unpushed commit by `t` was given the right author. The hook links to the copy in the main worktree (branch `ftq`), so until `ftq` has the fix a push can still do it: after each push, check `git config --local --get-regexp '^user'` and the branch tip.
- Proposed by / decided by: found and fixed by Cursor; decided by the student.
- Affects: `scripts/check-prereq.sh`.

## D-150: split the LSQ violation search across MA and WB, and drop `allocClear` and `lineKeep` from the replay and interrupt paths

- Date: 2026-12-25
- Status: Decided
- Area: timing (D-120, D-136, D-148)
- Context: after D-148, the top path on both `RsdMatched` (`14.821 ns`, 20 LUT levels, 0.60 ns ahead of the next family) and `TageWidth3Alu3Slot` (`15.000 ns` at 10 ns, `15.489 ns` at 11 ns, 20 LUT levels) was the 5-stage `AgeTag.isOlder` tournament tree over 17 LQ violation candidates running entirely in MA while WB only read a 16-entry `LutRam` and checked `AgeTag.isOlder`. Right behind it on `TageWidth3Alu3Slot` were `violInfo / irqSeen / sq_valid -> dispReady -> prf.io.allocClear -> replayQ.io.pendingNext -> headPre` (`-4.953 ns` at 10 ns, `-4.427 ns` at 11 ns, `-6.517 ns` at 9 ns, 17 to 19 LUT levels) and `gh -> TAGE -> fetchPc -> lineKeep -> irqSeen` (`-6.718 ns` at 9 ns).
- Options presented: do (1+2) in one commit and (3, IQ uop RAM read moved to IS) in a second commit before running full verification and Vivado (including `Oldest` and `OldestFirst`), or run (1+2) alone first, or (3) alone first, or a subset.
- Decision (student chose two commits in sequence: 1+2 first, then 3, then Vivado):
  1. Under `violLate`, `Lsq` reduces the violation candidates in MA to four group winners, registers them into WB, and finishes the 4-to-1 reduction in WB together with the combinational `restart` `LutRam` read; `Core` takes `violation` and `violationInfo` together in WB.
  2. `Core` passes `pendingLd` directly to `replayQ.io.pendingNext` without `& ~allocClear` (a newly allocated physical register from the free list cannot be a source of any live uop in `ReplayQueue`, checked by an assert).
  3. `Fetch.io.held` includes `outstanding =/= 0.U` from registers, replacing `Frontend.io.lineKeep` in `irqSeen`.
- Result: every cycle of the 19 programs identical on `RsdMatched` and `TageWidth3Alu3Slot`; `LsqSpec`, `ReplayQueueSpec`, `InterruptSpec`, `CoreExecSpec`, `ElaborateSpec` (39 tests) pass; full verification and Vivado measured together with D-151 below (`lq_robTag -> restart_raddr`, `allocClear -> replayQ`, and `lineKeep -> irqSeen` all gone from the top paths).
- Proposed by / decided by: analysis and options by Cursor; decided by the student.
- Affects: `mem/Lsq`, `Core`, `frontend/Fetch`, `frontend/Frontend`, `LsqSpec`, `docs/09-module-spec.md`.

## D-151: read the IQ uop RAM in IS instead of SC, and clock-enable the backend uop registers

- Date: 2026-12-25
- Status: Decided
- Area: timing / issue queue (D-086, D-142, D-143, D-150)
- Context: after D-142 and D-143 removed `IssueQueue.uops` (`MultiWriteRam`) from wakeup and kill, SC still read the ~250-bit uop payload combinationally from `issueIdx` (fan-out 270 to 344 across all live vector banks plus `RAM32M`), muxed it with `replayQ.io.pop.bits` (`popFire` fan-out ~900), and registered it into `isU -> rrU -> exU`, which Vivado collapsed into `SRL16E` shift registers (`rrU_reg_*_srl2`, `exU_reg_*_srl3`) lacking a clock-enable or reset. That path sat at `-4.816 ns` on `TageWidth3Alu3Slot` (10 ns), `-4.039 ns` on `RsdMatched`, and was the dominant bottleneck on the student's oldest-first pickers (`TageWidth3Alu3SlotOldest` `16.6 ns` and `TageWidth3Alu3SlotOldestFirst` `22.18 ns`, where the grant chain fed the 270-to-344-way RAM read address in the same cycle). Meanwhile the `IS` stage did nothing with `isU` except hold `robTag`, `isDiv`, and `cxValid` and forward the bundle to `rrU` on the next clock edge, while the selected IQ slot sits in `released` during `IS` and only enters `freeList` one cycle later (`released` -> `freeList`), so no dispatch can overwrite that `MultiWriteRam` slot during `IS`.
- Options presented: step 3 of the two-commit plan chosen in D-150 (keep the student's `oldestInterleaved`, `oldestFirst`, and `ageMatrix` logic untouched per D-086).
- Decision (student): register `issueIdxR = RegNext(issueIdx)` inside `IssueQueue` so `uops` (`MultiWriteRam`) is read in `IS` instead of `SC`; in `Core`, register only `isFromReplay`, `isReplayU` (direct FF-to-FF from `replayQ.headUops` without `popFire` enable), `isTag`, and `isDivCx` at `SC -> IS`, mux `Mux(isFromReplay, isReplayU, iq.io.issue.bits)` at `IS -> RR` into `rrU` under `when(isV)`, and clock-enable `exU`/`exA`/`exB`/`exOk*` under `when(rrV)` and `recU`/`recBad*` under `when(exV)` so Vivado maps them to `FDRE` flip-flops instead of `SRL16E`. Bidirectional assertions check `RegNext(wake)` against `issue.bits` in `IssueQueue` and `isUop.robTag === isTag` in `Core`.
- Result: every cycle of the 19 programs 100 % identical on `RsdMatched`, `RsdMatchedOldest`, `RsdMatchedOldestFirst`, `TageWidth3Alu3Slot`, `TageWidth3Alu3SlotOldest`, and `TageWidth3Alu3SlotOldestFirst`; `scripts/verify-config.sh` passes every step on `RsdMatched` and `TageWidth3Alu3Slot` (`lint`, `act4` 101 of 101, `golden`, `random` 12 of 12, `rv32emu`, `cosim`, `unit`); Spike agrees on 17 of 17 programs on `RsdMatched`, `TageWidth3Alu3Slot`, and `TageWidth3Alu3SlotOldest`. Vivado spec flow ([m9-vivado.md](comparison/results/m9-vivado.md)): `RsdMatched` `14.057 ns` (`71.14 MHz`), CoreMark IPC x MHz `68.62` (`102 %` of RSD's `67.4`); `RsdMatchedOldest` `13.579 ns` (`73.64 MHz`, faster than RSD's `72.7 MHz`), `71.91` (`107 %`); `RsdMatchedOldestFirst` `16.157 ns` (`61.89 MHz`), `64.03` (`95 %`); `TageWidth3Alu3Slot` `14.820 / 15.508 / 14.997 ns` at 9 / 10 / 11 ns (mean `15.11 ns`), `79.05 to 82.72` (`117 to 123 %`); `TageWidth3Alu3SlotOldest` `15.798 / 15.080 / 15.224 ns` at 9 / 10 / 11 ns, `79.73 to 83.52` (mean `81.99`, `118 to 124 %`, worst path now in the front end); `TageWidth3Alu3SlotOldestFirst` `18.033 ns` (`55.45 MHz`, `-2.04 ns` from D-143 and `-4.15 ns` from D-141), `72.99` (`108 %`, worst path now purely `prf/ready -> serial lane grants -> prf/ready`).
- Proposed by / decided by: analysis and proposal by Cursor; decided by the student.
- Affects: `exec/IssueQueue`, `Core`, `IssueQueueSpec`, `docs/09-module-spec.md`, `comparison/results/m9-vivado.md`.

## D-152: one results summary that both tools update after every measurement, and the oldest-first selects on `Tage`

- Date: 2026-12-25
- Status: Decided
- Area: process (results), configurations (D-141)
- Context: the numbers of the project were spread over `comparison/results/m9-vivado.md`, `ipc.csv`, the HackMD log and runs outside the repository. Claude collected them into a Claude Doc and listed what was missing: the area by module after the block RAM moves, the branch rates of the current TAGE configurations, a 2-wide `Tage` with the oldest-first selects, the block RAM count, and RSD's IPC on picojpeg and wikisort (which D-099 already leaves out: they do not fit RSD's ROM).
- Options presented: Claude proposed to measure the missing items; the student added that both tools should keep the numbers current.
- Decision (student): 「可以 那幾個先量測 你改Agent.md與Claude.md 讓你們兩個之後做實驗都會改這邊的數據」 (measure those first, and change AGENTS.md and CLAUDE.md so that both tools update these numbers in their later experiments).
- Result: `comparison/results/summary.md` holds the tables; `AGENTS.md` (section "Results summary") and the workspace `CLAUDE.md` require every run that gives one of its numbers to update it in the same commit, and Claude copies it into the Claude Doc (Cursor cannot reach the doc). `CoreConfig.oldestSelect` also builds `TageOldest` and `TageOldestFirst`; no other configuration changes.
- Proposed by / decided by: proposed by Claude; decided by the student.
- Affects: `AGENTS.md`, `comparison/results/summary.md`, `config/CoreConfig`, the workspace `CLAUDE.md` (not in git).

## D-153: the fetch slots for each case of the I$ ways, and the I$ range check for each early address

- Date: 2026-12-25
- Status: Decided
- Area: front end (`Fetch`, `ICache`, `LineMemPort`)
- Context: the 3-wide's worst paths at all three spec-flow targets were in the front end's next-address loop: the second line's I$ tag compare, through the way choice of the serial bits and the word choice of each slot, to the slot kills, the next address and the predictor's block RAMs; and the next address through the I$ range check into `req.ready`. Three earlier tries were dropped as slower (HackMD 12-25): the load answer's wake from a register and the I$ tags read early with `minstret` from a register (2-wide), and the next address worked out for each case of the ways (3-wide; it put nine copies behind the predictor).
- Options presented: Claude proposed (1) each slot's valid and serial bits for each case of the ways, chosen by the hits before one kill chain, leaving the predictor's path as it is; (2) the range check of each address the request chooses from; (3) a further front-end stage, which costs a bubble on taken branches.
- Decision (student): 「可以嘗試看看1 2」 (try 1 and 2).
- Result: cycle-exact (19 programs on `RsdMatched`, `TageOldest` and `TageWidth3Alu3SlotOldest`); `TageWidth3Alu3SlotOldest` at 9 / 10 / 11 ns: `14.865 / 14.893 / 14.682 ns` (from `15.798 / 15.080 / 15.224 ns`), 41,114 to 41,187 LUTs (+430), CoreMark IPC x MHz 84.57 to 85.78 (125 to 127 % of RSD, from 118 to 124 %). `verify-config.sh` passes on `RsdMatched` and `TageWidth3Alu3SlotOldest`; Spike agrees on 17 of 17 programs.
- Proposed by / decided by: proposed by Claude; decided by the student.
- Affects: `common/MemPort` (`opts`, `early`), `frontend/Fetch`, `frontend/ICache`, `frontend/IdealICache`, `Core` (tie-off), `ICacheSpec`.

## D-154: the D-153 front end only on the 3-wide configurations

- Date: 2026-12-26
- Status: Decided
- Area: front end (`Fetch`, `ICache`, `CoreConfig`)
- Context: after D-153, `TageOldest` closed at `14.276 / 13.981 / 13.888 ns` (9 / 10 / 11 ns), from `13.389 / 13.088 / 13.506 ns`. Its worst paths were outside the front end in both trees (the LSQ's load answer to `prf/ready`, the issue loop); the placer had moved the LSQ away from the PRF and the IQ. At five targets (9 to 11 ns, step 0.5) the mean Tmin was 13.42 ns before and 13.90 ns after, 22 of 25 pairs slower: more likely a small loss through placement than noise.
- Options presented: Claude proposed (1) a configuration switch so that D-153 is used only on the 3-wide configurations, and the 2-wide ones go back to the earlier front end; (2) keep D-153 and work on the LSQ to `prf/ready` path, which touches the IQ wakeup (the student's area, D-086).
- Decision (student): 「我選1」 (option 1).
- Result: `CoreConfig.fetchWayCases`, true on `TageWidth3Alu3Slot` and the configurations built on it. Elsewhere `Fetch` takes the slots from the chosen line and the I$ checks the range of the chosen address, as before D-153 (the ports stay, unused). The `TageWidth3Alu3SlotOldest` netlist is the same as D-153's. `TageOldest`: `13.492 / 13.210 / 13.560 ns`, 85.99 / 87.83 / 85.56 (128 / 130 / 127 % of RSD); `RsdMatched` (10 ns): `13.312 ns`, 72.46 (108 %). Cycles unchanged; `verify-config.sh` passes on both, Spike agrees on 17 of 17 programs on `TageOldest`.
- Proposed by / decided by: proposed by Claude; decided by the student.
- Affects: `config/CoreConfig`, `frontend/Fetch`, `frontend/ICache`.

## D-155: ready bits in the IQ entries, woken by tag (CAM)

- Date: 2026-12-26
- Status: Decided (in progress)
- Area: issue queue wakeup, PRF
- Context: the issue loop reads the PRF's 64-bit `readyMask` with two 64 to 1 multiplexers per entry, and writes the chosen `prd` back into it through a decode (about 3.0 ns and 5.9 ns of the 13.2 ns loop at 9 ns on `TageOldest`); the slowest path at 9 and 11 ns, `lsq/retryV` to `prf/ready`, also ends in that decode. D-009 chose a CAM; the RTL has a central scoreboard.
- Options presented: Claude proposed (A) a ready bit per source in each entry, set by a tag compare against every register set ready, or (B) a dependency matrix with A for loads and complex ops. Cursor's review (12-26) corrected the proposal: the tags must include the PRF write ports (a divide has no wake port); the sample at `enq` must take the same cycle's `allocClear` and the same cycle's sets; the 9 ns ranking puts the LSQ path first.
- Decision (student): A, with the review's corrections. 「CAM那邊我寫 其他的部分你寫好了」: the student writes the CAM in the IQ (D-086); Claude writes the rest.
- Done by Claude: `PhysicalRegFile.readySet` (the wake ports, then the write ports, of the registers set ready in the cycle), and the IQ inputs `readySet` and `allocClear`, wired in `Core`. Next, once the CAM is in: the load response may set `prf.ready` a cycle later, with the `enq` sample also comparing against the last cycle's load response.
- Affects: `exec/PhysicalRegFile`, `exec/IssueQueue` (inputs), `Core`, `IssueQueueSpec`.

## D-156: a late load response sets `prf.ready` a cycle later

- Date: 2026-12-26
- Status: Decided (timing to be measured)
- Area: issue queue wakeup, PRF, LSQ
- Context: with D-155 the IQ entries keep their own ready bits, and `prf.ready` is read only to sample them at `enq`. The slowest path at 9 ns on `TageOldest` went from `lsq/retryV` through the load response to the decode that sets `prf/ready`.
- Decision: the load response (`lsq.io.loadResp`) wakes the IQ entries in the cycle it returns, through an extra `readySet` port of the IQ, and sets `prf.ready` through its PRF wake port one cycle later (gated by the flush, as `wakeAfter` does). In that next cycle the PRF's `readySet` still carries it, so an entry that `enq` writes before `ready` has it still sees it. The IQ's CAM (D-155, the student's) is unchanged.
- Check: cycles identical to m159 on 19 programs for `TageOldest` and `RsdMatched`; unit tests 20/20.
- Affects: `Core` (the load response wake, the IQ's `readySet`).
