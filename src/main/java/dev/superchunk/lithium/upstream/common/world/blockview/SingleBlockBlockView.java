package dev.superchunk.lithium.upstream.common.world.blockview;

import net.minecraft.util.math.BlockPos;
import net.minecraft.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.border.WorldBorder;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.Optional;

public record SingleBlockBlockView(IBlockState state, BlockPos blockPos) implements BlockGetter, CollisionGetter {
    public static SingleBlockBlockView of(IBlockState blockState, BlockPos blockPos) {
        return new SingleBlockBlockView(blockState, blockPos.immutable());
    }

    @Override
    public IBlockState getBlockState(BlockPos pos) {
        if (pos.equals(this.blockPos())) {
            return this.state();
        } else {
            throw SingleBlockViewException.INSTANCE;
        }
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        if (pos.equals(this.blockPos())) {
            return this.state().getFluidState();
        } else {
            throw SingleBlockViewException.INSTANCE;
        }
    }

    @Override
    public TileEntity getTileEntity(BlockPos pos) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public int getHeight() {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public int getMinBuildHeight() {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public WorldBorder getWorldBorder() {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public BlockGetter getChunkForCollisions(int chunkX, int chunkZ) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean isUnobstructed(Entity except, VoxelShape shape) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean isUnobstructed(IBlockState state, BlockPos pos, CollisionContext context) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean isUnobstructed(Entity entity) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean noCollision(Entity entity, AxisAlignedBB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public List<VoxelShape> getEntityCollisions(Entity entity, AxisAlignedBB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public Iterable<VoxelShape> getCollisions(Entity entity, AxisAlignedBB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public Iterable<VoxelShape> getBlockCollisions(Entity entity, AxisAlignedBB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public boolean collidesWithSuffocatingBlock(Entity entity, AxisAlignedBB box) {
        throw SingleBlockViewException.INSTANCE;
    }

    @Override
    public Optional<Vec3d> findFreePosition(Entity entity, VoxelShape shape, Vec3d target, double x, double y, double z) {
        throw SingleBlockViewException.INSTANCE;
    }

    public static class SingleBlockViewException extends RuntimeException {

        public static final SingleBlockViewException INSTANCE = new SingleBlockViewException();

        private SingleBlockViewException() {
            this.setStackTrace(new StackTraceElement[0]);
        }

        @Override
        public synchronized Throwable fillInStackTrace() {
            this.setStackTrace(new StackTraceElement[0]);
            return this;
        }
    }
}
