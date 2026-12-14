package dev.superchunk;

import dev.superchunk.config.FullSpeedLoading;
import dev.superchunk.config.PlayerLatency;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Mixin config plugin for SuperChunk 1.12.2.
 *
 * <p>Implements the upstream stand-down discipline: if an incompatible mod that replaces the same
 * subsystem is detected on the classpath (e.g. CubicChunks for chunk height/storage, Alfheim or
 * Phosphor for lighting), SuperChunk stands down the overlapping mixin group rather than crashing.
 *
 * <p>Compat audit 2026-12-12 (q-superchunk-port-0213) findings encoded below:
 * <ul>
 *   <li>UniversalTweaks' {@code UTChunkSavingMixin} injects a cancellable HEAD handler into
 *   {@code AnvilChunkLoader.writeNextIO} — the exact point SuperChunk's async-IO mixin also
 *   cancellable-injects, with its own save queue. Both draining the same save pipeline is a
 *   genuine conflict, so SuperChunk stands down its whole chunkio group when UT is present.</li>
 *   <li>Alfheim and Pulsar are full lighting engines: they {@code @Overwrite} Chunk lighting
 *   methods, cancel vanilla lighting entry points, and hook Chunk construction. SuperChunk's
 *   {@code ChunkFastBuilderMixin} rewrites Chunk construction from the primer, so it
 *   originally stood down when a lighting engine was present. The stand-down was later
 *   re-grained per engine (Pulsar coexists, rivals still stand it down); the current
 *   contract is the lighting-layering bullet below.</li>
 *   <li>VintageFix (Chunk.getBlockState overwrite, ChunkProviderServer chunk-map swap) and
 *   StellarCore (Chunk TE-cache / alternate-constructor hooks) were audited and have no
 *   injection-point collision with SuperChunk; no stand-down is applied for them.</li>
 *   <li>OpenTerrainGenerator (q-superchunk-port-0220, residual R4 of q-0217; PLAN §4.1-5
 *   names it explicitly) replaces the overworld generator and biome pipeline wholesale
 *   with its own {@code IChunkGenerator} / biome layers when an OTG world type is in
 *   use, and hooks world creation. SuperChunk's worldgen mixins are written against
 *   exact vanilla generator classes and vanilla biome grids, so — compat first, per
 *   the absolute compatibility rule — the whole worldgen mixin group stands down
 *   when OTG is present, in every world, rather than risking interference in the
 *   worlds OTG does not own. Chunk IO and the server prefetch pool do not touch
 *   generator semantics and stay enabled.</li>
 *   <li>Lighting layering on top of Pulsar (q-superchunk-port-0239 as
 *   amended by q-superchunk-port-0262, decided 2026-12-13): Pulsar is
 *   the base lighting engine and a hard dependency
 *   ({@code required-after:pulsar}) — SuperChunk does not load without
 *   it, and SuperChunk ships no propagation engine of its own (the
 *   q-0219 native engine stays removed: Pulsar owns the propagation
 *   entry points, e.g. it cancels {@code World.checkLightFor} and the
 *   vanilla Chunk lighting bookkeeping at HEAD, so a second engine at
 *   the same entry points would be a rival replacement, not a layer).
 *   What SuperChunk stacks on top of that base is feed- and query-side
 *   only: (a) {@code ChunkFastBuilderMixin}, the primer-to-storage
 *   conversion that feeds chunks into Pulsar's pipeline, and
 *   (b) {@code BlockLightHookMixin}, which serves the Forge
 *   position-aware light hooks from {@code StateFlagCache} for blocks
 *   that do not override them. Pulsar's own jar (0.7.7-beta, audited
 *   2026-12-13) was checked for (a): its Chunk injections are a
 *   {@code <init>(World, int, int)} RETURN initialiser plus
 *   read/onLoad/onUnload hooks, and its vanilla-lighting cancellations
 *   ({@code generateSkylightMap} and friends) run after the fill loop
 *   either way — nothing touches the primer constructor or its fill
 *   loop, so the builder coexists with Pulsar and no longer stands
 *   down for it. The rival engines (Alfheim / Phosphor / Hesperus)
 *   keep the {@code ChunkFastBuilderMixin} stand-down: their Chunk
 *   construction hooks were not re-audited to that depth, and
 *   compatibility wins ties. If a rival engine is present alongside
 *   Pulsar, the rival stand-down still applies.
 *   UniversalTweaks' smooth-lighting tweak was checked against
 *   the co-load jar (2026-12-13): it targets client
 *   {@code BlockModelRenderer} ambient occlusion, not the light engine,
 *   so it is not part of this set.</li>
 *   <li>Lithium-original features (q-superchunk-port-0218): the
 *   {@code mixin.lithium} group (path-node-type cache) has no stand-down
 *   entry. The LoliASM 5.32 jar was censused directly (2026-12-13,
 *   closing the q-0213 residual): its mixin configs target client
 *   rendering, crash hardening, data structures and bugfixes, and its
 *   refmap contains no lighting, pathfinding or light-hook targets, so
 *   there is no overlap to stand down from. Features whose domains
 *   LoliASM does cover (BlockPos hashing, entity bugfix surface) are
 *   excluded from the port scope in PLAN §4.1 instead, and both caches
 *   self-exclude any block that overrides the relevant vanilla hooks, so
 *   custom semantics are never frozen. LoliASM presence is still detected
 *   and logged so a future overlapping feature has its trigger ready.</li>
 * </ul>
 */
public final class SuperChunkMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LogManager.getLogger("SuperChunk-Mixin");

    private boolean hasCubicChunks;
    private boolean hasPulsar;
    private boolean hasRivalLightingEngine;
    private boolean hasUniversalTweaks;
    private boolean hasOpenTerrainGenerator;
    private boolean hasLoliASM;
    private boolean distEnabled = true;
    private boolean distPlayerMoveEnabled = true;
    private boolean distPlayerIndexEnabled = true;

    @Override
    public void onLoad(String mixinPackage) {
        this.hasCubicChunks = isClassPresent("io.github.opencubicchunks.cubicchunks.core.CubicChunks");
        // Pulsar is the required base lighting engine (required-after:pulsar):
        // it is always present in a loadable SuperChunk install, and the
        // SuperChunk layers are designed to stack on top of it, so its
        // presence alone stands nothing down (q-superchunk-port-0262).
        this.hasPulsar = isClassPresent("com.sumirelabs.pulsar.core.RgbMixinSelection");
        // Rival lighting engines (Phosphor lineage): full Chunk-construction
        // owners whose primer-constructor surface was not re-audited; the
        // ChunkFastBuilder stand-down is kept for them (compat first).
        this.hasRivalLightingEngine =
                isClassPresent("dev.redstudio.alfheim.Alfheim")
                        || isClassPresent("me.jellysquid.mods.phosphor.mod.PhosphorMod")
                        // Hesperus (Phosphor fork). Several entry-class
                        // spellings are probed because the exact main class
                        // differs between builds; the package is stable.
                        || isClassPresent("org.embeddedt.hesperus.HesperusMod")
                        || isClassPresent("org.embeddedt.hesperus.Hesperus")
                        || isClassPresent("org.embeddedt.hesperus.HesperusPlugin");

        if (this.hasCubicChunks) {
            LOGGER.info("Detected CubicChunks; standing down SuperChunk chunk-storage mixins.");
        }
        if (this.hasPulsar) {
            LOGGER.info("Detected Pulsar (required base lighting engine); SuperChunk layers stay enabled on top of it.");
            LOGGER.info("Detected Pulsar; standing down SuperChunk MixinHeightmapPrimeFast (Pulsar's MixinChunkVanillaLighting owns Chunk#generateSkylightMap; firing audit 2026-12-13).");
        }
        if (this.hasRivalLightingEngine) {
            LOGGER.info("Detected Alfheim/Phosphor/Hesperus; standing down SuperChunk ChunkFastBuilder mixin.");
            LOGGER.info("Detected rival lighting engine; standing down SuperChunk MixinHeightmapPrimeFast (Chunk#generateSkylightMap is the lighting engine's seat; firing audit 2026-12-13).");
        }
        // LoliASM marker verified against the co-load jar (loliasm-5.32,
        // 2026-12-13 census): zone.rong.loliasm.core.LoliMixinPlugin is the
        // plugin class named by every LoliASM mixin config. Detection is
        // logged for the record; per the census in the class javadoc no
        // current SuperChunk feature overlaps LoliASM, so nothing stands
        // down on this signal today.
        this.hasLoliASM = isClassPresent("zone.rong.loliasm.core.LoliMixinPlugin");
        if (this.hasLoliASM) {
            LOGGER.info("Detected LoliASM; standing down SuperChunk lithium shapes mixin (q-superchunk-port-0241) and the lithium tick bundle (q-superchunk-port-0245).");
        }
        this.hasUniversalTweaks = isClassPresent("mod.acgaming.universaltweaks.UniversalTweaks");
        if (this.hasUniversalTweaks) {
            LOGGER.info("Detected UniversalTweaks; standing down SuperChunk chunkio mixins (writeNextIO conflict).");
        }
        // OpenTerrainGenerator (modid "openterraingenerator", PG85/Team OTG and
        // its 1.12.2 forks, which keep the com.pg85.otg package). Probe several
        // entry/core class names: the jar splits into a core and a Forge module
        // whose exact entry class differs between releases, while the package is
        // stable across all of them.
        this.hasOpenTerrainGenerator =
                isClassPresent("com.pg85.otg.OpenTerrainGenerator")
                        || isClassPresent("com.pg85.otg.OTG")
                        || isClassPresent("com.pg85.otg.forge.OpenTerrainGenerator")
                        || isClassPresent("com.pg85.otg.forge.OTGPlugin")
                        || isClassPresent("com.pg85.otg.forge.ForgeEngine");
        if (this.hasOpenTerrainGenerator) {
            LOGGER.info("Detected OpenTerrainGenerator; standing down SuperChunk worldgen mixins.");
        }
        // Distribution (delivery) features, transcribed from upstream SuperChunk's
        // player.predictiveGen cluster (dist.* keys here). Upstream gates the predictive
        // hooks on the PredictiveGen.ENABLED static-final read from its Properties-backed
        // config at boot; mixin-plugin time here runs before SuperChunkMod.preInit loads
        // the file-backed SuperChunkConfig (which carries dist.*), so the gate reads
        // superchunk.properties directly when it exists. System properties
        // superchunk.dist.enabled / superchunk.dist.playerMoveOrdering override the file.
        // Unreadable/missing file -> upstream defaults (both ON). The runtime hooks
        // additionally re-check PredictiveGen.ENABLED per tick (post-preInit snapshot).
        Properties distProps = readDistPropertiesQuietly();
        this.distEnabled = parseDistFlag(distProps, "dist.predictiveGen",
                "superchunk.dist.enabled", true);
        this.distPlayerMoveEnabled = this.distEnabled && parseDistFlag(distProps,
                "dist.playerMoveOrdering", "superchunk.dist.playerMoveOrdering", true);
        if (!this.distEnabled || !this.distPlayerMoveEnabled) {
            LOGGER.info("dist.* disabled in superchunk.properties/system property; standing down "
                    + "predictive-gen mixins (predictiveGen={} playerMoveOrdering={}).",
                    this.distEnabled, this.distPlayerMoveEnabled);
        }
        // Upstream calls PredictiveGen.logBootLine() here. PORT-NOTE: that snapshot is only
        // file-backed after preInit in this tree, so the boot line is emitted by
        // MixinPlayerChunkMapPredictiveGen on its first tick instead (see PredictiveGen).
        // Distribution cluster (dist.*) boot lines, upstream-shaped: one line per enabled
        // flag, only when ON (FullSpeedLoading/PlayerLatency.logBootLine self-guard).
        try {
            FullSpeedLoading.logBootLine();
            PlayerLatency.logBootLine();
        } catch (Throwable ignored) {
            // Boot lines must never break mixin application.
        }
        // The VMP player index (dist.playerIndex), q-superchunk-port-0242: same
        // early-properties gate as above; the system property
        // superchunk.dist.playerIndex overrides the file. Default ON.
        this.distPlayerIndexEnabled = parseDistFlag(distProps, "dist.playerIndex",
                "superchunk.dist.playerIndex", true);
        if (!this.distPlayerIndexEnabled) {
            LOGGER.info("dist.playerIndex disabled in superchunk.properties/system property; standing down the VMP player index mixin.");
        }
    }

    private static Properties readDistPropertiesQuietly() {
        Properties props = new Properties();
        try {
            File configDir = net.minecraftforge.fml.common.Loader.instance().getConfigDir();
            File file = new File(configDir, "superchunk.properties");
            if (file.isFile()) {
                try (InputStream in = new FileInputStream(file)) {
                    props.load(in);
                }
            }
        } catch (Throwable ignored) {
            // Early/unusual launch paths (tests, dedicated loaders): defaults apply.
        }
        return props;
    }

    private static boolean parseDistFlag(Properties props, String key, String systemProperty, boolean fallback) {
        String sys = System.getProperty(systemProperty);
        if (sys != null && !sys.trim().isEmpty()) {
            return Boolean.parseBoolean(sys.trim());
        }
        String raw = props.getProperty(key);
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        return Boolean.parseBoolean(raw.trim());
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        // q-superchunk-port-0247: No-Tick VD gate (upstream notickvd
        // MixinPlugin): module enable + ext-render-distance protocol flags,
        // read from superchunk.properties before preInit loads SuperChunkConfig.
        // CubicChunks replaces chunk storage entirely, so notickvd stands
        // down with the other chunk-storage mixins there too.
        if (mixinClassName.contains(".notickvd.")) {
            if (this.hasCubicChunks) {
                return false;
            }
            return dev.superchunk.notickvd.MixinPlugin.shouldApplyNoTickVd(mixinClassName);
        }

        if (this.hasCubicChunks && (mixinClassName.contains(".mixin.worldgen.")
                || mixinClassName.contains(".mixin.chunkio.")
                || mixinClassName.contains(".mixin.server.")
                || mixinClassName.contains(".mixin.dist.")
                || mixinClassName.contains(".mixin.threading.")
                || mixinClassName.contains(".mixin.lithium.tracking.")
                || mixinClassName.contains(".worldgen.details."))) {
            return false;
        }
        // dist.* (predictive generation + player-move ordering): config gate above.
        // The predictive hook is @Inject-only (no @Overwrite), so VintageFix / LoliASM /
        // UniversalTweaks / StellarCore / Pulsar / Alfheim need no presence stand-down;
        // the dist.* toggles are the stand-down switch for this group.
        if (mixinClassName.equals("dev.superchunk.mixin.dist.MixinPlayerChunkMapPredictiveGen") && !this.distEnabled) {
            return false;
        }
        if (mixinClassName.contains(".opts.scheduling.mixin.ordering.player_move.")
                && !this.distPlayerMoveEnabled) {
            return false;
        }
        // Distribution cluster (dist.*): per-feature config gates. The mixins are all
        // @Inject/@ModifyConstant (no @Overwrite), so the competing-mod stand-down below
        // is belt-and-braces on top of the hooks' own checked no-ops: UniversalTweaks
        // (chunk send/save tweaks) stands the whole dist group down, CubicChunks above
        // does the same via its chunk-storage rule. Config reads never throw out of the
        // gate (Throwable -> apply; the hooks self-disable on their static-final flags).
        if (this.hasUniversalTweaks && mixinClassName.contains(".mixin.dist.")) {
            return false;
        }
        if (mixinClassName.equals("dev.superchunk.mixin.dist.MixinPlayerChunkMapFullSpeed")
                && !distToggle(() -> FullSpeedLoading.ENABLED)) {
            return false;
        }
        if ((mixinClassName.equals("dev.superchunk.mixin.dist.MixinPlayerChunkMapLatencyMetrics")
                || mixinClassName.equals("dev.superchunk.mixin.dist.MixinPlayerChunkMapEntryLatencyMetrics"))
                && !distToggle(() -> PlayerLatency.LATENCY_METRICS)) {
            return false;
        }
        if (mixinClassName.contains(".mixin.dist.clientlink.")
                && !distToggle(() -> dev.superchunk.clientlink.ClientLinkConfig.ENABLED)) {
            return false;
        }
        if (shouldStandDownChunkFastBuilder(this.hasPulsar, this.hasRivalLightingEngine)
                && mixinClassName.equals("dev.superchunk.mixin.worldgen.ChunkFastBuilderMixin")) {
            return false;
        }
        // Firing audit (2026-12-13): MixinHeightmapPrimeFast hooks
        // Chunk#generateSkylightMap, which the lighting engines own.
        // Pulsar's MixinChunkVanillaLighting does that method's whole job
        // (its own heightmap descent included) in a HEAD cancellable inject
        // and cancels; same-priority callbacks registered after it never run,
        // so the fast descent could not fire in the production co-load at
        // all — and out-prioritising Pulsar would break the lighting
        // delegation (q-superchunk-port-0239). Unlike ChunkFastBuilder
        // (which stacks on Pulsar and stands down only for rivals), this
        // hook's seat is the cancelled method itself, so it stands down
        // for Pulsar AND the rival engines alike; it stays live only in
        // lighting-engine-free configurations.
        if ((this.hasPulsar || this.hasRivalLightingEngine)
                && mixinClassName.equals("dev.superchunk.worldgen.details.heightmap.MixinHeightmapPrimeFast")) {
            return false;
        }
        // q-superchunk-port-0241: LoliASM's data-structure/bugfix surface is
        // the closest neighbour of the new lithium low-risk bundle; per the
        // brief's absolute-compat rule the bundle's only mixin category
        // (shapes / collision boxes) stands down when LoliASM is present.
        // The math/alloc/collections parts are internal wiring inside
        // SuperChunk's own classes with no LoliASM target overlap
        // (q-superchunk-port-0213 census) and are unaffected.
        if (this.hasLoliASM
                && mixinClassName.equals("dev.superchunk.mixin.lithium.BlockCollisionShapeMixin")) {
            return false;
        }
        // q-superchunk-port-0245: the Lithium tick bundle (hopper,
        // block-entity ticking, tick scheduler, entity collisions) is the
        // densest LoliASM-overlap group in the port (q-superchunk-port-0238
        // classification: LoliASM itself ships Lithium-derived optimizations
        // in these domains). The bundle was transcribed on 2026-12-13 as
        // UNVERIFIED transcriptions; until the per-file overlap map and the
        // standalone measurements land, the whole group stands down when
        // LoliASM is present rather than risking double application.
        if (this.hasLoliASM
                && (mixinClassName.contains(".mixin.lithium.hopper.")
                        || mixinClassName.contains(".mixin.lithium.blockentityticking.")
                        || mixinClassName.contains(".mixin.lithium.tickscheduler.")
                        || mixinClassName.contains(".mixin.lithium.tracking.")
                        || mixinClassName.contains(".mixin.lithium.collisions."))) {
            return false;
        }
        // q-superchunk-port-0260: the q-0246 upstream Lithium bundle
        // (dev.superchunk.lithium.mixin.*, registered by
        // mixins.superchunk.lithium.json) is the same
        // Lithium-derived surface as the q-0245 tick bundle above, only
        // broader (alloc / collections / entity / world categories). It was
        // transcribed as UNVERIFIED transcriptions; under the
        // absolute-compat rule the whole bundle stands down when LoliASM is
        // present, until the per-file overlap map (q-0263 follow-up) lands.
        if (this.hasLoliASM
                && mixinClassName.startsWith("dev.superchunk.lithium.mixin.")) {
            return false;
        }
        if (this.hasUniversalTweaks && (mixinClassName.contains(".mixin.chunkio.")
                || mixinClassName.contains(".mixin.threading."))) {
            // pop254 §6 #3: the AsyncCatcher mixins live in .mixin.threading.
            // (incl. AnvilChunkLoaderAsyncCatcherMixin, same target class as
            // the chunkio stand-down) and previously matched no stand-down
            // condition at all. Compat wins: stand down.
            return false;
        }
        if (this.hasOpenTerrainGenerator && (mixinClassName.contains(".mixin.worldgen.")
                || mixinClassName.contains(".worldgen.details."))) {
            return false;
        }
        // q-superchunk-port-0242: the VMP player index hooks PlayerChunkMap,
        // whose semantics CubicChunks replaces wholesale; it also stands
        // down on its own dist.playerIndex toggle. Upstream kept this
        // mixin behind OverwriteStandDown for the same reason: nothing else
        // reads the index, so leaving it out is always safe.
        if (mixinClassName.equals("dev.superchunk.com.ishland.vmp.mixins.playerwatching.MixinThreadedAnvilChunkStorage")
                && (this.hasCubicChunks || !this.distPlayerIndexEnabled)) {
            return false;
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        // q-0267 (integrated by q-superchunk-port-0300): the Phase0 volatile
        // transformer MUST run in postApply, after Mixin has merged @Shadow
        // field annotations (@MakeVolatile) onto targetClass. Running it in
        // preApply saw zero @MakeVolatile annotations (no-op; census Phase0
        // ACC_VOLATILE was 0/12 on main before this move, 12/12 after).
        dev.superchunk.worldgen.threading.asm.ASMTransformerMakeVolatile.transform(targetClass);
    }

    /**
     * ChunkFastBuilder stand-down contract under the layering policy
     * (q-superchunk-port-0262, 2026-12-13): the builder stands down only
     * for a rival lighting engine (Alfheim / Phosphor / Hesperus). Pulsar
     * is the required base engine and was audited to coexist with the
     * builder (see the class javadoc), so Pulsar's presence alone never
     * stands it down; with both present, the rival stand-down wins.
     * {@code hasPulsar} is part of the signature so the contract is
     * stated — and testable — in full, not because it changes the result.
     */
    static boolean shouldStandDownChunkFastBuilder(boolean hasPulsar, boolean hasRivalLightingEngine) {
        return hasRivalLightingEngine;
    }

    /** dist.* config gate read: any trouble applying the mixin is worse than a no-op hook. */
    private static boolean distToggle(java.util.function.BooleanSupplier flag) {
        try {
            return flag.getAsBoolean();
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean isClassPresent(String className) {
        String resource = className.replace('.', '/') + ".class";
        return SuperChunkMixinPlugin.class.getClassLoader().getResource(resource) != null;
    }
}
