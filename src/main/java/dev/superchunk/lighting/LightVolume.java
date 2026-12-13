package dev.superchunk.lighting;

/**
 * World access abstraction for {@link LightEngine} (q-superchunk-port-0219).
 *
 * <p>Coordinates are absolute block coordinates. Implementations must answer
 * for any position the engine probes: the engine stays within the vanilla
 * update range (Manhattan distance &lt; 17) of the origin position, inside
 * the area-loaded gate, mirroring vanilla {@code World.checkLightFor}.
 */
public interface LightVolume {

    /** Vanilla gate: {@code World.isAreaLoaded(pos, radius, false)}. */
    boolean isAreaLoaded(int x, int y, int z, int radius);

    /**
     * Whether {@link #setLight} at this position actually persists (loaded
     * chunk, inside the world height). The engine never queues updates for
     * positions that cannot store light: their read value never reflects a
     * write, so re-scanning them would re-queue their neighbours forever.
     * Vanilla survives the same situation only because its fixed-size queue
     * silently drops the excess entries; a completing engine must exclude
     * non-storable positions structurally instead.
     */
    boolean canStore(int x, int y, int z);

    /** Currently stored light value (0-15) for this volume's light type. */
    int getLight(int x, int y, int z);

    /** Stores a light value (0-15) for this volume's light type. */
    void setLight(int x, int y, int z, int value);

    /**
     * Raw block light opacity on the hook's own scale (Block's
     * {@code lightOpacity} field: 0 for air, 255 for fully opaque) as
     * reported by the block at the position, before the engine applies
     * vanilla's attenuation floor / opaque branch.
     */
    int opacity(int x, int y, int z);

    /**
     * Block-light emission (0-15) of the block at the position. Only
     * consulted for block light; sky-light volumes return 0.
     */
    int emission(int x, int y, int z);

    /** Vanilla {@code World.canSeeSky}: direct sky visibility (sky light only). */
    boolean canSeeSky(int x, int y, int z);
}
