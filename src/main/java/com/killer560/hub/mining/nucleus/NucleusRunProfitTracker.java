package com.killer560.hub.mining.nucleus;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.FeatureGuard;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.mining.profit.MiningItemPricer;
import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.rngmeter.RngItemNames;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Crystal Nucleus Run Profit tracker. The clock runs only while {@link IslandDetector#graphIsland()} is
 * {@code CRYSTAL_HOLLOWS}. One run is Hypixel's loot block (a {@code CRYSTAL NUCLEUS LOOT BUNDLE} line, "item xN" lines,
 * a row of {@code ▬}), matched on color-stripped text. Pricing is best-effort: an unparsed or unpriced
 * ({@link MiningItemPricer}) line is skipped, so {@link #getRunsCompleted()} is exact and {@link #getTotalValueCoins()}
 * a lower bound; powder lines are excluded.
 */
public final class NucleusRunProfitTracker {

    private static final Logger LOGGER = ModLog.get("killer560smod-nucleus-profit");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DATA_PATH =
            ModPaths.config("killer560smod-nucleus-profit.json");

    // Whole-line, anchored: the server's lines are only whitespace plus the text, so a player's chat line (always
    // prefixed) can neither open nor close a loot block and bump the persisted run count.
    private static final Pattern LOOT_START = Pattern.compile("^\\s{0,64}CRYSTAL NUCLEUS LOOT BUNDLE\\s{0,64}$");
    private static final Pattern LOOT_END = Pattern.compile("^\\s{0,64}▬{20,128}\\s{0,64}$");
    private static final Pattern COUNT_PREFIX = Pattern.compile("^(\\d{1,6})x\\s+(.+)$");
    private static final Pattern COUNT_SUFFIX = Pattern.compile("^(.+?)\\s+x(\\d{1,6})$");

    private static boolean loaded = false;
    private static boolean inLootBlock = false;
    private static long lastTickAtMs = 0L;

    // Persisted running totals.
    private static long activeMs;
    private static long runsCompleted;
    private static double totalValueCoins;

    private NucleusRunProfitTracker() {
    }

    public static void register() {
        ChatObserver.subscribe(NucleusRunProfitTracker::onChat);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("NucleusRunProfitTracker", client -> {
            try {
                tickClock();
            } catch (Exception e) {
                LOGGER.error("Nucleus run profit clock tick failed", e);
            }
        }));
    }

    private static void tickClock() {
        ensureLoaded();
        NucleusRunProfitConfig cfg = NucleusRunProfitConfig.getInstance();
        boolean active = cfg.isEnabled() && "CRYSTAL_HOLLOWS".equals(IslandDetector.graphIsland());
        long now = System.currentTimeMillis();
        if (active && lastTickAtMs != 0L) {
            long gap = now - lastTickAtMs;
            if (gap > 0 && gap <= 2_000L) {
                activeMs += gap;
            }
        }
        lastTickAtMs = now;
    }

    private static void onChat(Component message) {
        try {
            if (!NucleusRunProfitConfig.getInstance().isEnabled()
                    || !"CRYSTAL_HOLLOWS".equals(IslandDetector.graphIsland())) {
                return;
            }
            String raw = message.getString();
            String plain = ChatFormatting.stripFormatting(raw);
            if (plain == null) {
                return;
            }
            if (!inLootBlock) {
                if (LOOT_START.matcher(plain).matches()) {
                    inLootBlock = true;
                }
                return;
            }
            if (LOOT_END.matcher(plain).matches()) {
                inLootBlock = false;
                ensureLoaded();
                runsCompleted++;
                save();
                return;
            }
            parseLootLine(plain);
        } catch (Exception e) {
            LOGGER.error("Nucleus run profit chat handling failed", e);
        }
    }

    private static void parseLootLine(String plain) {
        if (!plain.startsWith("    ")) {
            return;
        }
        String line = plain.substring(4).trim();
        if (line.isEmpty() || line.contains(" Powder")) {
            return;
        }
        int count = 1;
        String name = line;
        Matcher prefix = COUNT_PREFIX.matcher(line);
        Matcher suffix = COUNT_SUFFIX.matcher(line);
        if (prefix.matches()) {
            count = Integer.parseInt(prefix.group(1));
            name = prefix.group(2).trim();
        } else if (suffix.matches()) {
            name = suffix.group(1).trim();
            count = Integer.parseInt(suffix.group(2));
        }
        if (name.isBlank()) {
            return;
        }
        String id = RngItemNames.BY_NAME.getOrDefault(name, toIdToken(name));
        Double unitPrice = MiningItemPricer.priceOf(id);
        if (unitPrice == null) {
            return;
        }
        ensureLoaded();
        totalValueCoins += unitPrice * count;
        save();
    }

    private static String toIdToken(String name) {
        return name.toUpperCase(Locale.US).replace("'", "").replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    // ---- Accessors for NucleusRunProfitTab

    public static long getRunsCompleted() {
        ensureLoaded();
        return runsCompleted;
    }

    public static double getTotalValueCoins() {
        ensureLoaded();
        return totalValueCoins;
    }

    public static long getActiveMs() {
        ensureLoaded();
        return activeMs;
    }

    public static double getCoinsPerRun() {
        ensureLoaded();
        return runsCompleted <= 0 ? 0.0 : totalValueCoins / runsCompleted;
    }

    public static double getCoinsPerHour() {
        ensureLoaded();
        return activeMs <= 0 ? 0.0 : totalValueCoins / (activeMs / 3_600_000.0);
    }

    public static void reset() {
        ensureLoaded();
        activeMs = 0;
        runsCompleted = 0;
        totalValueCoins = 0;
        inLootBlock = false;
        save();
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!Files.exists(DATA_PATH)) {
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(DATA_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            activeMs = root.has("activeMs") ? root.get("activeMs").getAsLong() : 0L;
            runsCompleted = root.has("runsCompleted") ? root.get("runsCompleted").getAsLong() : 0L;
            totalValueCoins = root.has("totalValueCoins") ? root.get("totalValueCoins").getAsDouble() : 0.0;
        } catch (Exception e) {
            LOGGER.warn("Couldn't read {} - starting fresh totals", DATA_PATH, e);
        }
    }

    private static void save() {
        try {
            JsonObject root = new JsonObject();
            root.addProperty("activeMs", activeMs);
            root.addProperty("runsCompleted", runsCompleted);
            root.addProperty("totalValueCoins", totalValueCoins);
            com.killer560.hub.shared.SharedWriter.writeFile(DATA_PATH, GSON.toJson(root));
        } catch (Exception e) {
            LOGGER.warn("Couldn't save {}", DATA_PATH, e);
        }
    }
}
