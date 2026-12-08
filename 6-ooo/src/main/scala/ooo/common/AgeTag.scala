// SPDX-License-Identifier: MIT
package ooo.common

import chisel3._
import chisel3.util._

/** Circular-queue age tag: `{wrap, index}` with fixed `idxBits` (D-021). */
object AgeTag {
  def apply(wrap: Bool, index: UInt, idxBits: Int): UInt =
    Cat(wrap, index.asTypeOf(UInt(idxBits.W)))

  def wrapBit(tag: UInt, tagBits: Int): Bool = tag(tagBits - 1)
  def index(tag: UInt, tagBits: Int): UInt   = tag(tagBits - 2, 0)

  /** True iff `a` is strictly older than `b`. */
  def isOlder(a: UInt, b: UInt, tagBits: Int): Bool = {
    val aw = wrapBit(a, tagBits)
    val bw = wrapBit(b, tagBits)
    val ai = index(a, tagBits)
    val bi = index(b, tagBits)
    Mux(aw === bw, ai < bi, ai > bi)
  }

  def isYoungerOrEq(cand: UInt, flush: UInt, tagBits: Int): Bool =
    !isOlder(cand, flush, tagBits)
}
