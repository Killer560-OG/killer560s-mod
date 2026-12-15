package com.killer560.hub.profileviewer.screen;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.profileviewer.data.LevelTables;
import com.killer560.hub.profileviewer.data.SbProfile;
import com.killer560.hub.profileviewer.item.ItemIcons;
import com.killer560.hub.profileviewer.item.LegacyItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * NEU Classic's Dungeons page (its DungeonPage over pv_dung): Catacombs bar, "Until Cata N" with the level box and
 * Calculate on the painted button, run/secret/kill totals and one floor's best times in the left column; the seven boss
 * heads with completions in the middle; the five class bars and the Class Average on the right. The two side buttons
 * switch Catacombs and Master Mode (subView 0 / 1).
 */
final class NeuDungeonPage {
    private static final String[] BOSSES = {"Bonzo", "Scarf", "Professor", "Thorn", "Livid", "Sadan", "Necron"};
    private static final String[] BOSS_HEADS = {
            "12716ecbf5b8da00b05f316ec6af61e8bd02805b21eb8e440151468dc656549c",
            "7de7bbbdf22bfe17980d4e20687e386f11d59ee1db6f8b4762391b79a5ac532d",
            "9971cee8b833a62fc2a612f3503437fdf93cad692d216b8cf90bbb0538c47dd8",
            "8b6a72138d69fbbd2fea3fa251cabd87152e4f1c97e5f986bf685571db3cc0",
            "c1007c5b7114abec734206d4fc613da4f3a0e99f71ff949cedadc99079135a0b",
            "fa06cb0c471c1c9bc169af270cd466ea701946776056e472ecdaeb49f0f4a4dc",
            "a435164c05cea299a3f016bbbed05706ebb720dac912ce4351c2296626aecd9a"};
    private static final String[] CLASSES = {"healer", "mage", "berserk", "archer", "tank"};
    private static final int SECTION = 110;
    private static ItemStack[] heads, sideIcons;
    private static final ItemStack DEADBUSH = new ItemStack(Items.DEAD_BUSH), STAR = new ItemStack(Items.NETHER_STAR);
    static final String[] SIDE_TIPS = {"§7Normal Mode", "§7Master Mode"};

    private final ProfileViewerScreen s;
    private int floorTime = 7;
    private int levelTo = -1;
    private long levelToXp = -1;
    private boolean fieldBad;
    private ThemedEditBox field;
    private SbProfile calcFor;

    NeuDungeonPage(ProfileViewerScreen s) {
        this.s = s;
    }

    static ItemStack[] sideIcons() {
        if (sideIcons == null) {
            sideIcons = new ItemStack[]{ItemIcons.catalogIcon("DUNGEON_STONE"), ItemIcons.catalogIcon("MASTER_SKULL_TIER_7")};
        }
        return sideIcons;
    }

    /** The level box (NEU's 20 x 10 text field at x + 22, y + 29 of the Catacombs bar); the screen adds it on this page. */
    ThemedEditBox field(int left, int top) {
        field = new ThemedEditBox(Minecraft.getInstance().font, left + 45, top + 54, 20, 10, Component.literal("Catacombs level"));
        field.neuLook(fieldBad ? 0xFFFF0000 : 0xFFFFFFFF);
        field.setMaxLength(3);
        if (levelTo > 0) field.setValue(String.valueOf(levelTo));
        field.appliesOnFinish(this::calculate);
        return field;
    }

    private void calculate() {
        SbProfile p = calcFor;
        if (p == null) return;
        try {
            levelTo = Integer.parseInt(field == null ? String.valueOf(levelTo) : field.getValue().trim());
            long xp = p.dungeons.catacombsXp();
            levelToXp = Math.max(0, LevelTables.catacombsXpTo(levelTo) - xp);
            fieldBad = false;
        } catch (NumberFormatException e) {
            fieldBad = true;
        }
        if (field != null) field.neuLook(fieldBad ? 0xFFFF0000 : 0xFFFFFFFF);
    }

    void draw(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        SbProfile.DungeonStats d = p.dungeons;
        boolean master = s.subView == 1;
        int l = s.panelX, t = s.panelY;
        List<Component> tip = null;
        boolean hov = !s.dropdownOpen;
        PvStyleChrome.neuShadowed(g, master ? "Master Mode" : "Catacombs", 0xFFFF5555, l + PvStyleChrome.NEU_W / 2f, t + 5, SECTION);

        LevelTables.Level cata = LevelTables.catacombsLevel(d.catacombsXp(), true);
        if (calcFor != p) {
            calcFor = p;
            levelTo = cata.level() + 1;
            if (field != null) field.setValue(String.valueOf(levelTo));
            calculate();
        }
        int x = l + 23, y = t + 25;
        long to50 = LevelTables.catacombsXpTo(50);
        List<Component> cataTip = new ArrayList<>(2);
        cataTip.add(lit("§5" + PvStyleChrome.neuShort(cata.xpIntoLevel()) + "/" + PvStyleChrome.neuShort(cata.xpForLevel())
                + (cata.level() >= 50 ? String.format(Locale.ROOT, "§7 (Overflow level: %.2f)", cata.level() + cata.progress()) : "")));
        cataTip.add(lit("§7Total XP: §5" + String.format(Locale.ROOT, "%,d", d.catacombsXp()) + "§8 ("
                + PvStyleChrome.neuTenths(to50 <= 0 ? 100 : Math.min(100, d.catacombsXp() * 100.0 / to50)) + "% to 50)"));
        List<Component> t1 = xpBar(g, "Catacombs", 0xFFFF5555, DEADBUSH, x, y, SECTION, cata.level(), cata.progress(),
                cata.level() >= 50, cataTip, mx, my);
        if (hov && t1 != null) tip = t1;

        PvStyleChrome.neuAligned(g, "Until Cata " + levelTo + ": ", 0xFFFFFF55, PvStyleChrome.neuShort(Math.max(0, levelToXp)), 0xFFFFFFFF,
                x, y + 16, SECTION);
        if (hov && mx > x && mx < x + SECTION && my > y + 16 && my < y + 24) tip = untilTip(d, master);
        // Calculate sits on pv_dung's dark button; the level box (a widget) left of it.
        int calcW = Minecraft.getInstance().font.width("Calculate");
        PvStyleChrome.neuShadowed(g, "Calculate", 0xFFFFFFFF, x + SECTION - 17 - calcW / 2f, y + 30, 100);
        s.hotspots.add(new ProfileViewerScreen.Hotspot(x + SECTION - 17 - calcW, y + 30, calcW, 10, this::calculate));

        double secrets = d.secrets();
        long runsF = 0, runsF5 = 0, runsM = 0, runsM5 = 0;
        double kills = 0;
        for (int i = 1; i <= 7; i++) {
            SbProfile.Floor nf = d.normal().get(i), mf = d.master().get(i);
            long n = nf == null ? 0 : nf.completions(), m = mf == null ? 0 : mf.completions();
            runsF += n;
            runsM += m;
            if (i >= 5) {
                runsF5 += n;
                runsM5 += m;
            }
            kills += p.memberNum("dungeons.dungeon_types.catacombs.mobs_killed." + i)
                    + p.memberNum("dungeons.dungeon_types.master_catacombs.mobs_killed." + i);
        }
        String fm = master ? "M" : "F";
        int my0 = y + 55;
        row(g, "Total Runs " + fm, String.valueOf(master ? runsM : runsF), x, my0);
        row(g, "Total Runs (" + fm + "5-7)  ", String.valueOf(master ? runsM5 : runsF5), x, my0 + 10);
        row(g, "Secrets (Total)  ", PvStyleChrome.neuShort(secrets), x, my0 + 20);
        row(g, "Secrets (/Run)  ", String.valueOf(Math.round(secrets / Math.max(1, runsF + runsM) * 100) / 100f), x, my0 + 30);
        row(g, "Mob Kills (Total)  ", PvStyleChrome.neuShort(kills), x, my0 + 40);

        int y3 = y + 117;
        for (int i = 1; i <= 7; i++) {
            String n = String.valueOf(i);
            int w = Minecraft.getInstance().font.width(n);
            int bx = x + SECTION * i / 8 - w / 2;
            PvStyleChrome.neuShadowed(g, n, i == floorTime ? 0xFFFFFF55 : 0xFFFFFFFF, bx + w / 2f, y3, 10);
            final int floor = i;
            s.hotspots.add(new ProfileViewerScreen.Hotspot(bx - 2, y3 - 2, 9, 11, () -> floorTime = floor));
        }
        SbProfile.Floor f = (master ? d.master() : d.normal()).get(floorTime);
        row(g, "Floor " + floorTime + " ", time(f == null ? 0 : f.fastest()), x, y3 + 10);
        row(g, "Floor " + floorTime + " S", time(f == null ? 0 : f.fastestS()), x, y3 + 20);
        row(g, "Floor " + floorTime + " S+", time(f == null ? 0 : f.fastestSPlus()), x, y3 + 30);

        // Boss Collections
        int bx = l + 161, by = t + 27;
        PvStyleChrome.neuShadowed(g, "Boss Collections", 0xFFFF5555, bx + SECTION / 2f, by, SECTION);
        if (heads == null) {
            heads = new ItemStack[7];
            for (int i = 0; i < 7; i++) {
                String json = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + BOSS_HEADS[i] + "\"}}}";
                heads[i] = LegacyItems.skull(java.util.Base64.getEncoder().encodeToString(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), null);
            }
        }
        for (int i = 1; i <= 7; i++) {
            SbProfile.Floor bf = (master ? d.master() : d.normal()).get(i);
            g.pose().pushMatrix();
            g.pose().translate(bx - 4, by + 10 + 20 * (i - 1));
            g.pose().scale(1.3f, 1.3f);
            g.item(heads[i - 1], 0, 0);
            g.pose().popMatrix();
            PvStyleChrome.neuAligned(g, BOSSES[i - 1] + " (" + fm + i + ") ", 0xFFFFFF55, String.valueOf(bf == null ? 0 : bf.completions()),
                    0xFFFFFFFF, bx + 16, by + 18 + 20 * (i - 1), SECTION - 15);
        }

        // Class Levels
        int cx = l + 298, cy = t + 27;
        PvStyleChrome.neuShadowed(g, "Class Levels", 0xFFAA00AA, cx + SECTION / 2f, cy, SECTION);
        double sum = 0, sumOver = 0;
        int maxed = 0;
        for (int i = 0; i < CLASSES.length; i++) {
            long xp = d.classXp().getOrDefault(CLASSES[i], 0L);
            LevelTables.Level lv = LevelTables.catacombsLevel(xp, true);
            double exact = lv.level() + (lv.maxed() ? 0 : lv.progress());
            boolean max = exact >= 50;
            if (max) {
                maxed++;
                sum += 50;
                sumOver += exact;
            } else {
                sum += exact;
            }
            List<Component> ct = List.of(lit(max ? String.format(Locale.ROOT, "§6MAXED!§7 (Overflow level: %.2f)", exact)
                    : "§5" + PvStyleChrome.neuShort(lv.xpIntoLevel()) + "/" + PvStyleChrome.neuShort(lv.xpForLevel())));
            String name = Character.toUpperCase(CLASSES[i].charAt(0)) + CLASSES[i].substring(1);
            List<Component> r = xpBar(g, name, CLASSES[i].equals(d.selectedClass()) ? 0xFF55FF55 : 0xFFFFFFFF,
                    ProfileViewerScreen.classIcon(CLASSES[i]), cx, cy + 20 + 24 * i, SECTION, lv.level(), lv.progress(), max, ct, mx, my);
            if (hov && r != null) tip = r;
        }
        boolean allMax = maxed == CLASSES.length;
        double avg = allMax ? sumOver / CLASSES.length : sum / CLASSES.length;
        List<Component> at = allMax ? List.of(lit(String.format(Locale.ROOT, "§6MAXED!§7 (Overflow level: %.2f)", avg)))
                : List.of(lit(String.format(Locale.ROOT, "Progress: §5%.1f%%", avg % 1 * 100)),
                lit(String.format(Locale.ROOT, "Exact Class Average: §f%.2f", avg)));
        List<Component> r = xpBar(g, "Class Average", 0xFFFFFFFF, STAR, cx, cy + 140, SECTION, (int) avg, avg % 1, allMax, at, mx, my);
        if (hov && r != null) tip = r;
        if (tip != null) s.pendingTooltip = tip;
    }

    /** GuiProfileViewer.renderXpBar: icon at 0.7x, name and level over the bar (len - 20), boss bar under; hover x..x+120. */
    private List<Component> xpBar(GuiGraphicsExtractor g, String name, int color, ItemStack icon, int x, int y, int len, int level,
                                  double progress, boolean gold, List<Component> tip, int mx, int my) {
        PvStyleChrome.neuAligned(g, name, color, String.valueOf(level), 0xFFFFFFFF, x + 14, y - 4, len - 20);
        PvStyleChrome.neuBar(g, x, y + 6, len, (float) progress, gold);
        g.pose().pushMatrix();
        g.pose().translate(x, y - 6);
        g.pose().scale(0.7f, 0.7f);
        g.item(icon, 0, 0);
        g.pose().popMatrix();
        return mx > x && mx < x + 120 && my > y - 4 && my < y + 13 ? tip : null;
    }

    private void row(GuiGraphicsExtractor g, String label, String value, int x, int y) {
        PvStyleChrome.neuAligned(g, label, 0xFFFFFF55, value, 0xFFFFFFFF, x, y, SECTION);
    }

    /** The Until-Cata hover: runs of F5-F7 (M3-M7) at S+ XP with the floor's completion bonus, the expected time from the
     *  fastest S+ x 120%, the Expert Ring unless SHIFT is held, the method behind CTRL. */
    private List<Component> untilTip(SbProfile.DungeonStats d, boolean master) {
        var win = Minecraft.getInstance().getWindow();
        boolean shift = McInput.isStoredKeyDown(win, 340), ctrl = McInput.isStoredKeyDown(win, 341);
        int[] floors = master ? new int[]{3, 4, 5, 6, 7} : new int[]{5, 6, 7};
        int[] base = master ? new int[]{35000, 55000, 70000, 100000, 300000} : new int[]{2400, 4880, 28000};
        int[] cap = master ? new int[]{50, 50, 50, 50, 50} : new int[]{150, 100, 50};
        String fm = master ? "M" : "F";
        List<Component> out = new ArrayList<>();
        out.add(lit("§eRemaining XP: §7" + String.format(Locale.ROOT, "%,d", Math.max(0, levelToXp))));
        long[] runs = new long[floors.length];
        for (int i = 0; i < floors.length; i++) {
            SbProfile.Floor f = (master ? d.master() : d.normal()).get(floors[i]);
            float xp = base[i] * (Math.min(cap[i], f == null ? 0 : f.completions()) / 100f + 1);
            if (!shift) xp *= 1.1f;
            runs[i] = (long) Math.ceil(Math.max(0, levelToXp) / xp);
            out.add(lit(String.format(Locale.ROOT, "# %s%d Runs (%s xp) : %d", fm, floors[i], PvStyleChrome.neuShort(xp), runs[i])));
        }
        out.add(lit(""));
        boolean any = false;
        for (int i = 0; i < floors.length; i++) {
            SbProfile.Floor f = (master ? d.master() : d.normal()).get(floors[i]);
            long best = f == null ? 0 : f.fastestSPlus();
            if (best > 1000) {
                out.add(lit(String.format(Locale.ROOT, "Expected Time (%s%d) : %s", fm, floors[i], pretty(runs[i] * (long) (best * 1.2)))));
                any = true;
            }
        }
        if (any) out.add(lit(""));
        if (!shift) out.add(lit("[Hold §eSHIFT§7 to show without Expert Ring]"));
        if (ctrl) {
            if (!shift) out.add(lit(""));
            out.add(lit("Number of runs is calculated as [Remaining XP]/[XP per Run]."));
            out.add(lit("The [XP per Run] is the average xp gained from an S+ run"));
            out.add(lit("The §5Catacombs Expert Ring§7 is assumed to be used, unless §eSHIFT§7 is held."));
            out.add(lit("[Time per run] is calculated using Fastest S+ x 120%"));
        } else {
            out.add(lit("[Hold §eCTRL§7 to see details]"));
        }
        return out;
    }

    /** NEU's "N/A" or Utils.prettyTime. */
    private static String time(long ms) {
        return ms <= 0 ? "N/A" : pretty(ms);
    }

    /** Utils.prettyTime: 45s, 3m12s, 2h5m0s (6 h or less), 9h, 2d4h. */
    static String pretty(long ms) {
        long sec = ms / 1000 % 60, min = ms / 60000 % 60, hr = ms / 3_600_000 % 24, days = ms / 86_400_000;
        if (days > 0) return days + "d" + hr + "h";
        if (hr > 6) return hr + "h";
        if (hr > 0) return hr + "h" + min + "m" + sec + "s";
        if (min > 0) return min + "m" + sec + "s";
        return sec + "s";
    }

    private static Component lit(String s) {
        return Component.literal(s);
    }
}
