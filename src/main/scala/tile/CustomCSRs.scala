// See LICENSE.SiFive for license details.

package freechips.rocketchip.tile

import chisel3._

import org.chipsalliance.cde.config.Parameters

case class CustomCSR(id: Int, mask: BigInt, init: Option[BigInt])

object CustomCSR {
  def constant(id: Int, value: BigInt): CustomCSR = CustomCSR(id, BigInt(0), Some(value))
}

class CustomCSRIO(implicit p: Parameters) extends CoreBundle {
  val wen = Bool()
  val wdata = UInt(xLen.W)
  val value = UInt(xLen.W)
}

class CustomCSRs(implicit p: Parameters) extends CoreBundle {
  // Not all cores have these CSRs, but those that do should follow the same
  // numbering conventions.  So we list them here but default them to None.
  protected def bpmCSRId = 0x7c0
  protected def bpmCSR: Option[CustomCSR] = None

  protected def chickenCSRId = 0x7c1
  protected def chickenCSR: Option[CustomCSR] = None

  // If you override this, you'll want to concatenate super.decls
  def decls: Seq[CustomCSR] = bpmCSR.toSeq ++ chickenCSR

  val csrs = Vec(decls.size, new CustomCSRIO)

  def flushBTB = getOrElse(bpmCSR, _.wen, false.B)
  def bpmStatic = getOrElse(bpmCSR, _.value(0), false.B)
  def disableDCacheClockGate = getOrElse(chickenCSR, _.value(0), false.B)
  def disableICacheClockGate = getOrElse(chickenCSR, _.value(1), false.B)
  def disableCoreClockGate = getOrElse(chickenCSR, _.value(2), false.B)
  def disableSpeculativeICacheRefill = getOrElse(chickenCSR, _.value(3), false.B)
  def suppressCorruptOnGrantData = getOrElse(chickenCSR, _.value(9), false.B)

  protected def getByIdOrElse[T](id: Int, f: CustomCSRIO => T, alt: T): T = {
    val idx = decls.indexWhere(_.id == id)
    if (idx < 0) alt else f(csrs(idx))
  }

  protected def getOrElse[T](csr: Option[CustomCSR], f: CustomCSRIO => T, alt: T): T =
    csr.map(c => getByIdOrElse(c.id, f, alt)).getOrElse(alt)
}

// CacheFlex (TASK-8): hardware-backed ("external") custom CSRs, opt-in via the CSRFile `extCSRs`
// constructor parameter (rocket/CSR.scala). Unlike CustomCSR the CSRFile holds no state for them:
// reads return `rdata`, driven by the owning block, and a successful CSR-instruction write to a
// read-write entry pulses `wen` with the post-read-modify-write value in `wdata` (the owner applies
// its own field masks / WARL rules). Any CSR write to a readOnly entry raises illegal-instruction
// (CSRDecodeIO.write_illegal). Privilege comes from the address encoding (CSR.mode), as for every CSR.
// (Appended at the end of the file so no existing source locator moves.)
case class ExtCSR(id: Int, readOnly: Boolean)

/** CSRFile-side view; the owning block uses Flipped(new ExtCSRIO). */
class ExtCSRIO(implicit p: Parameters) extends CoreBundle {
  val rdata = Input(UInt(xLen.W))   // current value, from the owning block
  val wen = Output(Bool())          // a CSR instruction wrote this CSR (never for readOnly entries)
  val wdata = Output(UInt(xLen.W))  // post-RMW write value, valid with wen
}
