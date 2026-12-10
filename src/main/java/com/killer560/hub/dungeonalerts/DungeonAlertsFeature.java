package com.killer560.hub.dungeonalerts;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.secrets.DungeonState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McRender;

/**
 * Entry point + shared helpers for the Dungeon Alerts pack. {@link #register()} wires every sub-feature and the world-render
 * pass; the pack's {@link HudElement}s are drawn through Fabric's HUD element API and also registered in this mod's
 * {@link HudElementRegistry} (see {@link #hudElements()}) so the HUD editor can move/scale them.
 */
public final class DungeonAlertsFeature {

    static final Logger LOGGER = ModLog.get("killer560smod-dungeonalerts");
    private static Object lastLevel = null;

    private DungeonAlertsFeature() {
    }

    public static void register() {
        DungeonAlertsConfig.getInstance();
        ShadowAssassinAlert.register();
        SecretSound.register();
        TerracottaTimer.register();
        if (com.killer560.hub.modules.Modules.installed("springboots")) {
            SpringBootsOverlay.register();
        }
        ClassColors.register();
        RoomAlerts.register();
        SecretClicked.register();

        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("DungeonAlertsFeature", client -> {
            if (client.level != lastLevel) {
                lastLevel = client.level;
                TerracottaTimer.onWorldChange();
                if (com.killer560.hub.modules.Modules.installed("springboots")) {
                    SpringBootsOverlay.reset();
                }
                ClassColors.onWorldChange();
                RoomAlerts.onWorldChange();
                LowHealthAlert.onWorldChange();
                SecretClicked.onWorldChange();
                SecretSound.onWorldChange();
                KeySpawnAlert.onWorldChange();
                RareRoomAlert.onWorldChange();
                RareDropAlert.onWorldChange();
                DuplicateClassAlert.onWorldChange();
                WitherKingAlerts.onWorldChange();
            }
            LowHealthAlert.tick(client);
            KeySpawnAlert.tick(client);
            RareRoomAlert.tick();
            RareDropAlert.tick(client);
            WitherKingAlerts.tick(client);
            SecretSound.tick(client);
        }));
        LevelRenderEvents.COLLECT_SUBMITS.register(DungeonAlertsFeature::onWorldRender);

        for (HudElement element : hudElements()) {
            net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                    Identifier.fromNamespaceAndPath("killer560smod", "dungeonalerts_" + element.id()),
                    (graphics, deltaTracker) -> drawInGame(graphics, element));
        }
        LOGGER.debug("[DungeonAlerts] Registered (all features default OFF)");
    }

    /** The lead registers these into {@link HudElementRegistry} (one call each). Same instances are looked
     *  up by id when drawing in-game, so positions come from the HUD editor. */
    public static List<HudElement> hudElements() {
        return com.killer560.hub.modules.Modules.installed("springboots")
                ? List.of(SpringBootsOverlay.HUD, RoomAlerts.HUD, BreakerChargesHud.HUD)
                : List.of(RoomAlerts.HUD, BreakerChargesHud.HUD);
    }

    private static void drawInGame(GuiGraphicsExtractor graphics, HudElement element) {
        Minecraft client = Minecraft.getInstance();
        // menuOpen(), not "screen != null": chat must not hide these, the HUD editor still does.
        if (client.player == null || HudVisibility.menuOpen() || McCompat.hudHidden(client) || !com.killer560.hub.util.SkyblockGate.allows()
                || !element.isEnabledInSettings()) {
            // Off: its render draws nothing, so do not resolve its position and pose every frame either.
            return;
        }
        // Position/scale come from HudConfig by id, so this works even before the element is in the editor list.
        HudElementRegistry.drawAt(graphics, element);
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!com.killer560.hub.util.SkyblockGate.allows()) {
            return;
        }
        TerracottaTimer.onWorldRender(context);
        if (com.killer560.hub.modules.Modules.installed("springboots")) {
            SpringBootsOverlay.onWorldRender(context);
        }
        ClassColors.onWorldRender(context);
        SecretClicked.onWorldRender(context);
        WitherKingAlerts.onWorldRender(context);
    }

    private static final java.util.Map<String, String> LAST_ALERT = new java.util.HashMap<>();
    private static final java.util.Map<String, Integer> ALERT_COUNT = new java.util.HashMap<>();

    /** A title and a sound for one alert, remembered per key (a handful of fixed keys) for the testkit. */
    static void alert(String key, String title, String subtitle) {
        LAST_ALERT.put(key, title);
        ALERT_COUNT.merge(key, 1, Integer::sum);
        showTitle(title, subtitle, 0, 30, 5);
        if (soundOn(key)) {
            playSound(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.5f);
        }
    }

    /** The sound switch behind an {@link #alert} key. */
    static boolean soundOn(String key) {
        DungeonAlertsConfig c = DungeonAlertsConfig.getInstance();
        return switch (key) {
            case RareRoomAlert.KEY -> c.rareRoomSound;
            case RareDropAlert.KEY -> c.rareDropSound;
            case DuplicateClassAlert.KEY -> c.duplicateClassSound;
            case WitherKingAlerts.KEY -> c.dimensionalSlashSound;
            default -> true;
        };
    }

    /** For the testkit: alerts shown for a key since the client started, and the last one's title. */
    public static int alertCount(String key) {
        return ALERT_COUNT.getOrDefault(key, 0);
    }

    public static String lastAlert(String key) {
        return LAST_ALERT.get(key);
    }

    static boolean isEditorOpen() {
        return McCompat.screen(Minecraft.getInstance()) instanceof HudEditorScreen;
    }

    /** @return floor number 0-7 from the sidebar floor string ("F6" -> 6, "E" -> 0), or -1 outside a run. */
    static int floorNumber() {
        String floor = DungeonState.getFloor();
        if (floor == null || floor.isEmpty()) {
            return -1;
        }
        char last = floor.charAt(floor.length() - 1);
        return Character.isDigit(last) ? last - '0' : 0;
    }

    static boolean isMasterMode() {
        String floor = DungeonState.getFloor();
        return floor != null && floor.startsWith("M");
    }

    static boolean inBoss() {
        return LiveMapFeature.isInBoss();
    }

    /** Vanilla title/subtitle with explicit fade/stay/fade ticks. */
    public static void showTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        showTitle(Component.literal(title), Component.literal(subtitle), fadeIn, stay, fadeOut);
    }

    static void showTitle(Component title, Component subtitle, int fadeIn, int stay, int fadeOut) {
        Minecraft client = Minecraft.getInstance();
        McCompat.setTimes(client, fadeIn, stay, fadeOut);
        McCompat.setTitle(client, title);
        McCompat.setSubtitle(client, subtitle);
    }

    /** Local UI sound, same call the {@code playSoundAtPlayer} / Essential's {@code USound.playSoundStatic} make. */
    public static void playSound(SoundEvent sound, float volume, float pitch) {
        soundsPlayed++;
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume)));
    }

    private static volatile int soundsPlayed;

    /** For the testkit: sounds requested through {@link #playSound} since the client started. */
    public static int soundsPlayed() {
        return soundsPlayed;
    }

    /** Billboarded, see-through world text - same transform BloodCampFeature.renderTimerText uses (proven on
     *  26.1.2). Legacy section-sign color codes in {@code text} are honored by the font. */
    static void renderWorldText(LevelRenderContext context, String text, double x, double y, double z, float scale) {
        renderWorldText(context, Component.literal(text), x, y, z, scale);
    }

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
