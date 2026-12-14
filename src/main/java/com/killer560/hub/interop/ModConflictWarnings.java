package com.killer560.hub.interop;

import com.killer560.hub.util.FeatureGuard;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.partyfinder.PartyFinderOverlayConfig;
import com.killer560.hub.terminals.TerminalSolverConfig;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One chat warning per game session when another installed mod is doing the same job as one of ours and
 * will override it. Checked once, a few seconds after the first join to Hypixel or p3sim, so it lands after
 * the join spam instead of inside it. Reads the other mods' own config files; never writes them.
 * <ul>
 * <li>Skyblocker's terminal solver drawing over ours.</li>
 * <li>Devonian's Party Finder Overview rewriting the party items' lore every tick, which replaces our style
 *     and leaves our parser nothing it recognizes. {@link com.killer560.hub.partyfinder.PartyFinderOverlay}
 *     also checks {@link DetectedMods#isDevonianPartyFinderOverviewOn()} live and flags it in the tooltip
 *     every time the menu opens.</li>
 * </ul>
 */
public final class ModConflictWarnings {

    private static final int DELAY_TICKS = 100;
    private static boolean checked = false;
    private static int countdown = -1;

    private ModConflictWarnings() {
    }

    public static void register() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (!checked) {
                countdown = DELAY_TICKS;
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ModConflictWarnings.tick", ModConflictWarnings::tick));
    }

    private static void tick(Minecraft client) {
        if (checked || countdown < 0 || --countdown > 0) {
            return;
        }
        countdown = -1;
        // CheatUtils lives in lib-movement, which a custom jar may leave out.
        boolean onServer = com.killer560.hub.modules.Modules.installed("lib-movement")
                ? CheatUtils.isOnDungeonServer(client) : com.killer560.hub.util.SkyblockGate.isOnSkyblock();
        if (client.player == null || !onServer) {
            return;
        }
        checked = true;
        try {
            if (DetectedMods.isLoaded(DetectedMods.SKYBLOCKER) && com.killer560.hub.modules.Modules.installed("terminals") && TerminalSolverConfig.getInstance().isEnabled()
                    && skyblockerTerminalSolverOn()) {
                ModChat.send("Conflicts", Component.literal(
                        "§eSkyblocker's terminal solver is also on and will draw over ours. Turn one of them off."));
            }
            if (com.killer560.hub.modules.Modules.installed("dungeonqueue")
                    && PartyFinderOverlayConfig.getInstance().isEnabled() && PartyFinderOverlayConfig.getInstance().isTooltip()
                    && DetectedMods.isDevonianPartyFinderOverviewOn()) {
                ModChat.send("Conflicts", Component.literal(
                        "§eDevonian's Party Finder Overview is on and replaces our Dungeon Queue style. Turn one of them off."));
            }
        } catch (RuntimeException ignored) {
            // A warning must never break joining.
        }
    }

    private static boolean skyblockerTerminalSolverOn() {
        JsonObject root = readJson(FabricLoader.getInstance().getConfigDir().resolve("skyblocker.json"));
        JsonObject terminals = child(child(root, "dungeons"), "terminals");
        if (terminals == null) {
            return false;
        }
        for (String key : new String[]{"solveColor", "solveSameColor", "solveOrder", "solveStartsWith"}) {
            if (bool(terminals, key)) {
                return true;
            }
        }
        return false;
    }

    private static JsonObject readJson(Path path) {
        try {
            if (!Files.exists(path)) {
                return null;
            }
            JsonElement e = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonObject child(JsonObject obj, String key) {
        return obj == null || !obj.has(key) || !obj.get(key).isJsonObject() ? null : obj.getAsJsonObject(key);
    }

    private static boolean bool(JsonObject obj, String key) {
        try {
            return obj != null && obj.has(key) && obj.get(key).getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
