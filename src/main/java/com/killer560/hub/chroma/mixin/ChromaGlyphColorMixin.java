package com.killer560.hub.chroma.mixin;

import com.killer560.hub.util.ChromaWave;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.network.chat.TextColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Per-glyph chroma: when a glyph's style carries a {@link ChromaWave.Spec}'s color, the font gets the color of the
 * waterfall at that glyph's own position instead.
 *
 * <p>{@code Font$PreparedTextBuilder.accept(int, Style, BakedGlyph)} reads {@code style.getColor()} once per glyph,
 * turns it into the glyph color with {@code getTextColor} (keeping the text's alpha) and derives the shadow from that,
 * while {@code x}/{@code y} still hold the glyph's own origin. GUI text is prepared there at its GUI coordinates every
 * frame, so the color animates without any component being rebuilt.
 *
 * <p>A {@code @ModifyExpressionValue} on the {@code getColor()} result, not a cancellable {@code @Inject} (a callback
 * object per glyph is an allocation storm) and not a {@code @Redirect} (it does not compose with other mods hooking the
 * same call). The non-chroma cost is one identity-map check that returns at once while no spec exists.
 */
@Mixin(targets = "net.minecraft.client.gui.Font$PreparedTextBuilder")
public abstract class ChromaGlyphColorMixin {

    @Shadow
    private float x;

    @Shadow
    private float y;

    @ModifyExpressionValue(method = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/network/chat/Style;getColor()Lnet/minecraft/network/chat/TextColor;"),
            require = 0)
    private TextColor killer560smod$chromaGlyph(TextColor color) {
        ChromaWave.Spec spec = ChromaWave.specFor(color);
        return spec == null ? color : spec.textColorAt(this.x, this.y);
    }
}
