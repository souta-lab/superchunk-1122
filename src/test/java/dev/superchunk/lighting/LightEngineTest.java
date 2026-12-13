package dev.superchunk.lighting;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link LightEngine} against a brute-force fixpoint relaxation
 * of the same raw-light rules: from any starting light field, the
 * engine's incremental two-phase updates must settle to exactly the
 * field that naive whole-grid relaxation reaches. The naive reference is
 * an independent implementation path (full sweeps of
 * {@link LightEngine#rawLight} until no cell changes), so agreement is
 * evidence the decrease/increase queue logic is faithful, including the
 * light-removal (decrease) direction vanilla is most often wrong about.
 */
class LightEngineTest {

    private static final int SX = 20;
    private static final int SY = 20;
    private static final int SZ = 20;

    /** Mutable fake world; one instance serves one light type. */
    private static final class FakeVolume implements LightVolume {
        final int[] opacity = new int[SX * SY * SZ];
        final int[] emission = new int[SX * SY * SZ];
        final int[] light = new int[SX * SY * SZ];
        boolean areaLoaded = true;
        int changeCount;

        static int idx(int x, int y, int z) {
            return (y * SZ + z) * SX + x;
        }

        static boolean in(int x, int y, int z) {
            return x >= 0 && x < SX && y >= 0 && y < SY && z >= 0 && z < SZ;
        }

        @Override
        public boolean isAreaLoaded(int x, int y, int z, int radius) {
            return areaLoaded;
        }

        @Override
        public boolean canStore(int x, int y, int z) {
            return in(x, y, z);
        }

        @Override
        public int getLight(int x, int y, int z) {
            return in(x, y, z) ? light[idx(x, y, z)] : 0;
        }

        @Override
        public void setLight(int x, int y, int z, int value) {
            if (in(x, y, z) && light[idx(x, y, z)] != value) {
                light[idx(x, y, z)] = value;
                changeCount++;
            }
        }

        @Override
        public int opacity(int x, int y, int z) {
            return in(x, y, z) ? opacity[idx(x, y, z)] : 0;
        }

        @Override
        public int emission(int x, int y, int z) {
            return in(x, y, z) ? emission[idx(x, y, z)] : 0;
        }

        @Override
        public boolean canSeeSky(int x, int y, int z) {
            if (x < 0 || x >= SX || z < 0 || z >= SZ) {
                return true;
            }
            for (int yy = y + 1; yy < SY; yy++) {
                if (opacity[idx(x, yy, z)] != 0) {
                    return false;
                }
            }
            return true;
        }

        FakeVolume copyWorld() {
            FakeVolume copy = new FakeVolume();
            System.arraycopy(opacity, 0, copy.opacity, 0, opacity.length);
            System.arraycopy(emission, 0, copy.emission, 0, emission.length);
            System.arraycopy(light, 0, copy.light, 0, light.length);
            return copy;
        }
    }

    private static FakeVolume randomWorld(long seed) {
        FakeVolume volume = new FakeVolume();
        Random random = new Random(seed);
        for (int i = 0; i < volume.opacity.length; i++) {
            int roll = random.nextInt(100);
            volume.opacity[i] = roll < 70 ? 0 : roll < 85 ? 1 : 15;
            int emissionRoll = random.nextInt(100);
            volume.emission[i] = emissionRoll < 4 ? 14 : emissionRoll < 5 ? 15 : 0;
        }
        return volume;
    }

    /** Brute-force reference: sweep rawLight over the whole grid until stable. */
    private static void relaxToFixpoint(FakeVolume volume, boolean sky) {
        for (int sweep = 0; sweep < 10_000; sweep++) {
            volume.changeCount = 0;
            for (int y = 0; y < SY; y++) {
                for (int z = 0; z < SZ; z++) {
                    for (int x = 0; x < SX; x++) {
                        int raw = LightEngine.rawLight(volume, sky, x, y, z);
                        volume.setLight(x, y, z, raw);
                    }
                }
            }
            if (volume.changeCount == 0) {
                return;
            }
        }
        throw new AssertionError("relaxation did not converge");
    }

    /** Engine reference: call checkLight on every cell until a full pass changes nothing. */
    private static void settleWithEngine(FakeVolume volume, boolean sky) {
        for (int pass = 0; pass < 10_000; pass++) {
            volume.changeCount = 0;
            for (int y = 0; y < SY; y++) {
                for (int z = 0; z < SZ; z++) {
                    for (int x = 0; x < SX; x++) {
                        assertTrue(LightEngine.checkLight(volume, sky, x, y, z));
                    }
                }
            }
            if (volume.changeCount == 0) {
                return;
            }
        }
        throw new AssertionError("engine did not settle");
    }

    @Test
    void blockLightFromDarkMatchesFixpoint() {
        FakeVolume reference = randomWorld(0xB10C);
        FakeVolume engine = reference.copyWorld();
        relaxToFixpoint(reference, false);
        settleWithEngine(engine, false);
        assertArrayEquals(reference.light, engine.light);
    }

    @Test
    void skyLightFromDarkMatchesFixpoint() {
        FakeVolume reference = randomWorld(0x5117);
        FakeVolume engine = reference.copyWorld();
        relaxToFixpoint(reference, true);
        settleWithEngine(engine, true);
        assertArrayEquals(reference.light, engine.light);
    }

    @Test
    void blockLightAfterRandomEditsMatchesFixpoint() {
        FakeVolume reference = randomWorld(0xED17);
        FakeVolume engine = reference.copyWorld();
        relaxToFixpoint(reference, false);
        settleWithEngine(engine, false);
        assertArrayEquals(reference.light, engine.light);

        // Apply identical world edits to both (blocks placed/removed,
        // emitters added/removed) without touching stored light, then let
        // each side recover: relaxation from the stale field vs the
        // engine's incremental updates. The decrease pass is what carries
        // the engine here.
        Random random = new Random(0xD311);
        for (int i = 0; i < 300; i++) {
            int idx = random.nextInt(reference.opacity.length);
            int newOpacity = random.nextInt(100) < 50 ? 0 : 15;
            int newEmission = random.nextInt(100) < 20 ? 14 : 0;
            reference.opacity[idx] = newOpacity;
            engine.opacity[idx] = newOpacity;
            reference.emission[idx] = newEmission;
            engine.emission[idx] = newEmission;
        }
        relaxToFixpoint(reference, false);
        settleWithEngine(engine, false);
        assertArrayEquals(reference.light, engine.light);
    }

    @Test
    void skyLightAfterCeilingEditMatchesFixpoint() {
        FakeVolume reference = randomWorld(0xCE11);
        FakeVolume engine = reference.copyWorld();
        relaxToFixpoint(reference, true);
        settleWithEngine(engine, true);
        assertArrayEquals(reference.light, engine.light);

        // Slam an opaque ceiling over the whole grid at y = SY-3.
        for (int x = 0; x < SX; x++) {
            for (int z = 0; z < SZ; z++) {
                int idx = FakeVolume.idx(x, SY - 3, z);
                reference.opacity[idx] = 15;
                engine.opacity[idx] = 15;
            }
        }
        relaxToFixpoint(reference, true);
        settleWithEngine(engine, true);
        assertArrayEquals(reference.light, engine.light);
    }

    @Test
    void unloadedAreaReturnsFalseAndChangesNothing() {
        FakeVolume volume = randomWorld(0x0FF);
        volume.areaLoaded = false;
        int[] before = Arrays.copyOf(volume.light, volume.light.length);
        assertFalse(LightEngine.checkLight(volume, false, 10, 10, 10));
        assertArrayEquals(before, volume.light);
    }

    @Test
    void rawLightRules() {
        FakeVolume volume = new FakeVolume();
        // Sky-visible cell is 15 regardless of stored neighbours.
        assertEquals(15, LightEngine.rawLight(volume, true, 3, 19, 3));
        // Fully opaque cell reports only its own emission.
        int opaqueIdx = FakeVolume.idx(5, 5, 5);
        volume.opacity[opaqueIdx] = 15;
        volume.emission[opaqueIdx] = 14;
        assertEquals(14, LightEngine.rawLight(volume, false, 5, 5, 5));
        // Neighbour of a stored 15 source with opacity 0 attenuates by the floor of 1.
        volume.setLight(5, 5, 5, 15);
        assertEquals(14, LightEngine.rawLight(volume, false, 5, 4, 5));
        // Emission >= 14 wins outright even inside a low-opacity cell.
        int emitterIdx = FakeVolume.idx(8, 8, 8);
        volume.emission[emitterIdx] = 15;
        assertEquals(15, LightEngine.rawLight(volume, false, 8, 8, 8));
    }
}
