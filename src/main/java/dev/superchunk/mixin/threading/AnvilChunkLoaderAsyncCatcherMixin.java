/*
 * Upstream: ~/workspace/superchunk-port/upstream-SuperChunk/src/main/java/dev/superchunk/com/ishland/c2me/fixes/general/threading_issues/mixin/asynccatchers/MixinThreadedAnvilChunkStorage.java
 * Transcribed 2026-12-13 for q-0243. UNVERIFIED: not compiled or tested yet.
 */
package dev.superchunk.mixin.threading;

import dev.superchunk.worldgen.threading.AsyncCatcher;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Async catcher for entity loading through chunk storage (C2ME
 * {@code threading_issues}, Phase0).
 *
 * <p>Upstream guards {@code ChunkMap#addEntity} / {@code removeEntity} at HEAD
 * against the {@code mainThreadExecutor} (plus a Skein exemption, dropped
 * here — see {@link AsyncCatcher}): loading or unloading an entity into the
 * chunk map is server-thread work, and doing it from a worker thread corrupts
 * the map. 1.12.2 has no {@code ChunkMap} and no entity add/remove hooks on
 * the storage class; entities enter live chunk/world state through the Anvil
 * loader instead, so the two upstream guards map to:
 * <ul>
 *   <li>{@code addEntity} → {@link AnvilChunkLoader#loadChunk(World, int, int)}
 *       (builds the chunk and loads its entities) and, directly,
 *       {@link AnvilChunkLoader#loadEntities(World, NBTTagCompound, Chunk)}
 *       (spawns every saved entity of the chunk into the world/chunk). Both
 *       are guarded; the nested {@code loadChunk → loadEntities} call is on
 *       the same thread, so a legitimate server-thread load passes both.</li>
 *   <li>{@code removeEntity} → no counterpart in this class. In 1.12.2 entity
 *       unload is driven by chunk unload on the server thread
 *       ({@code ChunkProviderServer} / {@code WorldServer}), not by a storage
 *       hook, so there is nothing here to guard; not transcribed.</li>
 * </ul>
 *
 * <p>Deliberately <em>not</em> guarded: {@code writeNextIO()} and
 * {@code saveChunk(World, Chunk)}. {@code writeNextIO} legitimately runs on
 * the {@code File IO Thread} (and is parallelised by
 * {@code dev.superchunk.mixin.chunkio.AnvilChunkLoaderMixin} over immutable
 * NBT snapshots), and {@code saveChunk} only serialises a snapshot — upstream
 * likewise leaves the storage write path alone and guards only the live-state
 * entity transitions. This is a separate mixin class from that chunkio wiring;
 * the two never share a file.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderAsyncCatcherMixin {

    @Inject(method = "loadChunk", at = @At("HEAD"))
    private void superchunk$preventAsyncEntityLoad(World worldIn, int x, int z, CallbackInfoReturnable<Chunk> cir) {
        AsyncCatcher.requireOnServerThread(worldIn, "AnvilChunkLoader#loadChunk");
    }

    // q-0257: loadEntities keeps its MCP name in SRG (no obfuscation mapping
    // entry exists), so the AP mapping lookup must be skipped with remap=false.
    @Inject(method = "loadEntities", at = @At("HEAD"), remap = false)
    private void superchunk$preventAsyncLoadEntities(World worldIn, NBTTagCompound compound, Chunk chunk, CallbackInfo ci) {
        AsyncCatcher.requireOnServerThread(worldIn, "AnvilChunkLoader#loadEntities");
    }
}
