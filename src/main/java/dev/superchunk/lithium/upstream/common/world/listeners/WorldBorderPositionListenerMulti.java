package dev.superchunk.lithium.upstream.common.world.listeners;

import net.minecraft.world.border.IBorderListener;
import net.minecraft.world.border.WorldBorder;

import java.util.WeakHashMap;

public class WorldBorderPositionListenerMulti implements IBorderListener {

    private final WeakHashMap<WorldBorderListenerOnce, Object> delegate;

    public WorldBorderPositionListenerMulti() {
        this.delegate = new WeakHashMap<>();
    }

    public void add(WorldBorderListenerOnce listener) {
        this.delegate.put(listener, null);
    }

    public void onAreaReplaced(WorldBorder border) {
        for (WorldBorderListenerOnce listener : this.delegate.keySet()) {
            listener.onAreaReplaced(border);
        }
        this.delegate.clear();
    }

    @Override
    public void onSizeChanged(WorldBorder border, double size) {
        for (WorldBorderListenerOnce listener : this.delegate.keySet()) {
            listener.onSizeChanged(border, size);
        }
        this.delegate.clear();
    }

    @Override
    public void onTransitionStarted(WorldBorder border, double fromSize, double toSize, long time) {
        for (WorldBorderListenerOnce listener : this.delegate.keySet()) {
            listener.onTransitionStarted(border, fromSize, toSize, time);
        }
        this.delegate.clear();
    }

    @Override
    public void onCenterChanged(WorldBorder border, double centerX, double centerZ) {
        for (WorldBorderListenerOnce listener : this.delegate.keySet()) {
            listener.onCenterChanged(border, centerX, centerZ);
        }
        this.delegate.clear();
    }

    @Override
    public void onWarningTimeChanged(WorldBorder border, int warningTime) {
    }

    @Override
    public void onWarningDistanceChanged(WorldBorder border, int warningBlockDistance) {
    }

    @Override
    public void onDamageAmountChanged(WorldBorder border, double damagePerBlock) {
    }

    @Override
    public void onDamageBufferChanged(WorldBorder border, double safeZoneRadius) {
    }
}
