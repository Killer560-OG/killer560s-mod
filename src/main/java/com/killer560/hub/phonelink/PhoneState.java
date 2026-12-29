package com.killer560.hub.phonelink;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.auction.AuctionHouseApi;
import com.killer560.hub.auction.AuctionListing;
import com.killer560.hub.auction.BazaarOrderParser;
import com.killer560.hub.auction.BazaarOrders;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.runsummary.RunHistoryStore;
import com.killer560.hub.runsummary.RunRecord;
import com.killer560.hub.scoreboard.ScoreboardData;
import com.killer560.hub.scoreboard.ScoreboardPattern;
import com.killer560.hub.scorecalc.ScoreCalculatorFeature;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** What the phone sees, read only while one is watching. Never an address, a path, a token or another player's name. */
final class PhoneState {

    /** All that is sent of a game the phone is not looking at. */
    static final Set<String> BRIEF = Set.of("game", "base", "can", "where", "autos", "held");
    private static final int MAX_ORDERS = 28, MAX_AUCTIONS = 30;

    private static JsonObject purse;
    private static long runStartedAt;
    private static long auctionScan = -1;
    private static UUID auctionsOf;
    private static JsonElement auctions = JsonNull.INSTANCE;
    private static JsonArray warps;
    private static String instance;

    private PhoneState() {
    }

    /** Client thread: only values already in memory. */
    static JsonObject collect(Minecraft mc) {
        JsonObject s = new JsonObject();
        // First: the phone takes this line for this game only once the game has said so itself.
        JsonObject game = new JsonObject();
        game.addProperty("id", PhoneApp.GAME);
        game.addProperty("inst", instance());
        game.addProperty("pc", PhoneStore.pcId());
        s.add("game", game);
        JsonObject base = new JsonObject();
        base.addProperty("v", 1);
        base.addProperty("mod", FabricLoader.getInstance().getModContainer("killer560smod").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse(""));
        base.addProperty("mc", SharedConstants.getCurrentVersion().name());
        base.addProperty("build", BuildVariant.CHEAT_FEATURES_ENABLED ? "cheat" : "legit");
        base.addProperty("ign", mc.getUser() == null ? null : mc.getUser().getName());
        s.add("base", base);
        s.add("can", PhoneActions.can());
        s.add("where", where(mc));
        s.add("purse", purse(mc));
        s.add("run", run());
        s.add("autos", autos());
        s.addProperty("held", MacroStop.emergencyHeld());
        if (BuildVariant.CHEAT_FEATURES_ENABLED && PhoneActions.FLIPPER) {
            s.add("flip", PhoneFlipper.state());
            s.add("settings", PhoneFlipper.settingsJson());
        } else {
            s.add("flip", JsonNull.INSTANCE);
            s.add("settings", JsonNull.INSTANCE);
        }
        if (warps == null) {
            warps = new JsonArray();
            for (String[] w : PhoneActions.WARPS) {
                JsonObject o = new JsonObject();
                o.addProperty("to", w[0]);
                o.addProperty("name", w[1]);
                warps.add(o);
            }
        }
        s.add("warps", warps);
        return s;
    }

    /** The instance's name as the launcher shows it, never the folder of the PC's user. */
    static String instance() {
        if (instance == null) {
            instance = instanceName(FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize(), Path.of(System.getProperty("user.home")));
        }
        return instance;
    }

    static String instanceName(Path dir, Path home) {
        String name = part(dir);
        Path up = dir.getParent();
        if (name.equals("minecraft") || name.equals(".minecraft")) {
            // Prism and MultiMC: instances/<name>/minecraft. Any other launcher's folder has no name of its own.
            name = up != null && part(up.getParent()).equals("instances") ? part(up) : "";
            dir = up;
        }
        name = name.replaceAll("[\\p{Cntrl}§]", "").strip();
        if (name.isEmpty() || home.equals(dir) || name.equalsIgnoreCase(part(home))) return "Minecraft";
        return name.length() > 40 ? name.substring(0, 40) : name;
    }

    private static String part(Path p) { return p == null || p.getFileName() == null ? "" : p.getFileName().toString(); }

    /** The link's thread: the parts that can read a file or walk every auction. */
    static void slow(JsonObject s, UUID me) {
        s.add("lastRun", lastRun());
        s.add("orders", orders());
        long scan = AuctionHouseApi.getLastScanFinishedMs();
        if (scan > 0 && (scan != auctionScan || !me.equals(auctionsOf))) {
            auctionScan = scan;
            auctionsOf = me;
            auctions = auctions(scan, me);
        }
        s.add("auctions", auctions);
        if (BuildVariant.CHEAT_FEATURES_ENABLED && PhoneActions.FLIPPER) PhoneFlipper.profit(s.getAsJsonObject("flip"));
    }

    private static JsonObject where(Minecraft mc) {
        boolean online = mc.level != null && mc.getConnection() != null;
        JsonObject o = new JsonObject();
        o.addProperty("online", online);
        o.addProperty("server", !online ? null : mc.hasSingleplayerServer() ? "Singleplayer" : AttackCooldown.onHypixel(mc) ? "Hypixel" : "Another server");
        o.addProperty("skyblock", online && SkyblockGate.isOnSkyblock());
        o.addProperty("island", online ? orNull(IslandDetector.islandName()) : null);
        o.addProperty("area", online ? orNull(IslandDetector.scoreboardArea()) : null);
        return o;
    }

    private static JsonElement purse(Minecraft mc) {
        String raw = mc.level == null ? null : ScoreboardData.group(ScoreboardPattern.COINS, ScoreboardData.sidebarNow(mc), "coins");
        if (raw != null) {
            try {
                long coins = (long) Double.parseDouble(raw.replace(",", "")), now = System.currentTimeMillis();
                // "at" alone is no news: a new one goes out once a minute.
                if (purse == null || purse.get("coins").getAsLong() != coins || now - purse.get("at").getAsLong() > 60_000) {
                    purse = new JsonObject();
                    purse.addProperty("coins", coins);
                    purse.addProperty("at", now);
                }
            } catch (NumberFormatException e) {
                // Half a line: the next read has it.
            }
        }
        return purse == null ? JsonNull.INSTANCE : purse;
    }

    private static JsonElement run() {
        if (!DungeonState.isInDungeon()) return JsonNull.INSTANCE;
        JsonObject o = new JsonObject();
        o.addProperty("floor", DungeonState.getFloor());
        o.addProperty("master", DungeonState.isMasterMode());
        o.addProperty("boss", DungeonState.isBossPhaseActive());
        int seconds = DungeonRun.elapsedSeconds();
        long start = System.currentTimeMillis() - seconds * 1000L;
        // The sidebar counts whole seconds: a start that only wobbles is the same start.
        if (Math.abs(start - runStartedAt) > 2500) runStartedAt = start;
        o.addProperty("startedAt", seconds > 0 ? runStartedAt : null);
        Integer total = null, secrets = null, crypts = null;
        if (Modules.installed("scorecalc")) {
            var score = ScoreCalculatorFeature.currentResult();
            var in = ScoreCalculatorFeature.currentInputs();
            if (score != null) total = score.total();
            if (in != null && in.secretsFound() >= 0) secrets = in.secretsFound();
            if (in != null && in.crypts() >= 0) crypts = in.crypts();
        }
        o.addProperty("score", total);
        o.addProperty("secrets", secrets);
        o.addProperty("crypts", crypts);
        return o;
    }

    private static JsonElement lastRun() {
        RunRecord r = RunHistoryStore.latest();
        if (r == null) return JsonNull.INSTANCE;
        JsonObject o = new JsonObject();
        o.addProperty("floor", r.floor());
        o.addProperty("score", r.hypixelScore() >= 0 ? (Integer) r.hypixelScore() : known(r.estimatedScore()));
        o.addProperty("timeMs", r.totalMs() > 0 ? r.totalMs() : null);
        o.addProperty("secrets", known(r.secretsFound()));
        o.addProperty("at", r.endedAtMs());
        return o;
    }

    private static Integer known(int v) { return v < 0 ? null : v; }

    /** Every macro, and the auto puzzles, which are none. */
    static JsonArray autos() {
        List<String> names = MacroStop.runningNames();
        if (Activities.isRunning("autopuzzles")) names.add(Activities.label("autopuzzles"));
        JsonArray a = new JsonArray();
        for (String n : names) {
            JsonObject o = new JsonObject();
            o.addProperty("id", n.toLowerCase(java.util.Locale.ROOT).replace(" ", ""));
            o.addProperty("name", n);
            a.add(o);
        }
        return a;
    }

    private static JsonElement orders() {
        BazaarOrders.Snapshot s = BazaarOrders.current();
        if (s == null) return JsonNull.INSTANCE;
        JsonArray items = new JsonArray();
        for (BazaarOrderParser.Order x : s.orders()) {
            if (items.size() == MAX_ORDERS) break;
            JsonObject o = new JsonObject();
            o.addProperty("side", x.type() == BazaarOrderParser.Type.BUY ? "buy" : "sell");
            o.addProperty("name", cut(x.productName()));
            o.addProperty("amount", x.amount());
            o.addProperty("filled", x.filled());
            o.addProperty("price", x.pricePerUnit());
            o.addProperty("claim", x.claimable());
            o.addProperty("expired", x.expired());
            items.add(o);
        }
        return seen(s.seenAtMs(), items);
    }

    private static JsonObject auctions(long scan, UUID me) {
        JsonArray items = new JsonArray();
        for (AuctionListing l : AuctionHouseApi.peekListings()) {
            if (!me.equals(l.auctioneer())) continue;
            JsonObject o = new JsonObject();
            o.addProperty("name", cut(l.itemName()));
            o.addProperty("price", l.currentPrice());
            o.addProperty("bin", l.bin());
            o.addProperty("ends", l.end());
            items.add(o);
            if (items.size() == MAX_AUCTIONS) break;
        }
        return seen(scan, items);
    }

    private static JsonObject seen(long at, JsonArray items) {
        JsonObject o = new JsonObject();
        o.addProperty("seenAt", at);
        o.add("items", items);
        return o;
    }

    private static String cut(String s) { return s.length() > 64 ? s.substring(0, 64) : s; }

    private static String orNull(String s) { return s == null || s.isEmpty() ? null : cut(s); }
}
