// CacheFlex (TASK-8, Phase 2 Stage A): registration point of the L2 SPM sideband sink (L2-001 SB-3).
// The L2 is built inside the coherence-manager wrapper before any tile exists, so the CF
// coherence-manager function registers its SPM sink here (anyLocationMap, like `halt` in
// BankedL2Params.scala) and a post-HasTiles subsystem trait (chipyard CanHaveCacheFlexSpm) binds it.

package freechips.rocketchip.subsystem

import freechips.rocketchip.diplomacy.BundleBridgeSink
import freechips.rocketchip.util.Location
import freechips.rocketchip.cacheflex.SpmL2Port

object CacheFlexSpmL2Location extends Location[BundleBridgeSink[SpmL2Port]]("cacheflex_spm_l2")
