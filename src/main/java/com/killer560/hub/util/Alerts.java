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
    private static long titleUntilMs;
    private static long priorityUntilMs;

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
        titleShown(fadeIn + stay);
    }

    /** A title another mod title for the same event gives way to ({@link #priorityTitleUp}). */
    public static void showPriorityTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        showTitle(title, subtitle, fadeIn, stay, fadeOut);
        priorityUntilMs = titleUntilMs;
    }

    public static boolean priorityTitleUp() {
        return System.currentTimeMillis() < priorityUntilMs;
    }

    /** A mod title went up for {@code ticks}: until then {@link #keepsTitle} guards it. */
    public static void titleShown(int ticks) {
        titleUntilMs = System.currentTimeMillis() + ticks * 50L;
    }

    /**
     * From the title hook. Hypixel sends a completion as chat and then an EMPTY title carrying a subtitle; that empty
     * title would wipe a mod title the chat line just raised, so it is dropped while one is up (the subtitle still lands).
     */
    public static boolean keepsTitle(Component text, boolean subtitle) {
        return !subtitle && text != null && System.currentTimeMillis() < titleUntilMs && text.getString().isEmpty();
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
