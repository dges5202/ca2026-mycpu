// SPDX-License-Identifier: MIT
package ooo

import chisel3._
import chisel3.simulator.scalatest.ChiselSim
import ooo.common.{RasSnapshot, UndoRecord}
import ooo.config.CoreConfig
import org.scalatest.flatspec.AnyFlatSpec

import scala.collection.mutable.ArrayBuffer

/** All tests run on one compiled core per data-memory latency (D-095): each resets it and loads its program. */
class CoreExecSpec extends AnyFlatSpec with ChiselSim with SharedSim[Core] {
  // Core timing without cache misses (idealCaches): these tests count cycles inside the core.
  implicit val c: CoreConfig = CoreConfig.RsdMatched.copy(idealCaches = true)

  private def idleCore(dut: Core): Unit = {
    dut.io.hartId.poke(0.U)
    dut.io.active.poke(true.B)
    dut.io.redirect.valid.poke(false.B)
    dut.io.redirect.target.poke(0.U)
    dut.io.stall.poke(false.B)
    dut.io.msip.poke(false.B)
    dut.io.mtip.poke(false.B)
    dut.io.meip.poke(false.B)
    dut.io.recoveryStart.valid.poke(false.B)
    dut.io.recoveryStart.bits.target.poke(0.U)
    dut.io.recoveryStart.bits.gh.poke(0.U)
    dut.io.recoveryStart.bits.youngerCount.poke(0.U)
    for (i <- 0 until c.rasEntries) {
      dut.io.recoveryStart.bits.ras.stack(i).poke(0.U)
    }
    dut.io.recoveryStart.bits.ras.sp.poke(0.U)
    for (i <- 0 until c.renameWidth) {
      dut.io.recoveryUndoIn(i).valid.poke(false.B)
      dut.io.recoveryUndoIn(i).lrd.poke(0.U)
      dut.io.recoveryUndoIn(i).stalePrd.poke(0.U)
      dut.io.recoveryUndoIn(i).prd.poke(0.U)
    }
  }

  protected def sharedModel(latency: Int) =
    new Core(c, memImage = Some((BigInt(0x1000), 8192)), dmemReadLatency = latency)

  /** Resets the core and loads `prog` at 0x1000 and `data` at 0x1000 in the data memory. */
  private def load(dut: Core, prog: Seq[BigInt], data: Seq[Int] = Seq.empty): Unit = {
    idleCore(dut)
    SharedSim.loadCore(dut, 0x1000, prog, 0x1000, data)
  }

  "Core" should "execute RV32I ALU instructions with RAW dependencies and emit exact commitTrace" in report("t1")
  shared("t1", 0) { (dut, note) =>
    val prog = Seq(
      BigInt("00a00093", 16), // 0x1000: addi x1, x0, 10
      BigInt("02000113", 16), // 0x1004: addi x2, x0, 32
      BigInt("002081b3", 16), // 0x1008: add  x3, x1, x2  -> 42
      BigInt("40118233", 16), // 0x100c: sub  x4, x3, x1  -> 32
      BigInt("ffe20293", 16), // 0x1010: addi x5, x4, -2  -> 30
      BigInt("00000013", 16), // 0x1014: nop
      BigInt("00000013", 16), // 0x1018: nop
      BigInt("00000013", 16)  // 0x101c: nop
    )

    locally {
      load(dut, prog)
      idleCore(dut)

      val commits = ArrayBuffer.empty[(Long, Long, Int, Long)]
      for (_ <- 0 until 30 if commits.size < 6) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            val pc    = dut.io.commitTrace(i).bits.pc.peek().litValue.toLong
            val inst  = dut.io.commitTrace(i).bits.inst.peek().litValue.toLong
            val rd    = dut.io.commitTrace(i).bits.rd.peek().litValue.toInt
            val rdVal = dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
            assert(!dut.io.commitTrace(i).bits.mem.valid.peek().litToBoolean, s"ALU commit must not set mem @ $pc")
            commits += ((pc, inst, rd, rdVal))
          }
        }
      }

      val expected = Seq(
        (0x1000L, 0x00a00093L, 1, 10L),
        (0x1004L, 0x02000113L, 2, 32L),
        (0x1008L, 0x002081b3L, 3, 42L),
        (0x100cL, 0x40118233L, 4, 32L),
        (0x1010L, 0xffe20293L, 5, 30L),
        (0x1014L, 0x00000013L, 0, 0L)
      )
      assert(commits.take(6).toSeq == expected, s"Got commits: ${commits.take(6)}")
    }
  }

  it should "execute a BNE countdown loop with branch mispredict recovery" in report("t2")
  shared("t2", 0) { (dut, note) =>
    // 0x1000: addi x1, x0, 3      (0x00300093)  // n = 3
    // 0x1004: addi x2, x0, 0      (0x00000113)  // sum = 0
    // 0x1008: add  x2, x2, x1     (0x00110133)  // sum += n
    // 0x100c: addi x1, x1, -1     (0xfff08093)  // n -= 1
    // 0x1010: bne  x1, x0, -8     (0xfe009ce3)  // if (n != 0) goto 0x1008
    // 0x1014: addi x3, x2, 100    (0x06410193)  // x3 = sum + 100 = 106
    // 0x1018: nop                 (0x00000013)
    // 0x101c: nop                 (0x00000013)
    val prog = Seq(
      BigInt("00300093", 16),
      BigInt("00000113", 16),
      BigInt("00110133", 16),
      BigInt("fff08093", 16),
      BigInt("fe009ce3", 16),
      BigInt("06410193", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )

    locally {
      load(dut, prog)
      idleCore(dut)

      val commits = ArrayBuffer.empty[(Long, Int, Long)]
      for (_ <- 0 until 80 if commits.size < 12) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            val pc    = dut.io.commitTrace(i).bits.pc.peek().litValue.toLong
            val rd    = dut.io.commitTrace(i).bits.rd.peek().litValue.toInt
            val rdVal = dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
            commits += ((pc, rd, rdVal))
          }
        }
      }

      val expected = Seq(
        (0x1000L, 1, 3L),
        (0x1004L, 2, 0L),
        (0x1008L, 2, 3L),
        (0x100cL, 1, 2L),
        (0x1010L, 0, 0L),
        (0x1008L, 2, 5L),
        (0x100cL, 1, 1L),
        (0x1010L, 0, 0L),
        (0x1008L, 2, 6L),
        (0x100cL, 1, 0L),
        (0x1010L, 0, 0L),
        (0x1014L, 3, 106L)
      )
      assert(commits.take(12).toSeq == expected, s"Got commits: ${commits.take(12)}")
    }
  }

  it should "recover nested mispredicts with ROB-walk undo (M2 e2e)" in report("t3")
  shared("t3", 0) { (dut, note) =>
    // Two cold always-taken beqs back-to-back so the second flush can land mid-walk.
    // 0x1000: beq +32 -> 0x1020 (mispredict 1; fall-through is wrong-path with many hasRd)
    // 0x1020: beq +32 -> 0x1040 (mispredict 2)
    // 0x1040: addi x3,99; addi x4,x3,1 -> 100  (rename map must still be correct)
    val wrong1 = Seq(
      BigInt("00100513", 16), // addi x10, x0, 1
      BigInt("00200593", 16),
      BigInt("00300613", 16),
      BigInt("00400693", 16),
      BigInt("00500713", 16),
      BigInt("00600793", 16),
      BigInt("00700813", 16)
    )
    val wrong2 = Seq(
      BigInt("00800893", 16), // addi x17, x0, 8
      BigInt("00900913", 16),
      BigInt("00a00993", 16),
      BigInt("00b00a13", 16),
      BigInt("00c00a93", 16),
      BigInt("00d00b13", 16),
      BigInt("00e00b93", 16)
    )
    val prog =
      Seq(BigInt("02000063", 16)) ++ // 0x1000 beq -> 0x1020
        wrong1 ++ // 0x1004..0x101c
        Seq(BigInt("02000063", 16)) ++ // 0x1020 beq -> 0x1040
        wrong2 ++ // 0x1024..0x103c
        Seq(
          BigInt("06300193", 16), // 0x1040 addi x3, 99
          BigInt("00118213", 16), // 0x1044 addi x4, x3, 1 -> 100
          BigInt("00000013", 16),
          BigInt("00000013", 16)
        )

    locally {
      load(dut, prog)
      idleCore(dut)
      val commits = ArrayBuffer.empty[(Long, Int, Long)]
      for (_ <- 0 until 160 if !commits.exists(t => t._1 == 0x1044L && t._2 == 4)) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            commits += (
              (
                dut.io.commitTrace(i).bits.pc.peek().litValue.toLong,
                dut.io.commitTrace(i).bits.rd.peek().litValue.toInt,
                dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
              )
            )
          }
        }
      }
      assert(
        commits.exists { case (pc, rd, v) => pc == 0x1040L && rd == 3 && v == 99L },
        s"nested mispredict: marker at 0x1040 missing; got $commits"
      )
      assert(
        commits.exists { case (pc, rd, v) => pc == 0x1044L && rd == 4 && v == 100L },
        s"nested mispredict: rename RAW after double flush broken; got $commits"
      )
      assert(!commits.exists(_._1 == 0x1004L), s"wrong-path after mispredict 1 must not commit; got $commits")
      assert(!commits.exists(_._1 == 0x1024L), s"wrong-path after mispredict 2 must not commit; got $commits")
    }
  }

  it should "handle wrong-path call/return under nested mispredict (M2 e2e)" in report("t4")
  shared("t4", 0) { (dut, note) =>
    // 0x1000: jal ra, body (+0x20)     push 0x1004
    // 0x1004: addi x3,99               after correct return
    // body @ 0x1020:
    // 0x1020: beq +16 -> ret           cold BTB => NT; wrong-path call/return pollute RAS
    // 0x1024: jal ra, +4               wrong-path call
    // 0x1028: nop
    // 0x102c: jalr x0,0(ra)            wrong-path ret (must not commit / must be undone)
    // 0x1030: jalr x0,0(ra)            correct ret -> 0x1004
    val prog = Seq(
      BigInt("020000ef", 16), // 0x1000 jal +0x20
      BigInt("06300193", 16), // 0x1004 addi x3,99
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000863", 16), // 0x1020 beq +16 -> 0x1030
      BigInt("004000ef", 16), // 0x1024 wrong-path jal +4
      BigInt("00000013", 16), // 0x1028
      BigInt("00008067", 16), // 0x102c wrong-path ret
      BigInt("00008067", 16), // 0x1030 correct ret
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )

    locally {
      load(dut, prog)
      idleCore(dut)
      val commits = ArrayBuffer.empty[(Long, Int, Long)]
      for (_ <- 0 until 120 if !commits.exists(t => t._1 == 0x1004L && t._2 == 3)) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            commits += (
              (
                dut.io.commitTrace(i).bits.pc.peek().litValue.toLong,
                dut.io.commitTrace(i).bits.rd.peek().litValue.toInt,
                dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
              )
            )
          }
        }
      }
      assert(
        commits.exists { case (pc, rd, v) => pc == 0x1004L && rd == 3 && v == 99L },
        s"wrong-path call/return nested: return to 0x1004 failed; got $commits"
      )
      assert(!commits.exists(_._1 == 0x1024L), s"wrong-path call must not commit; got $commits")
      assert(!commits.exists(_._1 == 0x102cL), s"wrong-path ret must not commit; got $commits")
    }
  }

  it should "restore RAS on EX mispredict after a wrong-path call (D-073)" in report("t5")
  shared("t5", 0) { (dut, note) =>
    // 0x1000: jal  ra, callee (+8)     — push return 0x1004
    // 0x1004: addi x3, x0, 99          — success marker after correct return
    // 0x1008: beq  x0, x0, ok (+12)    — always taken; cold BTB => predicted NT
    // 0x100c: jal  ra, +4              — wrong-path call poisons RAS unless restored
    // 0x1010: nop
    // 0x1014: jalr x0, 0(ra)           — ret; must land on 0x1004, not the poison
    // 0x1018: nop
    // 0x101c: nop
    val prog = Seq(
      BigInt("008000ef", 16),
      BigInt("06300193", 16),
      BigInt("00000663", 16),
      BigInt("004000ef", 16),
      BigInt("00000013", 16),
      BigInt("00008067", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )

    locally {
      load(dut, prog)
      idleCore(dut)

      val commits = ArrayBuffer.empty[(Long, Int, Long)]
      for (_ <- 0 until 80 if !commits.exists(c => c._1 == 0x1004L && c._2 == 3)) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            val pc    = dut.io.commitTrace(i).bits.pc.peek().litValue.toLong
            val rd    = dut.io.commitTrace(i).bits.rd.peek().litValue.toInt
            val rdVal = dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
            commits += ((pc, rd, rdVal))
          }
        }
      }

      assert(
        commits.exists { case (pc, rd, rdVal) => pc == 0x1004L && rd == 3 && rdVal == 99L },
        s"Expected commit of addi x3,99 at 0x1004 after RAS-restored return; got: $commits"
      )
      assert(
        !commits.exists { case (pc, _, _) => pc == 0x100cL },
        s"Wrong-path call at 0x100c must not commit; got: $commits"
      )
    }
  }

  it should "read misa via CSRRS at ROB head (D-075)" in report("t6")
  shared("t6", 0) { (dut, note) =>
    // 0x1000: csrrs x1, misa, x0
    val prog = Seq(BigInt("301020f3", 16), BigInt("00000013", 16), BigInt("00000013", 16), BigInt("00000013", 16))
    locally {
      load(dut, prog)
      idleCore(dut)
      var got = Option.empty[Long]
      for (_ <- 0 until 40 if got.isEmpty) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean &&
              dut.io.commitTrace(i).bits.pc.peek().litValue == 0x1000 &&
              dut.io.commitTrace(i).bits.rd.peek().litValue == 1) {
            got = Some(dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong)
          }
        }
      }
      assert(got.isDefined, "CSRRS misa did not commit")
      assert((got.get & (1L << 8)) != 0, f"misa missing I bit: 0x${got.get}%x")
      assert((got.get & (1L << 12)) != 0, f"misa missing M bit: 0x${got.get}%x")
    }
  }

  it should "take ecall to mtvec and not commit the ecall (D-075)" in report("t7")
  shared("t7", 0) { (dut, note) =>
    // 0x1000: lui x1, 2; csrrw x0, mtvec, x1; ecall; addi (wrong-path)
    // 0x2000: addi x3, x0, 99  (handler)
    val head = Seq(
      BigInt("000020b7", 16), // lui x1, 2
      BigInt("30509073", 16), // csrrw x0, mtvec, x1 (funct3=001)
      BigInt("00000073", 16), // ecall
      BigInt("00100193", 16)  // addi x3, x0, 1 (must not commit)
    )
    val pad = Seq.fill((0x2000 - 0x1010) / 4)(BigInt("00000013", 16))
    val handler = Seq(BigInt("06300193", 16), BigInt("00000013", 16), BigInt("00000013", 16), BigInt("00000013", 16))
    val prog = head ++ pad ++ handler

    locally {
      load(dut, prog)
      idleCore(dut)
      val commits = ArrayBuffer.empty[(Long, Int, Long)]
      var trapSeen = false
      for (_ <- 0 until 120 if !commits.exists(t => t._1 == 0x2000L && t._2 == 3)) {
        dut.clock.step()
        if (dut.io.trapTrace.valid.peek().litToBoolean) {
          trapSeen = true
          assert(dut.io.trapTrace.bits.pc.peek().litValue == 0x1008)
          assert(dut.io.trapTrace.bits.inst.peek().litValue == 0x00000073)
          assert(dut.io.trapTrace.bits.nextPc.peek().litValue == 0x2000)
          assert(dut.io.trapTrace.bits.cause.peek().litValue == 11) // Environment call from M-mode
          assert(!dut.io.trapTrace.bits.interrupt.peek().litToBoolean)
        }
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            commits += (
              (
                dut.io.commitTrace(i).bits.pc.peek().litValue.toLong,
                dut.io.commitTrace(i).bits.rd.peek().litValue.toInt,
                dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
              )
            )
          }
        }
      }
      assert(trapSeen, "trapTrace must fire for ecall")
      assert(
        commits.exists { case (pc, rd, v) => pc == 0x2000L && rd == 3 && v == 99L },
        s"handler at 0x2000 did not commit; got $commits"
      )
      assert(!commits.exists(_._1 == 0x1008L), s"ecall must not commit; got $commits")
      assert(!commits.exists(t => t._1 == 0x100cL), s"wrong-path after ecall must not commit; got $commits")
    }
  }

  it should "emit store mem fields on commitTrace (M3 co-sim record)" in report("t8")
  shared("t8", 0) { (dut, note) =>
    // 0x1000: lui x2,1; addi x2,x2,0x100 -> 0x1100; addi x1,0,0x55; sw x1,0(x2)
    val prog = Seq(
      BigInt("00001137", 16),
      BigInt("10010113", 16),
      BigInt("05500093", 16),
      BigInt("00112023", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )
    locally {
      load(dut, prog)
      idleCore(dut)
      var storeOk = false
      for (_ <- 0 until 60 if !storeOk) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          val tr = dut.io.commitTrace(i)
          if (tr.valid.peek().litToBoolean && tr.bits.pc.peek().litValue == 0x100c) {
            assert(tr.bits.inst.peek().litValue == 0x00112023)
            assert(tr.bits.mem.valid.peek().litToBoolean, "sw commit must set mem.valid")
            assert(tr.bits.mem.bits.write.peek().litToBoolean)
            assert(tr.bits.mem.bits.addr.peek().litValue == 0x1100)
            assert(tr.bits.mem.bits.bytes.peek().litValue == 4)
            assert(tr.bits.mem.bits.data.peek().litValue == 0x55)
            storeOk = true
          }
        }
      }
      assert(storeOk, "sw at 0x100c did not emit mem commitTrace")
    }
  }

  it should "return from mret to mepc (D-075)" in report("t9")
  shared("t9", 0) { (dut, note) =>
    // 0x1000 lui x1,1; 0x1004 addi -> 0x1014; 0x1008 csrrw mepc; 0x100c mret; 0x1014 addi x3,99
    val prog2 = Seq(
      BigInt("000010b7", 16), // 0x1000 lui x1, 1
      BigInt("01408093", 16), // 0x1004 addi x1, x1, 0x14 -> 0x1014
      BigInt("34109073", 16), // 0x1008 csrrw x0, mepc, x1 (funct3=001)
      BigInt("30200073", 16), // 0x100c mret
      BigInt("00000013", 16), // 0x1010 nop
      BigInt("06300193", 16), // 0x1014 addi x3, x0, 99
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )
    locally {
      load(dut, prog2)
      idleCore(dut)
      var ok = false
      for (_ <- 0 until 80 if !ok) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean &&
              dut.io.commitTrace(i).bits.pc.peek().litValue == 0x1014 &&
              dut.io.commitTrace(i).bits.rd.peek().litValue == 3 &&
              dut.io.commitTrace(i).bits.rdVal.peek().litValue == 99) {
            ok = true
          }
        }
      }
      assert(ok, "mret did not resume at mepc 0x1014 with addi x3,99")
    }
  }

  it should "replay dependents on load miss (D-064) and still commit correct values" in report("t10")
  shared("t10", 5) { (dut, note) =>
    // Mem at 0x1100 = 0x00000007. Program:
    //   lui x2,1; addi x2,x2,0x100 -> 0x1100
    //   lw  x1,0(x2); addi x3,x1,1; addi x4,x0,9
    val mem = Array.fill(0x200)(0)
    mem(0x100) = 0x07
    mem(0x101) = 0x00
    mem(0x102) = 0x00
    mem(0x103) = 0x00
    val prog = Seq(
      BigInt("00001137", 16),
      BigInt("10010113", 16),
      BigInt("00012083", 16), // lw x1, 0(x2)
      BigInt("00108193", 16), // addi x3, x1, 1 -> 8
      BigInt("00900213", 16), // addi x4, x0, 9
      BigInt("00000013", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )
    locally {
      load(dut, prog, mem.toSeq)
      idleCore(dut)
      var gotX3 = false
      var gotX4 = false
      for (_ <- 0 until 200 if !(gotX3 && gotX4)) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          val tr = dut.io.commitTrace(i)
          if (tr.valid.peek().litToBoolean) {
            val pc = tr.bits.pc.peek().litValue
            val rd = tr.bits.rd.peek().litValue.toInt
            val v  = tr.bits.rdVal.peek().litValue
            if (pc == 0x100c && rd == 3) {
              assert(v == 8, s"dependent addi x3 got $v after miss replay")
              gotX3 = true
            }
            if (pc == 0x1010 && rd == 4) {
              assert(v == 9, s"younger addi x4 got $v")
              gotX4 = true
            }
          }
        }
      }
      assert(gotX3 && gotX4, s"miss-replay commits missing x3=$gotX3 x4=$gotX4")
      assert(
        dut.io.replayCountLoadMiss.peek().litValue > 0,
        "expected LoadMiss replay counter > 0"
      )
    }
  }

  it should "not spuriously replay when dmemReadLatency=0" in report("t11")
  shared("t11", 0) { (dut, note) =>
    val mem = Array.fill(0x200)(0)
    mem(0x100) = 0x05
    val prog = Seq(
      BigInt("00001137", 16),
      BigInt("10010113", 16),
      BigInt("00012083", 16),
      BigInt("00108193", 16),
      BigInt("00000013", 16),
      BigInt("00000013", 16)
    )
    locally {
      load(dut, prog, mem.toSeq)
      idleCore(dut)
      var done = false
      for (_ <- 0 until 80 if !done) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          val tr = dut.io.commitTrace(i)
          if (tr.valid.peek().litToBoolean &&
              tr.bits.pc.peek().litValue == 0x100c &&
              tr.bits.rd.peek().litValue == 3) {
            assert(tr.bits.rdVal.peek().litValue == 6)
            done = true
          }
        }
      }
      assert(done, "lw+addi did not commit")
      assert(dut.io.replayCountLoadMiss.peek().litValue == 0, "latency-0 must not count LoadMiss")
    }
  }

  it should "issue dependent loads at the hit latency via speculative wakeup (D-078)" in report("t12")
  shared("t12", 0) { (dut, note) =>
    // Pointer chase: mem[0x1100] = 0x1100; eight `lw x1,0(x1)` each depend on the previous one.
    val mem = Array.fill(0x200)(0)
    mem(0x101) = 0x11
    val prog = Seq(BigInt("000010b7", 16), BigInt("10008093", 16)) ++ // lui x1,1; addi x1,x1,0x100
      Seq.fill(8)(BigInt("0000a083", 16)) ++ Seq.fill(6)(BigInt("00000013", 16))
    locally {
      load(dut, prog, mem.toSeq)
      idleCore(dut)
      val loadCommitCycle = scala.collection.mutable.Map.empty[BigInt, Int]
      for (cyc <- 0 until 120 if loadCommitCycle.size < 8) {
        dut.clock.step()
        for (i <- 0 until c.commitWidth) {
          val tr = dut.io.commitTrace(i)
          if (tr.valid.peek().litToBoolean) {
            val pc = tr.bits.pc.peek().litValue
            if (pc >= 0x1008 && pc <= 0x1024) {
              assert(tr.bits.rdVal.peek().litValue == 0x1100, s"lw @ $pc got wrong value")
              loadCommitCycle(pc) = cyc
            }
          }
        }
      }
      assert(loadCommitCycle.size == 8, s"only ${loadCommitCycle.size} loads committed")
      val span = loadCommitCycle(0x1024) - loadCommitCycle(0x1008)
      // 3 cycles from one load's select to the next: RSD ISSUE_QUEUE_MEM_LATENCY (ADR-0006).
      assert(span == 21, s"8 chained loads took $span cycles between first and last commit")
      assert(dut.io.replayCountLoadMiss.peek().litValue == 0)
    }
  }

  it should "recover an ordering violation from the load and learn it in the predictor (D-015)" in report("t13")
  shared("t13", 0) { (dut, note) =>
    // Store address comes from a 3-mul chain, so the younger lw to the same address runs ahead on
    // the first iteration (violation). The predictor then makes the same lw wait: one violation total.
    val prog = Seq(
      "00001137", // 0x1000 lui x2,1
      "10010113", // 0x1004 addi x2,x2,0x100   -> 0x1100
      "00100493", // 0x1008 addi x9,x0,1
      "07700293", // 0x100c addi x5,x0,0x77
      "00200313", // 0x1010 addi x6,x0,2
      "029101b3", // 0x1014 mul x3,x2,x9
      "029181b3", // 0x1018 mul x3,x3,x9
      "029181b3", // 0x101c mul x3,x3,x9
      "0051a023", // 0x1020 sw x5,0(x3)
      "00012203", // 0x1024 lw x4,0(x2)
      "00128293", // 0x1028 addi x5,x5,1
      "fff30313", // 0x102c addi x6,x6,-1
      "fe0312e3", // 0x1030 bne x6,x0,0x1014
      "00000013",
      "00000013",
      "00000013",
      "00000013"
    ).map(BigInt(_, 16))
    locally {
      load(dut, prog, Seq.fill(0x200)(0))
        idleCore(dut)
        val lwVals = ArrayBuffer.empty[BigInt]
        for (_ <- 0 until 300 if lwVals.size < 2) {
          dut.clock.step()
          for (i <- 0 until c.commitWidth) {
            val tr = dut.io.commitTrace(i)
            if (tr.valid.peek().litToBoolean && tr.bits.pc.peek().litValue == 0x1024) {
              lwVals += tr.bits.rdVal.peek().litValue
            }
          }
        }
        assert(lwVals.toSeq == Seq(BigInt(0x77), BigInt(0x78)), s"lw x4 commits: $lwVals")
        assert(dut.io.violationCount.peek().litValue == 1, s"violations: ${dut.io.violationCount.peek().litValue}")
    }
  }

  it should "access devices only on the right path, once each, in program order (spec Devices)" in report("t14")
  shared("t14", 0) { (dut, note) =>
    val prog = Seq(
      BigInt("100000b7", 16), // 0x1000: lui  x1, 0x10000      UART base
      BigInt("04100113", 16), // 0x1004: addi x2, x0, 0x41
      BigInt("06400313", 16), // 0x1008: addi x6, x0, 100
      BigInt("00300393", 16), // 0x100c: addi x7, x0, 3
      BigInt("027342b3", 16), // 0x1010: div  x5, x6, x7       slow, so the branch resolves late
      BigInt("00528463", 16), // 0x1014: beq  x5, x5, +8       taken, predicted not taken the first time
      BigInt("0040a203", 16), // 0x1018: lw   x4, 4(x1)        wrong path: must never reach the device
      BigInt("0020a023", 16), // 0x101c: sw   x2, 0(x1)        device store
      BigInt("0080a183", 16), // 0x1020: lw   x3, 8(x1)        device load, after the store
      BigInt("00100413", 16)  // 0x1024: addi x8, x0, 1
    ) ++ Seq.fill(8)(BigInt("00000013", 16))

    locally {
      load(dut, prog)
      idleCore(dut)
      val events  = ArrayBuffer.empty[(Boolean, Long, Long)] // (write, addr, data)
      val commits = ArrayBuffer.empty[(Long, Int, Long)]
      var respIn  = -1
      for (cyc <- 0 until 300 if !commits.exists(_._1 == 0x1024L)) {
        dut.io.dev.req.ready.poke(true.B)
        dut.io.dev.resp.valid.poke((respIn == 0).B)
        dut.io.dev.resp.bits.poke(5.U)
        if (respIn >= 0) respIn -= 1
        if (dut.io.dev.req.valid.peek().litToBoolean) {
          val w = dut.io.dev.req.bits.write.peek().litToBoolean
          val a = dut.io.dev.req.bits.addr.peek().litValue.toLong
          val d = if (w) dut.io.dev.req.bits.data.peek().litValue.toLong else 0L
          events += ((w, a, d))
          if (!w) respIn = 2 // answer two cycles later
        }
        for (i <- 0 until c.commitWidth) {
          if (dut.io.commitTrace(i).valid.peek().litToBoolean) {
            commits += ((
              dut.io.commitTrace(i).bits.pc.peek().litValue.toLong,
              dut.io.commitTrace(i).bits.rd.peek().litValue.toInt,
              dut.io.commitTrace(i).bits.rdVal.peek().litValue.toLong
            ))
          }
        }
        dut.clock.step()
      }
      assert(events.toSeq == Seq((true, 0x10000000L, 0x41L), (false, 0x10000008L, 0L)), s"device accesses: $events")
      assert(!commits.exists(_._1 == 0x1018L), s"wrong-path load committed: $commits")
      assert(commits.contains((0x1020L, 3, 5L)), s"device load value: $commits")
      assert(commits.exists(_._1 == 0x1024L), s"program did not finish: $commits")
    }
  }
}
