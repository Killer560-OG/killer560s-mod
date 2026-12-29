package com.killer560.hub.util.mixin;

import com.killer560.hub.util.ModelHighlightTag;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderState.class)
abstract class ModelHighlightTagMixin implements ModelHighlightTag {

    @Unique
    private long killer560smod$modelHighlight;

    @Override
    public long killer560smod$modelHighlight() {
        return killer560smod$modelHighlight;
    }

    @Override
    public void killer560smod$setModelHighlight(long tag) {
        killer560smod$modelHighlight = tag;
    }
}
