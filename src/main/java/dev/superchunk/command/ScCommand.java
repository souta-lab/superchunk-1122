package dev.superchunk.command;

import dev.superchunk.SuperChunkMod;
import dev.superchunk.pregen.PregenMemoryGate;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentString;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Transcribed from upstream SuperChunk
 * src/main/java/dev/superchunk/com/ishland/c2me/server/utils/common/C2MECommands.java
 * (q-superchunk-port-0248, 2026-12-13). Unverified transcription: not
 * compile-checked or runtime-tested yet.
 *
 * <p>1.12.2 (Forge/Cleanroom) equivalent of upstream's {@code /c2me} Brigadier
 * command. Upstream registered a {@code c2me} literal dispatcher tree
 * (permission level 2, a dev-only {@code debug} branch, and a commented-out
 * {@code notick} branch for a module not yet merged) via
 * {@code MixinCommandManager} into {@code Commands.<init>}. None of that exists
 * on 1.12.2: Brigadier is absent, so this is a {@link CommandBase} with manual
 * string-split subcommand parsing, registered from
 * {@code SuperChunkMod.onServerStarting} via
 * {@code FMLServerStartingEvent.registerServerCommand}.
 *
 * <p>Subcommands:
 * <ul>
 *   <li>{@code /sc pregen} — PregenMemoryGate status (the Chunky-linked state
 *       upstream surfaces only through the mixin; on 1.12.2 the gate reads the
 *       heap directly, so no Chunky/task state is involved).</li>
 *   <li>{@code /sc diag} — state summary receiver: gate status plus the loaded
 *       SuperChunk config summary, the K2 capture summary, and the chunksystem
 *       state line (q-superchunk-port-0540; the summary lines are also written
 *       to the SuperChunk-Diag logger so a leg can recover them from the
 *       server log). Per-pool TerrainPrefetchPool counters are
 *       not reachable from here (pools are per-ChunkProviderServer instances
 *       held in a mixin-side map with no global accessor); that limitation is
 *       reported rather than hidden.</li>
 * </ul>
 */
public final class ScCommand extends CommandBase {

    /** Subcommand names, for usage text and tab completion. */
    private static final List<String> SUBCOMMANDS =
            Collections.unmodifiableList(Arrays.asList("pregen", "diag", "chunksystem", "gpu"));

    @Override
    public String getName() {
        return "sc";
    }

    @Override
    public String getUsage(ICommandSender sender) {
        return "/sc <pregen|diag|chunksystem|gpu parity [chunks] [seed]>";
    }

    /** Upstream gated the whole tree behind permission level 2. */
    @Override
    public int getRequiredPermissionLevel() {
        return 2;
    }

    @Override
    public void execute(net.minecraft.server.MinecraftServer server, ICommandSender sender,
                        String[] args) throws CommandException {
        if (args.length == 0) {
            send(sender, "Usage: /sc <pregen|diag|chunksystem|gpu parity [chunks] [seed]>");
            return;
        }
        String sub = args[0].toLowerCase();
        if ("pregen".equals(sub)) {
            send(sender, PregenMemoryGate.describeStatus());
        } else if ("diag".equals(sub)) {
            send(sender, PregenMemoryGate.describeStatus());
            send(sender, describeConfig());
            // q-superchunk-port-0521: K2 capture summary with all four
            // counters; also logged so a leg can grep it from the server log.
            send(sender, dev.superchunk.SuperChunkDiag.logK2Summary());
            // q-superchunk-port-0540: chunksystem state line (carries the
            // populate deferral counters deferrals=/deferPending=/
            // deferRecovered=); also logged so a leg can grep it from the
            // server log. Before this it existed only as /sc chunksystem
            // sender feedback and never reached any log file.
            send(sender, dev.superchunk.SuperChunkDiag.logChunkSystemLine(describeChunkSystem()));
            // q-superchunk-port-0549: per-busy-holder breakdown behind
            // pending=, so a leg can tell queued drain backlog from
            // dependency-gated residue.
            send(sender, dev.superchunk.SuperChunkDiag.logChunkSystemLine(describeBusyHolders()));
            send(sender, "note: per-pool TerrainPrefetchPool counters are not exposed "
                    + "(pools are per-provider, mixin-owned; no global registry).");
        } else if ("chunksystem".equals(sub)) {
            send(sender, dev.superchunk.SuperChunkDiag.logChunkSystemLine(describeChunkSystem()));
            send(sender, dev.superchunk.SuperChunkDiag.logChunkSystemLine(describeBusyHolders()));
        } else if ("gpu".equals(sub)) {
            runGpu(sender, server, args);
        } else {
            send(sender, "Unknown subcommand '" + args[0]
                    + "'. Usage: /sc <pregen|diag|chunksystem|gpu parity [chunks] [seed]>");
        }
    }

    /**
     * {@code /sc gpu parity [chunks] [seed]} — live-device parity check of
     * the Vulkan terrain and MinableRuns kernels against their CPU
     * references (the production caller for the two kernels that have no
     * hot-path batch point). Chunk count is clamped to 1..32 so the
     * diagnostic stays bounded on the server thread.
     */
    private static void runGpu(ICommandSender sender, net.minecraft.server.MinecraftServer server,
                               String[] args) {
        if (args.length < 2 || !"parity".equalsIgnoreCase(args[1])) {
            send(sender, "Usage: /sc gpu parity [chunks] [seed]");
            return;
        }
        int chunks = 4;
        if (args.length >= 3) {
            try {
                chunks = Math.max(1, Math.min(32, Integer.parseInt(args[2])));
            } catch (NumberFormatException e) {
                send(sender, "chunks must be an integer in 1..32");
                return;
            }
        }
        long seed = 0L;
        if (args.length >= 4) {
            try {
                seed = Long.parseLong(args[3]);
            } catch (NumberFormatException e) {
                send(sender, "seed must be a long");
                return;
            }
        } else if (server != null && server.getWorld(0) != null) {
            seed = server.getWorld(0).getWorldInfo().getSeed();
        }
        try {
            for (String line : dev.superchunk.gpu.OverworldGpuTerrain.runParityDiagnostic(seed, chunks)) {
                send(sender, line);
            }
        } catch (Throwable t) {
            send(sender, "gpu parity failed: " + t);
        }
    }

    /**
     * q-superchunk-port-0549: the per-holder breakdown behind the
     * {@code pending=} count of {@link #describeChunkSystem()}. The
     * re-run 4 leg (q-superchunk-port-0543) ended with pending=10 and
     * the aggregate count could not say which chunks were busy, whether
     * they were queued behind the workers, or gated on a dependency
     * nothing was advancing. Each busy holder is listed with its chunk
     * key (ChunkPos.asLong), current and target stage, and its unmet
     * dependency requirements. Capped so a pathological backlog cannot
     * flood the log.
     */
    private static String describeBusyHolders() {
        final int cap = 64;
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem system
                : dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystems.all()) {
            lines.addAll(system.busyHolderDescriptions());
        }
        StringBuilder sb = new StringBuilder("chunksystem busyholders n=").append(lines.size());
        int shown = Math.min(cap, lines.size());
        for (int i = 0; i < shown; i++) {
            sb.append(" | ").append(lines.get(i));
        }
        if (lines.size() > shown) {
            sb.append(" | +").append(lines.size() - shown).append(" more");
        }
        return sb.toString();
    }

    /** C2ME chunk system state: pending demand and lifetime stage counters. */
    private static String describeChunkSystem() {
        java.util.List<dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem> systems =
                dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystems.all();
        if (systems.isEmpty()) {
            return "chunksystem active=false pending=0 holders=0";
        }
        int pending = 0;
        int holders = 0;
        int deferPending = 0;
        for (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem system : systems) {
            pending += system.pendingCount();
            holders += system.holderCount();
            deferPending += system.deferredPopulateCount();
        }
        return "chunksystem active=true pending=" + pending
                + " holders=" + holders
                + " deferPending=" + deferPending
                + " deferRecovered=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POPULATE_DEFER_RECOVERED.get()
                + " deferrals=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POPULATE_NESTED_DEFERRALS.get()
                + " demanded=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_DEMANDED.get()
                + " disk=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_FROM_DISK.get()
                + " generated=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_GENERATED.get()
                + " registered=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_REGISTERED.get()
                + " populated=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POPULATE_RUNS.get()
                + " fallbacks=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_FALLBACKS.get()
                + " aborts=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_ABORTS.get()
                + " structFast=" + dev.superchunk.worldgen.StructureSpatialIndex.STAT_FAST_PATH.get()
                + " structFallback=" + dev.superchunk.worldgen.StructureSpatialIndex.STAT_FALLBACK.get()
                + " structEmpty=" + dev.superchunk.worldgen.StructureSpatialIndex.STAT_EMPTY.get()
                + " structIndexed=" + dev.superchunk.worldgen.StructureSpatialIndex.STAT_INDEXED.get()
                + " popLockHelped=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POPULATE_LOCK_HELPED.get()
                + " depDemanded=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_DEP_DEMANDED.get()
                + " depSuppressed=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_DEP_SUPPRESSED.get()
                + " depPromoted=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_DEP_PROMOTED.get()
                + " iceFired=" + dev.superchunk.worldgen.IcePass.STAT_FIRED.get()
                + " iceStandDown=" + dev.superchunk.worldgen.IcePass.STAT_STAND_DOWN.get()
                + " popWaitMs=" + (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_TICKET_WAIT_NS.get() / 1_000_000L)
                + " popWaitMaxMs=" + (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_TICKET_WAIT_MAX_NS.get() / 1_000_000L)
                + " popLockMs=" + (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_LOCK_WAIT_NS.get() / 1_000_000L)
                + " popExecMs=" + (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_EXEC_NS.get() / 1_000_000L)
                + " popExecMaxMs=" + (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_EXEC_MAX_NS.get() / 1_000_000L)
                + " popConcMax=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_EXEC_CONC_MAX.get()
                + " popExecOwner=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_EXEC_OWNER.get()
                + " popOrderWaits=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POPULATE_ORDER_GATE_WAITS.get()
                + " popOrderWaitMs=" + (dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POPULATE_ORDER_GATE_WAIT_NS.get() / 1_000_000L)
                + " popOrderTimeouts=" + dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POPULATE_ORDER_GATE_TIMEOUTS.get()
                + " popLeadMs=" + popLeadMs()
                + " popSpanMs=" + popSpanMs();
    }

    /** ms from the first populate ticket to the first POPULATED stage start (0329 diag). */
    private static long popLeadMs() {
        long firstTicket = dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_FIRST_TICKET_NS.get();
        long firstStart = dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_FIRST_START_NS.get();
        return firstTicket == 0L || firstStart == 0L ? -1L : (firstStart - firstTicket) / 1_000_000L;
    }

    /** ms from the first populate ticket to the last populate completion (0329 diag). */
    private static long popSpanMs() {
        long firstTicket = dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_FIRST_TICKET_NS.get();
        long lastEnd = dev.superchunk.com.ishland.c2me.rewrites.chunksystem.common.ChunkSystem.STAT_POP_LAST_END_NS.get();
        return firstTicket == 0L || lastEnd == 0L ? -1L : (lastEnd - firstTicket) / 1_000_000L;
    }

    @Override
    public List<String> getTabCompletions(net.minecraft.server.MinecraftServer server,
                                          ICommandSender sender, String[] args,
                                          @Nullable BlockPos targetPos) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            String prefix = args[0].toLowerCase();
            for (String sub : SUBCOMMANDS) {
                if (sub.startsWith(prefix)) {
                    out.add(sub);
                }
            }
        }
        return out;
    }

    /** True for the listed subcommands at argument position 0 (Forge client sync). */
    @Override
    public boolean isUsernameIndex(String[] args, int index) {
        return false;
    }

    private static String describeConfig() {
        try {
            return "config gpu.enabled=" + SuperChunkMod.config().gpuConfig().enabled()
                    + " worldgenThreads=" + SuperChunkMod.config().worldgenThreads()
                    + " prefetchEnabled=" + SuperChunkMod.config().prefetchEnabled()
                    + " prefetchRadius=" + SuperChunkMod.config().prefetchRadius()
                    + " asyncChunkIo=" + SuperChunkMod.config().asyncChunkIo()
                    + " loggingVerbose=" + SuperChunkMod.config().loggingVerbose();
        } catch (Throwable t) {
            return "config=unavailable (" + t.getClass().getSimpleName() + ")";
        }
    }

    private static void send(ICommandSender sender, String line) {
        sender.sendMessage(new TextComponentString(line));
    }
}
