// SPDX-License-Identifier: MIT
package ooo.soc

import chisel3._
import chisel3.util._
import ooo.common.{MemMap, MemPort}
import ooo.mem.DevPort

/** The device side of [[DevPort]] (D-091): sends each request to the CLINT, the UART or SimCtrl by its
  * address ([[MemMap]]), as a word request of the T5 devices' `MemPort`. A store of `size` bytes at `addr`
  * becomes byte strobes and data shifted into the word; the devices act only on full-word writes (D12),
  * as in Lab MyCPU T5. A read answers one cycle after its request is taken, with the word shifted so
  * that the bytes from `addr` come first (the [[DevPort]] contract). The three devices answer in the cycle
  * they take a request (their `req.ready` equals `resp.valid`).
  */
class DevBus extends Module {
  val io = IO(new Bundle {
    val core    = Flipped(new DevPort)
    val clint   = new MemPort
    val uart    = new MemPort
    val simCtrl = new MemPort
  })
  private def in(a: UInt, base: Long, size: Long): Bool = a >= base.U && a < (base + size).U

  val r     = io.core.req.bits
  val sel   = Seq(
    in(r.addr, MemMap.clintBase, MemMap.clintSize),
    in(r.addr, MemMap.uartBase, MemMap.uartSize),
    in(r.addr, MemMap.simCtrlBase, MemMap.simCtrlSize)
  )
  val ports = Seq(io.clint, io.uart, io.simCtrl)
  val off   = r.addr(1, 0)
  val mask  = MuxLookup(r.size, "b1111".U(4.W))(Seq(0.U -> "b0001".U(4.W), 1.U -> "b0011".U(4.W)))

  for ((p, s) <- ports.zip(sel)) {
    p.req.valid      := io.core.req.valid && s
    p.req.bits.addr  := Cat(r.addr(31, 2), 0.U(2.W))
    p.req.bits.wstrb := Mux(r.write, (mask << off)(3, 0), 0.U)
    p.req.bits.wdata := (r.data << Cat(off, 0.U(3.W)))(31, 0)
  }
  io.core.req.ready := Mux1H(sel, ports.map(_.req.ready))
  val fire  = io.core.req.fire
  val rdata = Mux1H(sel, ports.map(_.resp.bits.rdata))
  assert(!fire || Mux1H(sel, ports.map(_.resp.valid)), "a device took a request without answering it")
  assert(!io.core.req.valid || sel.reduce(_ || _), "a device request outside the device windows")

  io.core.resp.valid := RegNext(fire && !r.write, false.B)
  io.core.resp.bits  := RegNext(rdata >> Cat(off, 0.U(3.W)))
}
