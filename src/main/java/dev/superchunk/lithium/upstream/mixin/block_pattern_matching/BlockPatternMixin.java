// DETACHED (q-0246 adaptation): 1.12.2 の BlockPattern に find(LevelReader, BlockPos) が存在せず、注入点 (BlockPos#offset(III) 呼出しと size ローカル) が無い (match(World, BlockPos) 構造が異なる)ため切り離し。元の 1.21 転写コードは git commit 101c1eb に残っている。
package dev.superchunk.lithium.upstream.mixin.block_pattern_matching;

public class BlockPatternMixin {
}
