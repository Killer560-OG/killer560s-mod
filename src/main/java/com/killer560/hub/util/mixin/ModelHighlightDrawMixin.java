package com.killer560.hub.util.mixin;

import com.killer560.hub.util.ModelHighlightTag;
import com.killer560.hub.util.ModelHighlights;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Runs a tagged entity's model a second time into the ESP fill or hull type ({@link ModelHighlights}), right after vanilla
 * built it with the same pose and animation. {@code prepareModel} and {@code Model.renderToBuffer} have the same descriptors
 * on 26.3 and 26.2 (javap), so one copy serves both. Outline (glow) submits are skipped.
 */
@Mixin(ModelFeatureRenderer.class)
abstract class ModelHighlightDrawMixin extends RenderTypeFeatureRenderer<ModelFeatureRenderer.Submit<?>> {

    @WrapOperation(method = "prepareModel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/Model;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void killer560smod$modelHighlight(Model<?> model, PoseStack poseStack, VertexConsumer buffer, int light, int overlay,
                                              int tint, Operation<Void> original,
                                              @Local(argsOnly = true) ModelFeatureRenderer.Submit<?> submit) {
        original.call(model, poseStack, buffer, light, overlay, tint);
        long tag = submit.state() instanceof ModelHighlightTag t ? t.killer560smod$modelHighlight() : 0L;
        if (tag == 0L || submit.renderType().isOutline()) return;
        if (ModelHighlights.fills(tag)) {
            model.renderToBuffer(poseStack, ModelHighlights.hull(getVertexBuilder(ModelHighlights.fillType(tag)), tag, false),
                    light, overlay, -1);
        }
        if (ModelHighlights.outlines(tag)) {
            model.renderToBuffer(poseStack, ModelHighlights.hull(getVertexBuilder(com.killer560.hub.util.EspTypes.HULL), tag, true),
                    light, overlay, -1);
        }
    }
}
