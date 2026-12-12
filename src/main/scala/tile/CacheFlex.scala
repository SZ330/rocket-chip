// CacheFlex (L2 way repurposing into a software-managed scratchpad): plumbing shared by the
// core (BOOM/Ocelot) and the L2 (SiFive InclusiveCache). See specs/MICROARCH_RTL_SPEC.md.
//
// All architectural numbers (geometry, opcodes, CSR numbers, field layouts, fault codes) come from
// the generated cacheflex.CacheFlexParams (hw/generated/CacheFlexParams.scala); nothing is
// duplicated here.

package freechips.rocketchip.tile

import chisel3._
import chisel3.util._

import org.chipsalliance.cde.config.Field
import freechips.rocketchip.diplomacy._

import cacheflex.{CacheFlexParams => CF}

/** Enables CacheFlex in the core and the L2. */
case class CacheFlexConfig(
  l2Ways: Int = CF.L2_WAYS,
  l2Sets: Int = CF.L2_SETS,
  blockBytes: Int = CF.L2_LINE_BYTES)
{
  require(l2Ways == CF.L2_WAYS && l2Sets == CF.L2_SETS && blockBytes == CF.L2_LINE_BYTES,
    "CacheFlex: the L2 geometry is frozen by the interface registry")
  val wayBits = log2Ceil(l2Ways)
  val setBits = log2Ceil(l2Sets)
  val blockBits = blockBytes * 8
}

case object CacheFlexKey extends Field[Option[CacheFlexConfig]](None)

/** Commands of the dedicated core -> L2 SPM port. Every command addresses physical 64 B slots. */
object CacheFlexL2Cmd {
  val width = 3
  val READ  = 0.U(width.W) // read one slot (with lazy first-touch conversion)
  val WRITE = 1.U(width.W) // byte-masked write of one slot (with conversion)
  val CP    = 2.U(width.W) // coherent memory line at addr -> slot (with conversion)
  val WB    = 3.U(width.W) // slot -> coherent memory line at addr (with conversion)
  val SWEEP = 4.U(width.W) // spm_deallocate sweep of `ways` (spill or wipe)
}

/** Result of the first-touch conversion of the slot addressed by a command. */
object CacheFlexConv {
  val width = 2
  val NONE  = 0.U(width.W)
  val CLEAN = 1.U(width.W)
  val DIRTY = 2.U(width.W)
}

class CacheFlexL2Req(val cfg: CacheFlexConfig) extends Bundle {
  val cmd   = UInt(CacheFlexL2Cmd.width.W)
  val way   = UInt(cfg.wayBits.W)
  val set   = UInt(cfg.setBits.W)
  val owner = UInt(CF.SPM_CTL_OWNER_ID_WIDTH.W)
  val addr  = UInt(64.W)                  // CP/WB: 64 B-aligned line address; SWEEP: spm_backing_ptr
  val wdata = UInt(cfg.blockBits.W)       // WRITE
  val wmask = UInt(cfg.blockBytes.W)      // WRITE: byte enables
  val ways     = UInt(cfg.l2Ways.W)       // SWEEP: returned ways
  val preserve = Bool()                   // SWEEP: spill (1) or wipe (0)
  val oldMap   = UInt(cfg.l2Ways.W)       // SWEEP: WAY_MAP before the returned bits are cleared
}

class CacheFlexL2Resp(val cfg: CacheFlexConfig) extends Bundle {
  val rdata  = UInt(cfg.blockBits.W)      // READ
  val conv   = UInt(CacheFlexConv.width.W)
  val spills = UInt((cfg.setBits + cfg.wayBits + 1).W) // SWEEP: slots spilled
  val error  = Bool()                     // outer bus error on a bridge / spill access
  val backingInvalid = Bool()             // SWEEP (preserve): a spill target fails the PMA check;
                                          // nothing was changed
}

/** Driven by the tile (core side); the L2 sees it flipped. One command in flight at a time. */
class CacheFlexL2Port(val cfg: CacheFlexConfig) extends Bundle {
  val req    = Decoupled(new CacheFlexL2Req(cfg))
  val resp   = Flipped(Valid(new CacheFlexL2Resp(cfg)))
  val wayMap = Output(UInt(cfg.l2Ways.W)) // active WAY_MAP: those ways are excluded from replacement
}

/** Binds the tile's SPM port source to the L2's sink. The L2 is built by the coherence-manager
  * function (inside BaseSubsystem's constructor) before the tiles exist, so it registers its sink
  * here and the subsystem connects it once the tile is instantiated (CanHaveCacheFlexPort). */
object CacheFlexWiring {
  private val l2Sinks = scala.collection.mutable.ArrayBuffer[BundleBridgeSink[CacheFlexL2Port]]()
  def registerL2(sink: BundleBridgeSink[CacheFlexL2Port]): Unit = synchronized { l2Sinks += sink }
  def takeL2(): Seq[BundleBridgeSink[CacheFlexL2Port]] = synchronized {
    val s = l2Sinks.toSeq
    l2Sinks.clear()
    s
  }
}
