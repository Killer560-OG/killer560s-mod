package com.killer560.hub.dungeonalerts;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import com.killer560.hub.compat.McCompat;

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
        // Rare Room Alert, Room Alerts, and the secret detections (a dummy lever is told by its room).
        LiveMapFeature.addScanConsumer("DungeonAlerts", () -> DungeonAlertsConfig.getInstance().rareRoomAlert
                || DungeonAlertsConfig.getInstance().roomAlertsOn() || SecretSound.detecting());
        ShadowAssassinAlert.register();
        SecretSound.register();
        TerracottaTimer.register();
        if (com.killer560.hub.modules.Modules.installed("springboots")) {
            SpringBootsOverlay.register();
        }
        ClassColors.register();
        RoomAlerts.register();
        SecretClicked.register();
        LiveMapFeature.addScanConsumer("StackAlert", () -> DungeonAlertsConfig.getInstance().stackAlert);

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
                StackAlert.onWorldChange();
                WitherKingAlerts.onWorldChange();
            }
            LowHealthAlert.tick(client);
            KeySpawnAlert.tick(client);
            RareRoomAlert.tick();
            RareDropAlert.tick(client);
            StackAlert.tick(client);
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
            case WitherKingAlerts.KEY -> c.dimensionalSlashSound;
            case StackAlert.KEY -> c.stackSound;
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

    public static void showTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        com.killer560.hub.util.Alerts.showTitle(title, subtitle, fadeIn, stay, fadeOut);
    }

    static void showTitle(Component title, Component subtitle, int fadeIn, int stay, int fadeOut) {
        com.killer560.hub.util.Alerts.showTitle(title, subtitle, fadeIn, stay, fadeOut);
    }

    public static void playSound(SoundEvent sound, float volume, float pitch) {
        com.killer560.hub.util.Alerts.playSound(sound, volume, pitch);
    }

    /** For the testkit: sounds requested through {@link #playSound} since the client started. */
    public static int soundsPlayed() {
        return com.killer560.hub.util.Alerts.soundsPlayed();
    }

    static void renderWorldText(LevelRenderContext context, String text, double x, double y, double z, float scale) {
        renderWorldText(context, Component.literal(text), x, y, z, scale);
    }

    public static void renderWorldText(LevelRenderContext context, Component text, double x, double y, double z, float scale) {
        com.killer560.hub.util.Alerts.renderWorldText(context, text, x, y, z, scale);
    }
}
