package com.killer560.hub.profileviewer.screen;

import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.LevelTables;
import com.killer560.hub.profileviewer.data.ProfileExtras;
import com.killer560.hub.profileviewer.data.SbProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * NEU Classic's Profile Stats page (its ExtraPage over pv_extra): four columns 103 apart from x 22, rows 10 apart from
 * y 27 (top) and 105 (bottom). Money and join, fairy souls and averages, auctions, fishing and milestones, essence, and the
 * scrolling kills (top) and deaths (bottom) lists with their search box at the bottom right. Built once per profile.
 */
final class NeuExtraPage {
    private static final int GOLD = 0xFFFFAA00, AQUA = 0xFF55FFFF, PINK = 0xFFFF55FF, RED = 0xFFFF5555, PURPLE = 0xFFAA00AA,
            GREEN = 0xFF55FF55, YELLOW = 0xFFFFFF55, WHITE = 0xFFFFFFFF;
    private static final String[] ESSENCE = {"WITHER", "SPIDER", "UNDEAD", "DRAGON", "GOLD", "DIAMOND", "ICE", "CRIMSON", "FORGOTTEN"};
    private static final int FAIRY_SOULS = 253;

    private record Row(String name, int color, String value, int valueColor) {
    }

    private record Model(List<Row> top0, List<Row> bottom0, List<Row> col1, List<Row> col2, List<Row> essence,
                         List<String[]> kills, List<String[]> deaths) {
    }

    private final ProfileViewerScreen s;
    private SbProfile modelFor;
    private CompletableFuture<Model> model;
    private ThemedEditBox search;
    private int killScroll, deathScroll;

    NeuExtraPage(ProfileViewerScreen s) {
        this.s = s;
    }

    ThemedEditBox field(int left, int top) {
        String keep = search == null ? "" : search.getValue();
        search = new ThemedEditBox(Minecraft.getInstance().font, left + 22 + 103 * 3, top + 105 + 77, 80, 12, Component.literal("Search kills"));
        search.neuLook(0xFFFFFFFF);
        search.setValue(keep);
        return search;
    }

    void scroll(double mx, double my, int dir) {
        int x = s.panelX + 22 + 309;
        if (mx < x || mx > x + 76) return;
        if (my >= s.panelY + 27 && my <= s.panelY + 92) killScroll = Math.max(0, killScroll + dir);
        else if (my >= s.panelY + 105 && my <= s.panelY + 170) deathScroll = Math.max(0, deathScroll + dir);
    }

    void draw(GuiGraphicsExtractor g, SbProfile p) {
        if (modelFor != p || model == null) {
            modelFor = p;
            killScroll = deathScroll = 0;
            model = p.extras().thenApplyAsync(ex -> build(p, ex), ProfileViewerApi.EXECUTOR);
        }
        Model m = model.isDone() && !model.isCompletedExceptionally() ? model.getNow(null) : null;
        if (m == null) return;
        int l = s.panelX, t = s.panelY;
        column(g, m.top0, l + 22, t + 27, 10);
        column(g, m.bottom0, l + 22, t + 105, 10);
        column(g, m.col1, l + 125, t + 27, 10);
        column(g, m.col2, l + 228, t + 27, 10);
        column(g, m.essence, l + 125, t + 104, 9);
        String q = search == null ? "" : search.getValue().toLowerCase(Locale.ROOT);
        killScroll = list(g, m.kills, "K: ", q, l + 331, t + 27, killScroll);
        deathScroll = list(g, m.deaths, "D: ", q, l + 331, t + 105, deathScroll);
    }

    private static void column(GuiGraphicsExtractor g, List<Row> rows, int x, int y, int step) {
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r != null) PvStyleChrome.neuAligned(g, r.name, r.color, r.value, r.valueColor, x, y + step * i, 76);
        }
    }

    /** Seven lines of the filtered list from {@code scroll}; returns the scroll clamped to what is left. */
    private static int list(GuiGraphicsExtractor g, List<String[]> all, String prefix, String q, int x, int y, int scroll) {
        int shown = 0, matched = 0;
        for (String[] e : all) {
            if (!q.isEmpty() && !e[2].contains(q)) continue;
            if (matched++ < scroll || shown >= 7) continue;
            PvStyleChrome.neuAligned(g, prefix + e[0], YELLOW, e[1], WHITE, x, y + 10 * shown++, 76);
        }
        return Math.max(0, Math.min(scroll, matched - 7));
    }

    private static Model build(SbProfile p, ProfileExtras ex) {
        ProfileExtras.Misc misc = ex == null ? null : ex.misc;
        List<Row> top0 = new ArrayList<>();
        top0.add(new Row("Bank", GOLD, PvStyleChrome.neuShort(p.bank) + "/" + PvStyleChrome.neuShort(p.personalBank), WHITE));
        top0.add(new Row("Purse", GOLD, PvStyleChrome.neuShort(p.purse), WHITE));
        if (p.firstJoin > 0) top0.add(new Row("Joined", AQUA, since(p.firstJoin), WHITE));

        double skillSum = 0, trueSum = 0;
        int skills = 0;
        for (String id : LevelTables.SKILL_ORDER) {
            if (!LevelTables.countsForAverage(id) || LevelTables.skill(id) == null) continue;
            LevelTables.Level lv = LevelTables.skillLevel(id, p.skillXp.getOrDefault(id, 0L), p.skillCaps.getOrDefault(id, -1));
            skillSum += lv.fractional();
            trueSum += lv.level();
            skills++;
        }
        double slayerSum = 0;
        long slayerXp = 0;
        List<LevelTables.Slayer> slayers = LevelTables.slayers();
        for (LevelTables.Slayer sl : slayers) {
            SbProfile.SlayerStat st = p.slayers.get(sl.key());
            long xp = st == null ? 0 : st.xp();
            LevelTables.Level lv = LevelTables.slayerLevel(sl, xp);
            slayerSum += lv.fractional();
            slayerXp += xp;
        }
        List<Row> bottom0 = new ArrayList<>();
        bottom0.add(new Row("Fairy Souls", PINK, p.fairySouls + "/" + FAIRY_SOULS, WHITE));
        bottom0.add(new Row("AVG Skill LVL", RED, tenth(skills == 0 ? 0 : skillSum / skills), WHITE));
        bottom0.add(new Row("True AVG Skill LVL", RED, tenth(skills == 0 ? 0 : trueSum / skills), WHITE));
        bottom0.add(new Row("AVG Slayer LVL", RED, tenth(slayers.isEmpty() ? 0 : slayerSum / slayers.size()), WHITE));
        bottom0.add(new Row("Total Slayer XP", RED, PvStyleChrome.neuShort(slayerXp), WHITE));
        boolean cookie = misc != null && misc.cookieBuff();
        bottom0.add(new Row("Cookie Buff", GOLD, cookie ? "Active" : "Inactive", cookie ? PINK : RED));

        Map<String, Long> au = misc == null ? Map.of() : misc.auctions();
        List<Row> col1 = List.of(
                new Row("Auction Bids", PURPLE, String.valueOf(au.getOrDefault("bids", 0L)), WHITE),
                new Row("Highest Bid", PURPLE, PvStyleChrome.neuShort(au.getOrDefault("highest_bid", 0L)), WHITE),
                new Row("Auctions Won", PURPLE, String.valueOf(au.getOrDefault("won", 0L)), WHITE),
                new Row("Auctions Created", PURPLE, String.valueOf(au.getOrDefault("created", 0L)), WHITE),
                new Row("Gold Spent", PURPLE, PvStyleChrome.neuShort(au.getOrDefault("gold_spent", 0L)), WHITE),
                new Row("Gold Earned", PURPLE, PvStyleChrome.neuShort(au.getOrDefault("gold_earned", 0L)), WHITE));
        List<Row> col2 = new ArrayList<>();
        col2.add(new Row("Ores Mined", GREEN, whole(p.memberNum("player_stats.pets.milestone.ores_mined")), WHITE));
        col2.add(new Row("Sea Creatures Killed", GREEN, whole(p.memberNum("player_stats.pets.milestone.sea_creatures_killed")), WHITE));
        col2.add(null);
        col2.add(new Row("Items Fished", GREEN, whole(p.memberNum("player_stats.items_fished.total")), WHITE));
        col2.add(new Row("Treasures Fished", GREEN, whole(p.memberNum("player_stats.items_fished.treasure")), WHITE));
        col2.add(new Row("Large Treasures", GREEN, whole(p.memberNum("player_stats.items_fished.large_treasure")), WHITE));

        List<Row> essence = new ArrayList<>();
        Map<String, Long> es = misc == null ? Map.of() : misc.essence();
        for (String e : ESSENCE) {
            essence.add(new Row(e.charAt(0) + e.substring(1).toLowerCase(Locale.ROOT) + " Essence", GOLD,
                    PvStyleChrome.neuShort(es.getOrDefault(e, 0L)), WHITE));
        }
        return new Model(top0, bottom0, col1, col2, essence, named(misc == null ? Map.of() : misc.kills()),
                named(misc == null ? Map.of() : misc.deaths()));
    }

    /** {name, count, lower-case name} in the map's (highest first) order; ExtraPage capitalizes each word. */
    private static List<String[]> named(Map<String, Long> counts) {
        List<String[]> out = new ArrayList<>(counts.size());
        for (Map.Entry<String, Long> e : counts.entrySet()) {
            StringBuilder b = new StringBuilder();
            for (String w : e.getKey().split("_")) {
                if (w.isEmpty()) continue;
                if (!b.isEmpty()) b.append(' ');
                b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1).toLowerCase(Locale.ROOT));
            }
            String name = b.toString();
            out.add(new String[]{name, String.valueOf(e.getValue()), name.toLowerCase(Locale.ROOT)});
        }
        return out;
    }

    private static String whole(double v) {
        return String.valueOf((long) v);
    }

    private static String tenth(double v) {
        return String.valueOf(Math.floor(v * 10) / 10);
    }

    /** Utils.timeSinceMillisecond, the date in American order past a year. */
    private static String since(long at) {
        long d = System.currentTimeMillis() - at;
        if (d < 60_000L) return d / 1000 + " seconds ago";
        if (d < 3_600_000L) return d / 60_000 + " minutes ago";
        if (d < 86_400_000L) return d / 3_600_000 + " hours ago";
        if (d < 31_556_952_000L) return (d / 86_400_000 + 1) + " days ago";
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd-yyyy"));
    }
}
