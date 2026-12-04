package dev.superchunk.gpu;

import org.apache.logging.log4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Two-layer cache for compiled OpenCL programs (in-memory deduplication + on-disk binary cache).
 *
 * <p>Ported from upstream SuperChunk ({@code dev.superchunk.gpu.CLProgramCache}) and adapted for
 * Minecraft 1.12.2 / Cleanroom (Log4j2, configurable cache directory without NeoForge FMLPaths).
 */
public final class CLProgramCache {

    private static final Logger LOGGER = OpenCLBackend.LOGGER;

    private static final Map<String, CLProgram> MEM = new ConcurrentHashMap<>();
    private static final Map<String, Object> LOCKS = new ConcurrentHashMap<>();

    private static volatile Path configuredBaseDir = Path.of("config", "superchunk-gpu-cache");
    private static volatile Path cacheDir;
    private static volatile String deviceTag;
    private static final AtomicLong EPOCH = new AtomicLong();
    private static volatile boolean diskEnabled = true;

    private static final long PRUNE_MAX_AGE_MILLIS = 30L * 24 * 60 * 60 * 1000;
    private static final int PRUNE_MAX_FILES = 256;

    private static final LongAdder memHits = new LongAdder();
    private static final LongAdder diskHits = new LongAdder();
    private static final LongAdder builds = new LongAdder();
    private static final LongAdder buildNanos = new LongAdder();

    private CLProgramCache() {
    }

    /** Configures the on-disk cache directory (call before first build, e.g. in preInit or tests). */
    public static synchronized void setCacheDir(Path dir) {
        configuredBaseDir = dir;
        cacheDir = null;
        diskEnabled = (dir != null);
    }

    /**
     * Returns a built program for {@code (source, options)}, reusing an in-memory shared program,
     * else loading from disk binary cache, else compiling from source and persisting the binary.
     * The returned program is refcounted: the caller MUST {@link CLProgram#close()} it once.
     * Returns {@code null} on build failure (caller falls back to CPU).
     */
    public static CLProgram getOrBuild(String source, String options) {
        final long epoch = EPOCH.get();
        ensureDeviceTag();
        String opt = CLProgram.effectiveOptions(options);
        String key = computeCacheKey(deviceTag, opt, source);

        CLProgram existing = MEM.get(key);
        if (existing != null && existing.retain()) {
            memHits.increment();
            return existing;
        }

        Object lock = LOCKS.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            existing = MEM.get(key);
            if (existing != null && existing.retain()) {
                memHits.increment();
                return existing;
            }

            CLProgram program = null;

            byte[] cached = readDisk(key);
            if (cached != null) {
                program = CLProgram.buildFromBinary(cached, opt);
                if (program != null) {
                    diskHits.increment();
                } else {
                    LOGGER.debug("Cached OpenCL binary rejected (driver change?); recompiling.");
                }
            }

            if (program == null) {
                long buildStart = System.nanoTime();
                program = CLProgram.build(source, opt);
                long buildTime = System.nanoTime() - buildStart;
                if (program == null) {
                    return null;
                }
                builds.increment();
                buildNanos.add(buildTime);
                LOGGER.info("Compiled OpenCL program ({} chars) in {} ms",
                        source.length(), buildTime / 1_000_000L);
                byte[] bin = program.getBinary();
                if (bin != null) {
                    writeDisk(key, bin);
                }
            }

            program.markShared(1);
            MEM.put(key, program);
            if (EPOCH.get() != epoch) {
                if (MEM.remove(key, program)) {
                    program.close();
                }
                return null;
            }
            if (!program.retain()) {
                MEM.remove(key, program);
                return null;
            }
            return program;
        }
    }

    /** Releases the cache's own references and resets lazily resolved device identity. */
    public static void clearMemory() {
        EPOCH.incrementAndGet();
        List<CLProgram> doomed = new ArrayList<>(MEM.values());
        MEM.clear();
        LOCKS.clear();
        for (CLProgram p : doomed) {
            try {
                p.close();
            } catch (Throwable ignored) {
            }
        }
        deviceTag = null;
        cacheDir = null;
        diskEnabled = (configuredBaseDir != null);
    }

    public static long builds() {
        return builds.sum();
    }

    public static long memHits() {
        return memHits.sum();
    }

    public static long diskHits() {
        return diskHits.sum();
    }

    public static int cachedCount() {
        return MEM.size();
    }

    public static void logStats(String when) {
        LOGGER.info("OpenCL program cache ({}): builds={} ({} ms), memHits={}, diskHits={}, live={}",
                when, builds.sum(), buildNanos.sum() / 1_000_000L, memHits.sum(), diskHits.sum(), MEM.size());
    }

    /** Pure deterministic SHA-256 key helper (package-private for unit testing). */
    static String computeCacheKey(String tag, String effectiveOptions, String source) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update((tag != null ? tag : "").getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
            md.update((effectiveOptions != null ? effectiveOptions : "").getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
            byte[] h = md.digest((source != null ? source : "").getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(h.length * 2);
            for (byte b : h) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return Integer.toHexString((tag + effectiveOptions + source).hashCode());
        }
    }

    private static void ensureDeviceTag() {
        if (deviceTag == null) {
            synchronized (CLProgramCache.class) {
                if (deviceTag == null) {
                    OpenCLDevice dev = OpenCLBackend.getDevice();
                    if (dev != null) {
                        deviceTag = dev.name() + "|" + dev.openclVersion() + "|" + dev.driverVersion();
                    } else {
                        deviceTag = "unknown";
                    }
                }
            }
        }
    }

    private static Path dir() {
        Path d = cacheDir;
        if (d == null) {
            synchronized (CLProgramCache.class) {
                if (cacheDir == null) {
                    try {
                        Path base = configuredBaseDir;
                        if (base == null) {
                            diskEnabled = false;
                            return null;
                        }
                        Files.createDirectories(base);
                        prune(base);
                        cacheDir = base;
                    } catch (Throwable t) {
                        LOGGER.debug("Could not init OpenCL program cache dir; disk cache disabled: {}", t.toString());
                        diskEnabled = false;
                        return null;
                    }
                }
                d = cacheDir;
            }
        }
        return d;
    }

    private static void prune(Path base) {
        try {
            long now = System.currentTimeMillis();
            Map<Path, Long> live = new HashMap<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(base, "*.clbin*")) {
                for (Path p : ds) {
                    try {
                        String name = p.getFileName().toString();
                        long mtime = Files.getLastModifiedTime(p).toMillis();
                        if (name.endsWith(".clbin.tmp") || now - mtime > PRUNE_MAX_AGE_MILLIS) {
                            Files.deleteIfExists(p);
                        } else {
                            live.put(p, mtime);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (live.size() > PRUNE_MAX_FILES) {
                List<Path> oldest = new ArrayList<>(live.keySet());
                oldest.sort(Comparator.comparingLong(live::get));
                int drop = live.size() - PRUNE_MAX_FILES;
                for (int i = 0; i < drop; i++) {
                    try {
                        Files.deleteIfExists(oldest.get(i));
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("OpenCL program cache prune failed: {}", t.toString());
        }
    }

    private static byte[] readDisk(String key) {
        if (!diskEnabled) {
            return null;
        }
        try {
            Path d = dir();
            if (d == null) {
                return null;
            }
            Path f = d.resolve(key + ".clbin");
            if (Files.isReadable(f)) {
                byte[] bytes = Files.readAllBytes(f);
                try {
                    Files.setLastModifiedTime(f, FileTime.from(Instant.now()));
                } catch (Throwable ignored) {
                }
                return bytes;
            }
        } catch (Throwable t) {
            LOGGER.debug("OpenCL program cache read failed: {}", t.toString());
        }
        return null;
    }

    private static void writeDisk(String key, byte[] binary) {
        if (!diskEnabled) {
            return;
        }
        try {
            Path d = dir();
            if (d == null) {
                return;
            }
            Path tmp = d.resolve(key + ".clbin.tmp");
            Files.write(tmp, binary);
            Files.move(tmp, d.resolve(key + ".clbin"), StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable t) {
            LOGGER.debug("OpenCL program cache write failed: {}", t.toString());
        }
    }
}
