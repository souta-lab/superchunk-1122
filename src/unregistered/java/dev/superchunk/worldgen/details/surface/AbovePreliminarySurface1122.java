package dev.superchunk.worldgen.details.surface;

// 1122-ADAPT: seam singleton for the 1.21 above-preliminary-surface condition. Upstream compared by
// identity against the static factory result; the seam carries the same identity as INSTANCE.
public final class AbovePreliminarySurface1122 implements ConditionSource1122 {

    public static final AbovePreliminarySurface1122 INSTANCE = new AbovePreliminarySurface1122();

    private AbovePreliminarySurface1122() {
    }
}
