// CacheFlex: shared parameters and interfaces used by the CSR file (rocket-chip), the Ocelot/BOOM core
// and the InclusiveCache L2. Numeric constants come exclusively from the generated CacheFlexParams
// (scripts/gen_contracts.py <- contracts/interface_registry.json).
package freechips.rocketchip.cacheflex

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.{Field, Parameters}

/** Enables CacheFlex in a core (CSRs, decode, SPM execution, bridge). */
case class CacheFlexCoreParams(
  ownerIdBits: Int = CacheFlexParams.L2_OWNER_ID_BITS
)
case object CacheFlexKey extends Field[Option[CacheFlexCoreParams]](None)

/** Enables the CacheFlex engine inside the InclusiveCache L2. */
case class CacheFlexL2Params(
  apertureBase: BigInt = CacheFlexParams.SPM_APERTURE_BASE,
  apertureSize: BigInt = CacheFlexParams.SPM_APERTURE_SIZE
)
case object CacheFlexL2Key extends Field[Option[CacheFlexL2Params]](None)

object CacheFlexFields {
  import CacheFlexParams._
  def field(x: UInt, f: (Int, Int)): UInt = x(f._1 + f._2 - 1, f._1)
  def waymap(ctl: UInt): UInt = field(ctl, CTL_WAY_MAP)
  def owner(ctl: UInt): UInt = field(ctl, CTL_OWNER_ID)
  def enabled(ctl: UInt): Bool = ctl(CTL_EN._1)
  def maskOf(f: (Int, Int)): BigInt = ((BigInt(1) << f._2) - 1) << f._1
  /** A WAY_MAP is legal iff it leaves at least one normal cache way. */
  def legalMap(m: UInt): Bool = PopCount(m) <= L2_MAX_SPM_WAYS.U && (m >> L2_WAYS) === 0.U
}

/** Architectural event increments (one bit each, at most one of each per cycle). */
class CacheFlexEvents extends Bundle {
  val ld = Bool()            // retired spm_ld
  val st = Bool()            // retired spm_st
  val cp = Bool()            // retired spm_cp
  val wb = Bool()            // retired spm_wb
  val conv_clean = Bool()    // performed conversions
  val conv_dirty = Bool()
  val spill = Bool()         // dealloc spills
}

/** CSR file <-> core interface for the CacheFlex CSRs (0x5C0..0x5CB). */
class CacheFlexCsrIO extends Bundle {
  // architectural state (CSR file -> core)
  val ctl     = Output(UInt(64.W))
  val base    = Output(UInt(64.W))
  val bound   = Output(UInt(64.W))
  val backing = Output(UInt(64.W))
  // updates (core -> CSR file)
  val set_waymap = Input(Valid(UInt(CacheFlexParams.L2_WAYS.W)))  // spm_allocate / spm_deallocate commit
  val set_fault  = Input(Valid(UInt(8.W)))                          // spm_fault code (sticky)
  val cfg_write  = Input(Valid(new Bundle {                         // spm_config (same WARL rules as csrw)
    val sel  = UInt(8.W)
    val data = UInt(64.W)
  }))
  val events  = Input(new CacheFlexEvents)
  val xcpt_tval = Input(UInt(64.W))                                // full tval of the trapping spm_fault
  val vlenb   = Input(UInt(16.W))
  val pending = Input(UInt(8.W))
}

/** Core-side SPM / bridge memory request (one outstanding transaction at a time). */
class CacheFlexMemReq extends Bundle {
  val write = Bool()
  val addr  = UInt(64.W)     // physical: DRAM or SPM aperture
  val size  = UInt(3.W)      // log2(bytes): 0..6
  val data  = UInt(512.W)    // write data, byte i of the access at bits [8*(addr%64 + i) +: 8] (line aligned)
  val mask  = UInt(64.W)     // byte mask, line aligned (bit i = byte addr%64 rounded down to line + i)
}

class CacheFlexMemResp extends Bundle {
  val data = UInt(512.W)     // read data, line aligned like CacheFlexMemReq.data
}

class CacheFlexMemIO extends Bundle {
  val req  = Decoupled(new CacheFlexMemReq)
  val resp = Flipped(Decoupled(new CacheFlexMemResp))
}
