package dev.superchunk.lithium.upstream.common.block;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import net.minecraft.block.state.IBlockState;

public abstract class TrackedBlockStatePredicate implements Predicate<IBlockState> {
    public static final AtomicBoolean FULLY_INITIALIZED;

    static {
        FULLY_INITIALIZED = new AtomicBoolean(false);
        if (!BlockStateFlags.ENABLED) { //classload the BlockStateFlags class which initializes the content of ALL_FLAGS
            org.apache.logging.log4j.LogManager.getLogger("SuperChunk-Lithium").info("Lithium Cached IBlockState Flags are disabled!");
        }
    }

    private final int index;

    public TrackedBlockStatePredicate(int index) {
        if (FULLY_INITIALIZED.get()) {
            throw new IllegalStateException("Lithium Cached IBlockState Flags: Cannot register more flags after assuming to be fully initialized.");
        }
        this.index = index;
    }

    public int getIndex() {
        return this.index;
    }
}
