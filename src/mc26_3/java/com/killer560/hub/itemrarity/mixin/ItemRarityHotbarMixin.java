package com.killer560.hub.itemrarity.mixin;

import com.killer560.hub.itemrarity.ItemRarityFeature;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hotbar (and offhand) rarity backgrounds: HEAD of {@code Hud#extractSlot}, which runs after the hotbar sprite and
 *  before the item is drawn. The empty-stack early return is AFTER HEAD, so {@link ItemRarityFeature#drawBackground}
 *  checks {@code isEmpty()} itself.
 *  <p>One copy per Minecraft version (a {@code @Mixin} target cannot come from the compat facade); a change to one
 *  belongs in the other, since {@code defaultRequire: 0} makes a stale copy fail silently.
 */
@Mixin(Hud.class)
public abstract class ItemRarityHotbarMixin {

    @Inject(
            method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IILnet/minecraft/client/DeltaTracker;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;I)V",
            at = @At("HEAD"),
            require = 0
    )
    private void killer560smod$drawHotbarRarityBackground(GuiGraphicsExtractor graphics, int x, int y, DeltaTracker deltaTracker,
                                                          Player player, ItemStack stack, int seed, CallbackInfo ci) {
        try {
            ItemRarityFeature.drawBackground(graphics, stack, x, y, true);
        } catch (Throwable ignored) {
            // Visual-only: never break HUD rendering.
        }
    }
}
