package com.killer560.hub.thorn;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;

/**
 * Floor 4 / Master Mode 4 (Thorn) boss helpers, entry point: {@link SpiritBearTracker} (counter, drawn by {@link #HUD}),
 * {@link ThornEspFeature} and {@link StunSpotWaypoints}. "In the Thorn fight" is floor F4/M4 plus either
 * {@link LiveMapFeature#isInBoss} or a {@code [BOSS] Thorn:} chat line seen this run.
 */
public final class ThornFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-thorn");
    private static final Pattern THORN_BOSS_LINE = Pattern.compile("^\\[BOSS] Thorn: ");

    private static boolean thornChatSeen = false;
    private static boolean lastActive = false;
    private static Object lastLevel = null;

    public static final HudElement HUD = new SpiritBearHud();

    private ThornFeature() {
    }

    public static void register() {
        ThornConfig.getInstance();
        ThornEspRenderer.init();
        // ChatObserver, not Fabric CHAT/GAME, so a line another mod canceled and re-added still arrives.
        ChatObserver.subscribe(ThornFeature::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ThornFeature.tick", ThornFeature::tick));
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("ThornTriggerbot.tick", ThornTriggerbot::tick));
        }
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            if (!SkyblockGate.allows()) return;
            ThornEspFeature.SAFE.draw(context, ThornEspFeature.seesThroughWalls(), c -> ThornEspFeature.render(c, false),
                    c -> ThornEspFeature.render(c, true));
            StunSpotWaypoints.render(context);
        });
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath("killer560smod", "thorn_" + HUD.id()),
                (graphics, deltaTracker) -> drawHudInGame(graphics));
        LOGGER.debug("[Thorn] Registered (all features default OFF)");
    }

    /** "F4" / "M4" from the sidebar, else null. */
    public static String thornFloor() {
        String floor = DungeonState.getFloor();
        return "F4".equals(floor) || "M4".equals(floor) ? floor : null;
    }

    public static boolean isMasterMode() { return "M4".equals(thornFloor()); }

    /** True while in the F4/M4 boss room. */
    public static boolean inThornBoss() {
        return DungeonState.isInDungeon() && thornFloor() != null && (thornChatSeen || DungeonModel.isInBoss());
    }

    private static void onChat(Component message) {
        if (thornFloor() == null || thornChatSeen) return;
        if (THORN_BOSS_LINE.matcher(ChatObserver.strip(message)).find()) {
            thornChatSeen = true;
        }
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            thornChatSeen = false;
            SpiritBearTracker.reset("world changed");
            ThornEspFeature.reset();
        }
        if (thornFloor() == null) {
            thornChatSeen = false;
        }
        boolean active = client.level != null && client.player != null && inThornBoss();
        if (active != lastActive) {
            lastActive = active;
            if (!active) {
                SpiritBearTracker.reset("left Thorn fight");
                ThornEspFeature.reset();
            }
        }
        if (!active) return;
        ThornConfig cfg = ThornConfig.getInstance();
        // Runs only while the HUD or chat reads it; turning one back on mid-fight re-baselines on the first tick.
        if (cfg.isBearHudEnabled() || cfg.isOverkillChatEnabled() || cfg.isOverkillToPartyEnabled()) {
            SpiritBearTracker.tick(client);
        } else {
            SpiritBearTracker.reset("counter turned off");
        }
        ThornEspFeature.tick(client);
    }

    private static void drawHudInGame(GuiGraphicsExtractor graphics) {
        Minecraft client = Minecraft.getInstance();
        // menuOpen(), not "screen != null": chat must not hide this, the HUD editor still does.
        if (client.player == null || HudVisibility.menuOpen() || McCompat.hudHidden(client) || !SkyblockGate.allows()
                || !HUD.isEnabledInSettings()) {
            return;
        }
        HudElementRegistry.drawAt(graphics, HUD);
    }

    /** Bear counter line plus an optional overkill line. */
    private static final class SpiritBearHud extends BasicHud {
        SpiritBearHud() {
            super("thorn_spirit_bear", "Spirit Bear Counter", 10, 140);
        }

        /** The lines drawn right now ({line1, line2-or-null}), or null; render() and the box both read this. */
        private static String[] lines() {
            Minecraft client = Minecraft.getInstance();
            ThornConfig cfg = ThornConfig.getInstance();
            if (McCompat.screen(client) instanceof HudEditorScreen) return new String[]{"§6Bear: §d17/25", "§6Overkill: §e3"};
            if (!cfg.isBearHudEnabled() || !inThornBoss()) return null;
            return new String[]{"§6Bear: " + SpiritBearTracker.stateText(),
                    cfg.isShowOverkill() ? SpiritBearTracker.overkillText() : null};
        }

        @Override
        public int width() {
            String[] l = lines();
            return l == null ? 20 : com.killer560.hub.hud.HudText.width(l);
        }

        @Override
        public int height() {
            String[] l = lines();
            return l != null && l[1] != null ? 11 + com.killer560.hub.hud.HudText.ROW : com.killer560.hub.hud.HudText.ROW;
        }

        @Override
        public boolean isEnabledInSettings() {
            return ThornConfig.getInstance().isBearHudEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            Minecraft client = Minecraft.getInstance();
            String[] l = lines();
            if (l == null) return;
            String line1 = l[0];
            String line2 = l[1];
            HudSeen.markDrawn(id());
            graphics.text(client.font, line1, x, y, 0xFFFFFFFF, true);
            if (line2 != null) {
                graphics.text(client.font, line2, x, y + 11, 0xFFFFFFFF, true);
            }
        }
    }
}
