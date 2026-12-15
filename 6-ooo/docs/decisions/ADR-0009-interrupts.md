# ADR-0009: Interrupts are taken when the pipeline is empty, as in RSD

- Status: Accepted ([D-084](../../decision.md): match RSD first; PROGRESS item 01)
- Date: 2026-12-15
- Milestone: M3 rework

## Context

The core took an interrupt only when the ROB was empty, and `mepc` was a register set to `pc + 4` of the last
retired instruction. Four bugs, all now reproduced by `InterruptSpec` on the old RTL:

1. after a dual commit, `mepc` pointed at the older slot's next instruction, which had already retired;
2. after a taken branch, `jal`, `jalr` or `mret`, `mepc` was `pc + 4` instead of the target;
3. nothing stopped dispatch, so in a loop that keeps the ROB busy the interrupt was never taken;
4. `mtval` was always 0.

## Decision

As RSD v1.2.0 (`Privileged/InterruptController.sv`, `Controller.sv`):

- While `CsrFile.irq.valid` is high, NP sends no I$ request (RSD `npStageSendBubbleLowerForInterrupt`). The
  instructions already fetched go on and retire.
- The interrupt is taken when IF, PD, ID and RN hold nothing, the ROB is empty and no recovery or ROB walk is running
  (RSD `wholePipelineEmpty` and `unableToStartRecovery`).
- `mepc` is fetch's PC at that moment (RSD `interruptRetAddr = fetchStage.pcOut`). Every redirect has then reached
  fetch, so it is the next instruction in program order, whatever retired last.
- `mtval` by cause, as T3-02: the pc for a fetch fault and `ebreak`, the instruction word for an illegal CSR access,
  0 for `ecall` and interrupts. Taken from the ROB entry, so no new storage.
- An interrupt "between two commit slots" (spec) is the case where fetch stops between two groups that would have
  retired together; `InterruptSpec` hits it 24 times in 40 arrivals.
- `wfi` still retires as a nop (D-075); a pending interrupt is then taken before the next instruction, which is the
  same architectural result as "take the interrupt path instead".

## Consequences

- Latency from the interrupt line to the trap: up to 143 cycles in a loop of dependent divides, up to 27 in plain
  code (`InterruptSpec` prints both).
- No cycle change without interrupts: the 48 co-sim tests give the same cycle counts as before.
- After `mret` sets `mstatus.MIE`, the group fetched in the `mret`'s redirect cycle still runs before a pending
  interrupt is taken (MIE changes at the end of that cycle).

## Alternatives considered

1. Keep the ROB-empty rule and record the PC of the youngest retired instruction's successor (its target for a jump).
   Needs the next PC of every commit slot and still a dispatch stop for bug 3; RSD does not do it.
2. Take the interrupt at once and flush everything younger than the last retired instruction. Lower latency, but not
   RSD's behavior; may be an experiment after M6.
