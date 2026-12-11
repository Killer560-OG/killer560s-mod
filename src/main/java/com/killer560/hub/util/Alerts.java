package com.killer560.hub.util;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McRender;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.phys.Vec3;

/** The title, UI sound and world text any feature's alert uses. */
public final class Alerts {

    private static volatile int soundsPlayed;

    private Alerts() {
    }

    /** Vanilla title/subtitle with explicit fade/stay/fade ticks. */
    public static void showTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        showTitle(Component.literal(title), Component.literal(subtitle), fadeIn, stay, fadeOut);
    }

    public static void showTitle(Component title, Component subtitle, int fadeIn, int stay, int fadeOut) {
        Minecraft client = Minecraft.getInstance();
        McCompat.setTimes(client, fadeIn, stay, fadeOut);
        McCompat.setTitle(client, title);
        McCompat.setSubtitle(client, subtitle);
    }

    /** Local UI sound. */
    public static void playSound(SoundEvent sound, float volume, float pitch) {
        soundsPlayed++;
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume)));
    }

    /** For the testkit: sounds requested through {@link #playSound} since the client started. */
    public static int soundsPlayed() {
        return soundsPlayed;
    }

    /** Billboarded, see-through world text. Section-sign color codes in {@code text} are honored by the font. */
    public static void renderWorldText(LevelRenderContext context, Component text, double x, double y, double z, float scale) {
        Minecraft client = Minecraft.getInstance();
        Font font = client.font;
        Vec3 cam = McRender.cameraPos(context);
        PoseStack poseStack = context.poseStack();
        poseStack.pushPose();
        poseStack.translate(x - cam.x, y - cam.y, z - cam.z);
        com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(context));
        float s = 0.025f * scale;
        poseStack.scale(s, -s, s);
        float width = McRender.textWidth(font, text);
        int background = (int) (0.25f * 255f) << 24;
        McRender.drawText(context, font, text, -width / 2f, -font.lineHeight / 2f, 0xFFFFFFFF, false, poseStack, Font.DisplayMode.SEE_THROUGH, background, 0xF000F0);
        poseStack.popPose();
    }
}
