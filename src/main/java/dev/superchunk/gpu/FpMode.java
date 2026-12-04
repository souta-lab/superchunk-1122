package dev.superchunk.gpu;

import java.util.Locale;

/**
 * Desired floating-point precision for OpenCL GPU terrain offload.
 *
 * <p>Ported from upstream SuperChunk ({@code dev.superchunk.gpu.FpMode}).
 */
public enum FpMode {
    AUTO,
    FP64,
    FP32;

    public boolean useFp32(boolean deviceHasFp64) {
        return switch (this) {
            case FP32 -> true;
            case FP64 -> false;
            case AUTO -> !deviceHasFp64;
        };
    }

    public boolean prefersFp64Device() {
        return this != FP32;
    }

    public static FpMode parse(String s, FpMode def) {
        if (s == null) {
            return def;
        }
        return switch (s.trim().toLowerCase(Locale.ROOT)) {
            case "auto", "false" -> AUTO;
            case "fp64", "true" -> FP64;
            case "fp32" -> FP32;
            default -> def;
        };
    }

    public String token() {
        return name().toLowerCase(Locale.ROOT);
    }
}
