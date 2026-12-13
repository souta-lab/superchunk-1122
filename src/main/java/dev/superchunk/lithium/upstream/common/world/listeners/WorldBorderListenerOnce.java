package dev.superchunk.lithium.upstream.common.world.listeners;

import net.minecraft.world.border.IBorderListener;
import net.minecraft.world.border.WorldBorder;

public interface WorldBorderListenerOnce extends IBorderListener {

    void lithium$onWorldBorderShapeChange(WorldBorder worldBorder);

    // 1.12.2 adaptation (q-0263): BorderChangeListener -> IBorderListener with the 1.12.2
    // callback names. onAreaReplaced has no 1.12.2 counterpart and stays a plain interface
    // method (WorldBorderPositionListenerMulti still forwards it).
    default void onAreaReplaced(WorldBorder border) {
        this.lithium$onWorldBorderShapeChange(border);
    }

    @Override
    default void onSizeChanged(WorldBorder border, double size) {
        this.lithium$onWorldBorderShapeChange(border);
    }

    @Override
    default void onTransitionStarted(WorldBorder border, double fromSize, double toSize, long time) {
        this.lithium$onWorldBorderShapeChange(border);
    }

    @Override
    default void onCenterChanged(WorldBorder border, double centerX, double centerZ) {
        this.lithium$onWorldBorderShapeChange(border);
    }

    @Override
    default void onWarningTimeChanged(WorldBorder border, int warningTime) {

    }

    @Override
    default void onWarningDistanceChanged(WorldBorder border, int warningBlockDistance) {

    }

    @Override
    default void onDamageAmountChanged(WorldBorder border, double damagePerBlock) {

    }

    @Override
    default void onDamageBufferChanged(WorldBorder border, double safeZoneRadius) {

    }
}
