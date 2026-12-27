# 未検証の転写（q-superchunk-port-0246、2026-12-13）

このディレクトリは、上流 SuperChunk（NeoForge 1.21.1）に統合されている Lithium ソースを、パッケージ接頭辞 `dev.superchunk.net.caffeinemc.mods.lithium` → `dev.superchunk.lithium` の書換えだけを行って（当初 upstream サブパッケージへ転写し、q-superchunk-port-0263 で `dev.superchunk.lithium.*` へ統一） 1.12.2 側リポジトリへ転写したものである。

**状態: 転写＋Cleanroom 1.12.2 適応済み（2026-12-13 追加コミット）。** 当初は 1.21 API のままの転写だったが、本人訂正を受けて Cleanroom（1.12.2、MCP マッピング、Java 8、MixinBooter）への適応を行った。335ファイルの内訳は適応済み 208、適応不完全 20（Mojang パッケージ参照が残存、ファイル一覧は night-queue の RESULT 参照）、切り離し（DETACHED スタブ）107。コンパイル確認・テスト・実測・本番結線（mixins json 登録、config トグル、スタンドダウン判定）は依然として行っていない。

## 転写範囲（335ファイル）

- mixin/chunk（15）: palette / no_locking / no_validation / serialization / entity_class_groups
- mixin/world（33）: explosions / raycast / chunk_access / chunk_ticking / combined_heightmap_update / game_events / inline_block_access / inline_height / temperature_cache
- mixin/util（48）: accessors / block_tracking / inventory_change_listening / inventory_comparator_tracking / item_component_and_count_tracking / entity_movement_tracking 等
- mixin/entity（34、collisions を除く）: equipment_tracking / fast checks / inactive_navigations 等
- mixin/experimental（14）: entity block_caching / item_entity_merging 等
- mixin/alloc（26）、mixin/collections（24）、mixin/cached_hashcode（2）
- mixin/block（11、hopper を除く）: redstone_wire 含む、mixin/block_pattern_matching（3）
- api（4）、common/world（30）、common/util（29）、common/tracking（12）、common/entity（14）、common/block（16）、common/shapes（11）、common/config（2）、common/reflection（1）、common/services（5）、common/client（1）

## 対象外（他項目・方針が所有）

- mixin/world/block_entity_ticking、mixin/world/tick_scheduler、mixin/entity/collisions、mixin/block/hopper: q-superchunk-port-0245
- mixin/ai、mixin/gen: 1.12.2 に概念が無く N/A（再構築 q-0238 の判定）
- mixin/math、mixin/shapes の本番実装: q-superchunk-port-0241 で 1.12.2 向けオリジナル実装として着地済み
- LithiumMixinPlugin（config 制御）: 転写対象に含めていない。結線時に 1122 側の SuperChunkMixinPlugin へ統合する
- common/config（LithiumConfig / Option）: 転写済みだが DETACHED（q-superchunk-port-0635、2026-12-27 処分）。`LithiumConfig.load` の呼び出しは無く、上流の `assets/lithium/lithium-mixin-config-{default,dependencies}.properties` は同梱しない。config 制御が必要になった場合は上記のとおり SuperChunkMixinPlugin へ統合する方針であり、properties の転記は行わない
