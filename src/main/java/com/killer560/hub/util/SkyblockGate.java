package com.killer560.hub.util;

import com.killer560.hub.util.FeatureGuard;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;

/**
 * "Skyblock Only": a toggle that stops the mod working outside Skyblock or P3 Sim without turning anything off.
 * <p>
 * Features AND their master "enabled" getters with {@link #allows()}; their saved settings are never touched. While
 * the toggle is on, {@link #allows()} is false anywhere that isn't Hypixel Skyblock (sidebar title contains
 * "SKYBLOCK") or p3sim.net. The sidebar briefly disappears on every world switch, so the last verdict is held for
 * up to {@link #NO_SIDEBAR_HOLD_MS} while no sidebar is shown. The mod's own screens always see the real values
 * so the settings menu keeps showing what is actually turned on.
 */
public final class SkyblockGate {

    private static final Logger LOGGER = ModLog.get("killer560smod-skyblockgate");
    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-skyblockonly.json");
    private static final long NO_SIDEBAR_HOLD_MS = 10_000L;

    // volatile: allows()/isEnabled() are also read off the client thread (integrated-server block-shape mixins).
    private static volatile boolean enabled = false;
    private static volatile boolean loaded = false;
    private static volatile boolean onSkyblock = false;
    private static volatile boolean otherGame = false;
    private static long noSidebarSinceMs = 0L;
    /** The sidebar title last read, and whether it said SKYBLOCK (client thread only). */
    private static net.minecraft.network.chat.Component lastTitle;
    private static net.minecraft.locale.Language lastTitleLanguage;
    private static boolean lastTitleSkyblock;

    private SkyblockGate() {
    }

    public static void register() {
        load();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("SkyblockGate", client -> {
            try {
                update(client);
            } catch (RuntimeException e) {
                LOGGER.warn("[SkyblockGate] Detection failed: {}", e.toString());
            }
        }));
    }

    /** @return false only when "Skyblock Only" is on and you're somewhere other than Skyblock / p3sim. */
    public static boolean allows() {
        if (!isEnabled() || onSkyblock || com.killer560.hub.killswitch.KillSwitch.looking()) return true;
        Minecraft client = Minecraft.getInstance();
        // The mod's own screens show the real saved values. Read once: some gated getters run off the render thread,
        // where the screen can go null between two reads.
        net.minecraft.client.gui.screens.Screen screen = client == null ? null : McCompat.screen(client);
        return screen != null && screen.getClass().getName().startsWith("com.killer560.hub.");
    }

    /** A feature command's check: true (and a message) when Skyblock Only blocks it here. */
    public static boolean blocksCommand() {
        if (allows()) return false;
        com.killer560.hub.notify.ModOverlayMessage.show("§c[Skyblock Only] Mods are paused outside Skyblock / p3sim.", 3000);
        return true;
    }

    public static boolean isOnSkyblock() { return onSkyblock; }

    /** The sidebar is another game's: what is logged to diagnose Skyblock's rules would only fill the log there. */
    public static boolean inOtherGame() { return otherGame; }

    private static void update(Minecraft client) {
        if (client.level == null || client.player == null) {
            holdOrExpire();
        } else if (isP3Sim(client)) {
            onSkyblock = true;
            otherGame = false;
            noSidebarSinceMs = 0L;
        } else {
            Objective sidebar = client.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
            if (sidebar == null) {
                holdOrExpire();
            } else {
                // The title component is replaced, never edited, when the server changes it: read it only then.
                net.minecraft.network.chat.Component name = sidebar.getDisplayName();
                if (name != lastTitle || net.minecraft.locale.Language.getInstance() != lastTitleLanguage) {
                    String title = ChatFormatting.stripFormatting(name.getString());
                    lastTitleSkyblock = title != null && title.toUpperCase(Locale.ROOT).replace(" ", "").contains("SKYBLOCK");
                    lastTitle = name;
                    lastTitleLanguage = net.minecraft.locale.Language.getInstance();
                }
                onSkyblock = lastTitleSkyblock;
                otherGame = !lastTitleSkyblock;
                noSidebarSinceMs = 0L;
            }
        }
    }

    private static void holdOrExpire() {
        long now = System.currentTimeMillis();
        if (noSidebarSinceMs == 0L) {
            noSidebarSinceMs = now;
        } else if (now - noSidebarSinceMs > NO_SIDEBAR_HOLD_MS) {
            onSkyblock = false;
            otherGame = false;
        }
    }

    private static boolean isP3Sim(Minecraft client) {
        ServerData server = client.getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("p3sim");
    }

    public static boolean isEnabled() {
        if (!loaded) {
            load();
        }
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        save();
    }

    private static synchronized void load() {
        if (loaded) return;
        // "loaded" is only published after "enabled" holds the file's value. Starts from the default (off) every time,
        // so a reload of a missing or unreadable file goes back to the default.
        boolean value = false;
        try {
            if (Files.exists(CONFIG_PATH)) {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                value = obj.has("enabled") && obj.get("enabled").getAsBoolean();
            }
        } catch (Exception e) {
            LOGGER.warn("[SkyblockGate] Couldn't read {}: {}", CONFIG_PATH.getFileName(), e.toString());
        } finally {
            enabled = value;
            loaded = true;
        }
    }

    /** Re-reads the file (used after a settings profile is applied). */
    public static synchronized void reload() {
        loaded = false;
        load();
    }

    private static void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        ConfigJson.write(CONFIG_PATH, obj);
    }
}
