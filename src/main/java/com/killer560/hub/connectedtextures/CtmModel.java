package com.killer560.hub.connectedtextures;

import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Predicate;

/** A connectable block's model: the wrapped one untouched while the switch is off. */
final class CtmModel extends WrapperBlockStateModel {

    final ConnectedTextures.Rule rule;

    CtmModel(BlockStateModel wrapped, ConnectedTextures.Rule rule) {
        super(wrapped);
        this.rule = rule;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                          Predicate<Direction> cullTest) {
        if (ConnectedTexturesConfig.on) {
            ConnectedTextures.emit(this, emitter, level, pos, state, random, cullTest);
        } else {
            super.emitQuads(emitter, level, pos, state, random, cullTest);
        }
    }

    void emitPlain(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                   Predicate<Direction> cullTest) {
        super.emitQuads(emitter, level, pos, state, random, cullTest);
    }

    /** Connected geometry depends on the neighbors, so a renderer may not reuse it by state alone. */
    @Override
    public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return ConnectedTexturesConfig.on ? null : super.createGeometryKey(level, pos, state, random);
    }
}
