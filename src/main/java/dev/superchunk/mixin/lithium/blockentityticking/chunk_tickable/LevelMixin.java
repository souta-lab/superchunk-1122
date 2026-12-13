// MERGED (sc-partial2-1213, AUDIT §19): this file's chunk_tickable
// @Redirect targeted the same World#updateEntities isBlockLoaded call
// site as blockentityticking/sleeping/LevelMixin, and two redirects
// cannot own one site. The chunk-position cache is folded into the
// sleeping mixin's handler (which already owned the site), so this
// class is retired as an empty shell. The upstream optimisation itself
// is live — see sleeping/LevelMixin.
package dev.superchunk.mixin.lithium.blockentityticking.chunk_tickable;

public abstract class LevelMixin {
}
