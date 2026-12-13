// q-superchunk-port-0245: UNVERIFIED TRANSCRIPTION from upstream SuperChunk (Lithium, MC 1.21). Not yet compiled or tested.
// 1.12.2 mapping (category-specific): there is NO LevelChunkTicks in 1.12.2. Scheduled ticks are
// held globally by WorldServer in pendingTickListEntriesHashSet (Set<NextTickListEntry>, MCP
// field_73064_N) and pendingTickListEntriesTreeSet (TreeSet<NextTickListEntry>, MCP field_73065_O;
// task text calls this "pendingTickListEntries"), plus pendingTickListEntriesThisTick (List).
// Chunk distribution at consumption time is via WorldServer#getPendingBlockUpdates(Chunk, boolean).
// This mixin therefore retargets @Mixin(LevelChunkTicks) -> @Mixin(WorldServer) and the upstream
// overwrites onto the corresponding WorldServer methods:
//   schedule(ScheduledTick)      -> updateBlockTick(BlockPos, Block, int, int)   [func_175654_a]
//   hasScheduledTick(BlockPos,T) -> isBlockTickPending(BlockPos, Block)          [func_175691_a]
//   peek()/poll()/getAll()/count()-> getPendingBlockUpdates(Chunk, boolean) retrieval path
//                                   (helpers superchunk$peek/superchunk$poll/superchunk$getAll/
//                                    superchunk$count keep the upstream bodies; see TODOs)
//   removeIf(Predicate)          -> helper only (no 1.12.2 removal API on WorldServer), TODO(verify)
//   save(long, Function)         -> helper superchunk$saveToNBT (no WorldServer save method), TODO(verify)
//   unpack(long)                 -> helper superchunk$unpackSavedTicks (no pendingTicks), TODO(verify)
// Upstream element ScheduledTick<T> -> NextTickListEntry (non-generic); alias fields:
//   pos()         -> entry.position          (public final BlockPos, field_180282_a)
//   type()        -> entry.getBlock()        (func_151351_a; Block, field_151352_g)
//   triggerTick() -> entry.scheduledTime     (public long, field_77180_e; set via setScheduledTime(J))
//   priority()    -> entry.priority          (public int, field_82754_f; TickPriority enum does not
//                                             exist in 1.12.2 - raw int, vanilla range used by blocks
//                                             is small and can be negative, see getBucketKey TODO)
//   subTickOrder()-> tickEntryID             (private final long, field_77178_g; read reflectively
//                                             in OrderedTickQueue, see that file)
// NextTickListEntry in 1.12.2 has ONLY the (BlockPos, Block) constructor; scheduledTime/priority
// are set afterwards via setScheduledTime(long) (fluent, returns this) and setPriority(int).
// Its equals()/hashCode() are position+block only, which matches the upstream dedup semantics.
//
// BLOCKER (must fix before wiring, flagged here rather than silently diverging):
// superchunk$tickToInt keeps the upstream chunk-local encoding (x/z masked to 4 bits each),
// which is correct only because upstream LevelChunkTicks is per-chunk. In the global WorldServer
// scheduler that encoding COLLIDES across chunks: the same local pos+type in different chunks
// would deduplicate against each other. Before this mixin is registered the backend must widen
// the allTicks key (e.g. 64-bit key combining BlockPos.toLong()-style world coords with the type
// index, or a set keyed on (world BlockPos, Block) - noting NextTickListEntry.equals itself is
// already world-pos+block). The upstream encoding is preserved verbatim below for fidelity.
//
// TODO(verify): injection points - updateBlockTick HEAD (cancellable), isBlockTickPending HEAD
// (cancellable), getPendingBlockUpdates(Chunk,Z) HEAD (cancellable). scheduleBlockUpdate
// (func_180497_b) and scheduleUpdate (func_175684_a) are NOT injected: in vanilla they funnel
// into updateBlockTick (scheduleBlockUpdate) / are the Block-state convenience overload -
// the backend must confirm neither bypasses updateBlockTick, or add HEAD injections there too.
// TODO(verify): vanilla storage bypass. Injecting updateBlockTick cancels the vanilla body, so
// pendingTickListEntriesTreeSet/HashSet stay empty while this mixin's buckets hold the ticks.
// Vanilla consumers that read those sets directly (updateBlocks tick loop via
// pendingTickListEntriesThisTick, chunk save/load in AnvilChunkLoader via
// getPendingBlockUpdates) must be re-wired to the buckets before enabling; the getPendingBlockUpdates
// injection below only covers the read side and does NOT poll/consume (upstream poll() is driven
// by the per-chunk tick loop in 1.21; the 1.12.2 consumption loop wiring is TODO(verify)).
// Upstream @Shadow fields with no 1.12.2 equivalent, preserved as comments:
//   @Shadow private @Nullable BiConsumer<LevelChunkTicks<T>, ScheduledTick<T>> onTickAdded;
//     -> no callback exists in 1.12.2; the onTickAdded.accept(...) call in queueTick is commented out.
//   @Shadow private @Nullable List<SavedTick<T>> pendingTicks;
//     -> no SavedTick/pending list in 1.12.2; chunk save/load goes through AnvilChunkLoader NBT.
//   @Mutable @Shadow @Final Set<ScheduledTick<?>> ticksPerPosition;  -> pendingTickListEntriesHashSet
//   @Mutable @Shadow @Final Queue<ScheduledTick<T>> tickQueue;        -> pendingTickListEntriesTreeSet
// The upstream <init> reinit that nulls ticksPerPosition/tickQueue is NOT transcribed as a nulling
// injection here, because nulling the final vanilla WorldServer sets would NPE vanilla paths that
// still run during this unverified stage; backend decides the storage takeover strategy.

package dev.superchunk.mixin.lithium.tickscheduler;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ReferenceAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import dev.superchunk.lithium.scheduler.OrderedTickQueue;
import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

@Mixin(WorldServer.class)
public abstract class LevelChunkTicksMixin {
    private static volatile Reference2IntOpenHashMap<Block> TYPE_2_INDEX;

    static {
        TYPE_2_INDEX = new Reference2IntOpenHashMap<Block>();
        TYPE_2_INDEX.defaultReturnValue(-1);
    }

    private final Long2ReferenceAVLTreeMap<OrderedTickQueue> tickQueuesByTimeAndPriority = new Long2ReferenceAVLTreeMap<OrderedTickQueue>();
    private OrderedTickQueue nextTickQueue;
    // TODO(verify) BLOCKER: see header - IntOpenHashSet + chunk-local tickToInt encoding collides
    // across chunks in the global WorldServer scheduler; widen the key before wiring.
    private final IntOpenHashSet allTicks = new IntOpenHashSet();

    // Upstream: @Mutable @Shadow @Final Set<ScheduledTick<?>> ticksPerPosition;
    // Upstream: @Mutable @Shadow @Final Queue<ScheduledTick<T>> tickQueue;
    @Shadow
    private Set<NextTickListEntry> pendingTickListEntriesHashSet;

    @Shadow
    private TreeSet<NextTickListEntry> pendingTickListEntriesTreeSet;

    // Upstream reinit @Inject(method = {"<init>()V", "<init>(Ljava/util/List;)V"}, at = @At("RETURN"))
    // nulling ticksPerPosition/tickQueue after harvesting pendingTicks into allTicks is NOT
    // transcribed (see header). The harvesting loop equivalent would be:
    //   for (NextTickListEntry e : this.pendingTickListEntriesHashSet)
    //       this.allTicks.add(superchunk$tickToInt(e.position, e.getBlock()));
    // TODO(verify): injection point - WorldServer <init> RETURN, if/when storage takeover happens.

    private static int superchunk$tickToInt(BlockPos pos, Block type) {
        //Y coordinate is 12 bits (BlockPos.toLong)
        //X and Z coordinate is 4 bits each (This scheduler is for a single chunk)
        //20 bits are in use for pos
        //12 bits remaining for the type, so up to 4096 different tickable blocks/fluids (not block states) -> can upgrade to long if needed
        // TODO(verify) BLOCKER: chunk-local masking is wrong for the global WorldServer scheduler (see header).
        int typeIndex = TYPE_2_INDEX.getInt(type);
        if (typeIndex == -1) {
            typeIndex = superchunk$fixMissingType2Index(type);
        }

        int ret = ((pos.getX() & 0xF) << 16) | ((pos.getY() & (0xfff)) << 4) | (pos.getZ() & 0xF);
        ret |= typeIndex << 20;
        return ret;
    }

    //This method must be synchronized, otherwise type->int assignments can be overwritten and therefore change
    //Uses clone and volatile store to ensure only fully initialized maps are used, all threads share the same mapping
    private static synchronized int superchunk$fixMissingType2Index(Block type) {
        //check again, other thread might have replaced the collection
        int typeIndex = TYPE_2_INDEX.getInt(type);
        if (typeIndex == -1) {
            Reference2IntOpenHashMap<Block> clonedType2Index = TYPE_2_INDEX.clone();
            clonedType2Index.put(type, typeIndex = clonedType2Index.size());
            TYPE_2_INDEX = clonedType2Index;
            if (typeIndex >= 4096) {
                throw new IllegalStateException("Lithium Tick Scheduler assumes at most 4096 different block types that receive scheduled ticks exist! Add mixin.world.tick_scheduler=false to the lithium properties/config to disable the optimization!");
            }
        }
        return typeIndex;
    }

    /**
     * Upstream: {@code @Overwrite public void schedule(ScheduledTick<T> orderedTick)} on
     * LevelChunkTicks. 1.12.2 equivalent entry point: WorldServer#updateBlockTick, which creates
     * the NextTickListEntry (scheduledTime = world total time + delay, priority from args).
     */
    @Inject(method = "updateBlockTick", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$updateBlockTick(BlockPos pos, Block blockIn, int delay, int priority, CallbackInfo ci) {
        // setScheduledTime(long) is fluent (returns this); setPriority(int) returns void in 1.12.2.
        NextTickListEntry orderedTick = new NextTickListEntry(pos, blockIn)
                .setScheduledTime(((World) (Object) this).getTotalWorldTime() + delay);
        orderedTick.setPriority(priority);
        int intTick = superchunk$tickToInt(orderedTick.position, orderedTick.getBlock());
        if (this.allTicks.add(intTick)) {
            this.superchunk$queueTick(orderedTick);
        }
        // Vanilla body (adds to pendingTickListEntriesTreeSet/HashSet) is skipped; see header TODO.
        ci.cancel();
    }

    // Computes a timestamped key including the tick's priority
    // Keys can be sorted in descending order to find what should be executed first
    // 60 time bits, 4 priority bits
    // TODO(verify): upstream masks TickPriority.ordinal() (0..3, non-negative). 1.12.2 priority is a
    // raw int and vanilla NextTickListEntry.compareTo orders HIGHER priority first, with block
    // priorities including negative values; (priority & 15) preserves two's-complement low bits but
    // the resulting bucket ordering vs vanilla (-3..3) semantics must be re-checked before wiring.
    private static long superchunk$getBucketKey(long time, int priority) {
        return (time << 4L) | (priority & 15);
    }

    private void superchunk$updateNextTickQueue(boolean checkEmpty) {
        if (checkEmpty && this.nextTickQueue != null && this.nextTickQueue.isEmpty()) {
            OrderedTickQueue removed = this.tickQueuesByTimeAndPriority.remove(this.tickQueuesByTimeAndPriority.firstLongKey());
            if (removed != this.nextTickQueue) {
                throw new IllegalStateException("Next tick queue doesn't have the lowest key!");
            }
        }
        if (this.tickQueuesByTimeAndPriority.isEmpty()) {
            this.nextTickQueue = null;
            return;
        }
        long firstKey = this.tickQueuesByTimeAndPriority.firstLongKey();
        this.nextTickQueue = this.tickQueuesByTimeAndPriority.get(firstKey);
    }

    // Upstream: @Overwrite @Nullable public ScheduledTick<T> peek()
    // TODO(verify): no standalone peek() caller in 1.12.2; kept as helper for the
    // getPendingBlockUpdates retrieval path / future consumption loop wiring.
    private NextTickListEntry superchunk$peek() {
        if (this.nextTickQueue == null) {
            return null;
        }
        return this.nextTickQueue.peek();
    }

    // Upstream: @Overwrite @Nullable public ScheduledTick<T> poll()
    // TODO(verify): consumption wiring - upstream poll() is called by the 1.21 per-chunk tick
    // loop; in 1.12.2 consumption happens in WorldServer#updateBlocks via
    // pendingTickListEntriesThisTick. Polling must be wired there (with allTicks bookkeeping
    // kept intact); this helper is deliberately not injected anywhere yet.
    private NextTickListEntry superchunk$poll() {
        NextTickListEntry orderedTick = this.nextTickQueue.poll();
        if (orderedTick != null) {
            if (this.nextTickQueue.isEmpty()) {
                this.superchunk$updateNextTickQueue(true);
            }
            this.allTicks.remove(superchunk$tickToInt(orderedTick.position, orderedTick.getBlock()));
            return orderedTick;
        }
        return null;
    }

    private void superchunk$queueTick(NextTickListEntry orderedTick) {
        // TODO(verify): Long2ReferenceAVLTreeMap#computeIfAbsent(long, function) fastutil-version dependent; fall back to get/put if absent in the 1.12.2 fastutil.
        OrderedTickQueue tickQueue = this.tickQueuesByTimeAndPriority.computeIfAbsent(superchunk$getBucketKey(orderedTick.scheduledTime, orderedTick.priority), key -> new OrderedTickQueue());
        if (tickQueue.isEmpty()) {
            this.superchunk$updateNextTickQueue(false);
        }
        tickQueue.offer(orderedTick);

        // if (this.onTickAdded != null) {
        //     //noinspection unchecked
        //     this.onTickAdded.accept((LevelChunkTicks<T>) (Object) this, orderedTick);
        // }
        // TODO(verify): onTickAdded (BiConsumer) has no 1.12.2 equivalent - dropped.
    }

    /**
     * Upstream: {@code @Overwrite public boolean hasScheduledTick(BlockPos pos, T type)} on
     * LevelChunkTicks. 1.12.2 equivalent: WorldServer#isBlockTickPending(BlockPos, Block).
     * (WorldServer#isUpdateScheduled(BlockPos, Block) [func_184145_b] is the Forge-side twin;
     * TODO(verify) whether it needs the same injection.)
     */
    @Inject(method = "isBlockTickPending", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$isBlockTickPending(BlockPos pos, Block type, CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(this.allTicks.contains(superchunk$tickToInt(pos, type)));
    }

    // Upstream: @Overwrite public void removeIf(Predicate<ScheduledTick<T>> predicate)
    // TODO(verify): injection point - WorldServer has no scheduled-tick removal API in 1.12.2;
    // kept as helper (nothing calls it until a removal entry point is identified).
    private void superchunk$removeIf(Predicate<NextTickListEntry> predicate) {
        for (ObjectIterator<OrderedTickQueue> tickQueueIterator = this.tickQueuesByTimeAndPriority.values().iterator(); tickQueueIterator.hasNext(); ) {
            OrderedTickQueue nextTickQueue = tickQueueIterator.next();
            nextTickQueue.sort();
            boolean removed = false;
            for (int i = 0; i < nextTickQueue.size(); i++) {
                NextTickListEntry nextTick = nextTickQueue.getTickAtIndex(i);
                if (predicate.test(nextTick)) {
                    nextTickQueue.setTickAtIndex(i, null);
                    this.allTicks.remove(superchunk$tickToInt(nextTick.position, nextTick.getBlock()));
                    removed = true;
                }
            }
            if (removed) {
                nextTickQueue.removeNullsAndConsumed();
            }
            if (nextTickQueue.isEmpty()) {
                tickQueueIterator.remove();
            }
        }
        this.superchunk$updateNextTickQueue(false);
    }

    // Upstream: @Overwrite public Stream<ScheduledTick<T>> getAll()
    //   return this.tickQueuesByTimeAndPriority.values().stream().flatMap(Collection::stream);
    // 1.12.2 retrieval path: WorldServer#getPendingBlockUpdates(Chunk, boolean) returns the
    // chunk's pending entries as a List. Upstream getAll() is global-per-LevelChunkTicks; here
    // the bucket contents are filtered to the requested chunk. TODO(verify): injection point
    // semantics - vanilla also honours the boolean flag and chunk-loaded checks, and (per header)
    // consumption/poll wiring is still open; this returns a snapshot copy and does not poll.
    // Descriptor required: WorldServer also has getPendingBlockUpdates(StructureBoundingBox, boolean).
    @Inject(method = "getPendingBlockUpdates(Lnet/minecraft/world/chunk/Chunk;Z)Ljava/util/List;", at = @At("HEAD"), cancellable = true, require = 0)
    private void superchunk$getPendingBlockUpdates(Chunk chunkIn, boolean unusedIn, CallbackInfoReturnable<List<NextTickListEntry>> cir) {
        List<NextTickListEntry> result = new ArrayList<NextTickListEntry>();
        for (OrderedTickQueue queue : this.tickQueuesByTimeAndPriority.values()) {
            for (NextTickListEntry entry : queue) {
                if ((entry.position.getX() >> 4) == chunkIn.x && (entry.position.getZ() >> 4) == chunkIn.z) {
                    result.add(entry);
                }
            }
        }
        cir.setReturnValue(result);
    }

    private Stream<NextTickListEntry> superchunk$getAll() {
        return this.tickQueuesByTimeAndPriority.values().stream().flatMap(Collection::stream);
    }

    /**
     * Upstream reason: not use unused field
     */
    // Upstream: @Overwrite public int count() { return this.allTicks.size(); }
    // TODO(verify): no count() caller in 1.12.2 WorldServer; kept as helper.
    private int superchunk$count() {
        return this.allTicks.size();
    }

    /**
     * Upstream: {@code @Overwrite public ListTag save(long l, Function<T, String> function)}
     * serialising pendingTicks plus every queued ScheduledTick via SavedTick#save.
     * 1.12.2 has no WorldServer-level save for scheduled ticks: entries are persisted per-chunk
     * by AnvilChunkLoader (chunk NBT) from getPendingBlockUpdates results. The helper below
     * transcribes the upstream body to an NBTTagList of compounds {x, y, z, t, p} (world pos,
     * scheduledTime, priority).
     * TODO(verify): injection point / format - keys and the pendingTicks half must be matched to
     * AnvilChunkLoader's expected chunk NBT keys before this can be used for persistence.
     */
    private NBTTagList superchunk$saveToNBT(long l) {
        NBTTagList nbtList = new NBTTagList();
        // Upstream pendingTicks half (SavedTick list): no 1.12.2 equivalent, dropped.
        for (OrderedTickQueue nextTickQueue : this.tickQueuesByTimeAndPriority.values()) {
            for (NextTickListEntry orderedTick : nextTickQueue) {
                NBTTagCompound tickTag = new NBTTagCompound();
                tickTag.setInteger("x", orderedTick.position.getX());
                tickTag.setInteger("y", orderedTick.position.getY());
                tickTag.setInteger("z", orderedTick.position.getZ());
                tickTag.setLong("t", orderedTick.scheduledTime);
                tickTag.setInteger("p", orderedTick.priority);
                nbtList.appendTag(tickTag);
            }
        }
        return nbtList;
    }

    /**
     * Upstream: {@code @Overwrite public void unpack(long time)} queuing every SavedTick via
     * tick.unpack(time, i++) and clearing pendingTicks.
     * 1.12.2 equivalent: entries loaded from chunk NBT by AnvilChunkLoader already carry absolute
     * scheduledTime (entry.setScheduledTime), so unpack reduces to queueing + dedup registration.
     * TODO(verify): injection point - AnvilChunkLoader load path / WorldServer pendingTickListEntries
     * restoration; sub-ordering of restored entries (upstream negative i offsets) has no direct
     * equivalent because 1.12.2 tickEntryID is assigned at construction in load order.
     */
    private void superchunk$unpackSavedTicks(List<NextTickListEntry> savedTicks) {
        if (savedTicks != null) {
            for (NextTickListEntry tick : savedTicks) {
                if (this.allTicks.add(superchunk$tickToInt(tick.position, tick.getBlock()))) {
                    this.superchunk$queueTick(tick);
                }
            }
        }
    }
}
