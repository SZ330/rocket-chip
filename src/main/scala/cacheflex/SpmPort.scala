// CacheFlex (TASK-8, Phase 2 Stage A): shared core <-> L2 SPM sideband types.
// Lives in rocket-chip because both generators/boom and generators/sifive-cache depend on it.
// Registry constants come only from cacheflex.contracts.CacheFlexConsts (contracts/generated).
// Protocol: results/phase2/rtl_cf/SIDEBAND.md (L2-001 v1.5.0 §5.1/§5.2).

package freechips.rocketchip.cacheflex

import chisel3._
import chisel3.util._
import org.chipsalliance.cde.config.{Field, Parameters}
import cacheflex.contracts.CacheFlexConsts

/** CF fragment parameters. Present only in U50CacheFlex* configs (WithCacheFlex). */
case class CacheFlexParams(
  nWays: Int = CacheFlexConsts.L2_WAYS,
  nSets: Int = CacheFlexConsts.L2_SETS,
  ownerBits: Int = CacheFlexConsts.SPM_CTL_OWNER_ID_WIDTH,
  paddrBits: Int = 32,
  nCpStage: Int = 1,
  // CacheFlex (TASK-8): test-only MMIO sideband injector in the L2 control space. Only the
  // test config U50CacheFlexVLEN128DebugConfig sets it; named BL/CF profiles never do (IC-004).
  debugInjector: Boolean = false,
  // CacheFlex (TASK-22): simulation-only first-touch conversion monitor (CF_CONV lines on stderr,
  // results/phase2/rtl_cf/CHANGES.md). Only the test config U50CacheFlexVLEN128DebugConfig sets it.
  convTrace: Boolean = false
) {
  val slotBytes: Int = CacheFlexConsts.SLOT_BYTES
  val setBits: Int = log2Ceil(nSets)
  val wayBits: Int = log2Ceil(nWays)
}

/** None in BL and in the supplied SmallBobcat* configs: nothing CacheFlex-specific is elaborated. */
case object CacheFlexKey extends Field[Option[CacheFlexParams]](None)

/** SPM event-counter CSR block (ISA_ABI_SPEC.md §4): common base of every named profile (BL and CF). */
case object SpmCountersKey extends Field[Boolean](false)

object SpmKind {
  val width = 4
  val CHK       = 0.U(width.W)
  val LD        = 1.U(width.W)
  val ST        = 2.U(width.W)
  val CP_FETCH  = 3.U(width.W)
  val CP_COMMIT = 4.U(width.W)
  val CP_ABORT  = 5.U(width.W)
  val WB        = 6.U(width.W)
  val TAG       = 7.U(width.W)
  val DEALLOC   = 8.U(width.W)
  // CacheFlex (TASK-8): read-only PRESERVE pre-check pass (spill target validity, ISA_ABI §2):
  // streams the logical offset of every live owned slot of wayMask; no L2 effect.
  val DL_CHK    = 9.U(width.W)
}

object SpmStatus {
  val width = 2
  val OK          = 0.U(width.W)
  val OWNER_FAULT = 1.U(width.W)
  val BUS_ERROR   = 2.U(width.W)
}

class SpmReq(val c: CacheFlexParams) extends Bundle {
  val kind     = UInt(SpmKind.width.W)
  val set      = UInt(c.setBits.W)        // physical set of this slot beat
  val way      = UInt(c.wayBits.W)        // physical way
  val subOff   = UInt(log2Ceil(c.slotBytes).W) // byte offset of the access inside the first slot
  val bytes    = UInt(9.W)                // access length of the whole op (<= 256)
  val last     = Bool()                   // last beat of this op
  val owner    = UInt(c.ownerBits.W)
  val tag      = Bool()                   // LD: apply commit-gated TAG with the read (Stage A)
  val pa       = UInt(c.paddrBits.W)      // CP_FETCH/WB regular span base; DEALLOC backing base
  val data     = UInt((c.slotBytes * 8).W)
  val mask     = UInt(c.slotBytes.W)      // byte enables inside the slot (ST, CP_COMMIT)
  val wayMask  = UInt(c.nWays.W)          // DEALLOC ways
  val wayMap   = UInt(c.nWays.W)          // DEALLOC: WAY_MAP before deallocation (spill rank)
  val preserve = Bool()                   // DEALLOC: spill live slots
}

class SpmResp(val c: CacheFlexParams) extends Bundle {
  val kind     = UInt(SpmKind.width.W)
  val status   = UInt(SpmStatus.width.W)
  val data     = UInt((c.slotBytes * 8).W)
  val untagged = Bool()
  val errAddr  = UInt(c.paddrBits.W)
  val last     = Bool()
  // CacheFlex (TASK-8): DL_CHK stream. live = this beat carries the logical SPM offset `off`
  // (pre-dealloc WAY_MAP) of one live (x == 1) slot owned by req.owner; the stream ends with one
  // beat live = 0, last = 1.
  val live     = Bool()
  val off      = UInt(log2Ceil(c.nWays * c.nSets * c.slotBytes).W)
}

/** Core is the master. */
class SpmL2Port(val c: CacheFlexParams) extends Bundle {
  val req       = Decoupled(new SpmReq(c))
  val resp      = Flipped(Decoupled(new SpmResp(c)))
  val wayMap    = Output(UInt(c.nWays.W))    // spm_ctl.WAY_MAP level (SPM-mode way mask)
  val convClean = Input(Bool())              // PREPARE without writeback performed (pulse)
  val convDirty = Input(Bool())              // PREPARE with coherent dirty writeback performed (pulse)
  // CacheFlex (TASK-22): one pulse per set completed by a DEALLOC / DL_CHK sweep (forward progress of a
  // long spm_deallocate; holds off the core's sim-only no-commit watchdog while it is pending)
  val progress  = Input(Bool())
}

/** SPM event-counter CSR block only (common base of BL and CF named profiles). */
class WithSpmCounters extends org.chipsalliance.cde.config.Config((site, here, up) => {
  case SpmCountersKey => true
})

/** The CacheFlex fragment: the only difference between U50CacheFlexVLEN* and its BL partner. */
class WithCacheFlex(nCpStage: Int = 1) extends org.chipsalliance.cde.config.Config((site, here, up) => {
  case CacheFlexKey => Some(CacheFlexParams(nCpStage = nCpStage))
})

/** CacheFlex (TASK-8): TEST-ONLY. Adds the L2 MMIO sideband injector (L2 ctl space 0x800..0x9ff).
  * Never part of a named profile: an MMIO path to SPM slots would violate IC-004. */
class WithCacheFlexDebugInjector extends org.chipsalliance.cde.config.Config((site, here, up) => {
  case CacheFlexKey => up(CacheFlexKey, site).map(_.copy(debugInjector = true))
})

/** CacheFlex (TASK-22): TEST-ONLY. Adds the simulation-only first-touch conversion monitor (one CF_CONV
  * line per PREPARE performed, kind observed on the outer C channel). Never part of a named profile. */
class WithCacheFlexConvTrace extends org.chipsalliance.cde.config.Config((site, here, up) => {
  case CacheFlexKey => up(CacheFlexKey, site).map(_.copy(convTrace = true))
})

/** CacheFlex (TASK-8, core worker): CSRFile tval / mtval / stval width. XLEN in CF profiles, so a
  * spm_fault tval (spm_off or x[rs1], registry isa.exceptions.spm_fault) survives exactly; unchanged
  * (vaddrBitsExtended) everywhere else, so BL / SmallBobcat* elaborate identically. */
object CacheFlexTval {
  def bits(xLen: Int, vaddrBitsExtended: Int)(implicit p: Parameters): Int =
    if (p(CacheFlexKey).isDefined) xLen else vaddrBitsExtended
  def wide(xLen: Int, vaddrBitsExtended: Int)(implicit p: Parameters): Boolean =
    bits(xLen, vaddrBitsExtended) != vaddrBitsExtended
  /** Value stored by a CSR-instruction write of `wdata` to mtval/stval/vstval. In CF profiles the register
    * is XLEN wide only so that cause-24 trap values survive (ISA_ABI_SPEC.md §4); software writes keep the
    * BL-legal value (low vaddrBitsExtended bits, sign-extended exactly like the BL read `sextTo(xLen)`), so
    * scalar CSR behaviour is identical to BL (MICROARCH_HW_SPEC.md HW-001..005). Identity in BL. */
  def csrWrite(wdata: UInt, xLen: Int, vaddrBitsExtended: Int)(implicit p: Parameters): UInt =
    if (wide(xLen, vaddrBitsExtended))
      Cat(Fill(xLen - vaddrBitsExtended, wdata(vaddrBitsExtended - 1)), wdata(vaddrBitsExtended - 1, 0))
    else wdata
}

/** CacheFlex (TASK-8): medeleg bits that CF profiles add to rocket's delegable_exceptions
  * (ISA_ABI_SPEC.md §4: medeleg bit CAUSE_SPM_FAULT_MEDELEG_BIT is writable in CF, reads 0 in BL).
  * Empty everywhere else, so BL / SmallBobcat* elaborate identically. */
object CacheFlexDeleg {
  def causes(implicit p: Parameters): Seq[Int] =
    if (p(CacheFlexKey).isDefined) {
      require(CacheFlexConsts.CAUSE_SPM_FAULT_MEDELEG_BIT == CacheFlexConsts.CAUSE_SPM_FAULT)
      Seq(CacheFlexConsts.CAUSE_SPM_FAULT_MEDELEG_BIT)
    } else Nil
}
