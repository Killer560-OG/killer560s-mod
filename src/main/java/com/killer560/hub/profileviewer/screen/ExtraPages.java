package com.killer560.hub.profileviewer.screen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.ExtraTables;
import com.killer560.hub.profileviewer.data.LevelTables;
import com.killer560.hub.profileviewer.data.Networth;
import com.killer560.hub.profileviewer.data.NetworthView;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.profileviewer.data.ProfileExtras;
import com.killer560.hub.profileviewer.data.SbProfile;
import com.killer560.hub.profileviewer.item.ItemIcons;
import com.killer560.hub.profileviewer.item.LegacyItems;
import com.killer560.hub.profileviewer.item.LegacyText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import com.killer560.hub.gui.ScreenChrome;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.ACCENT;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.BAD;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.DIM;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.MAXED;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.TEXT;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.GOOD;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.STRIPE;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.tx;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.VALUE;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.commas;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.inside;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.shorten;
import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.style;
import com.killer560.hub.compat.McItems;

/**
 * The Profile Viewer pages beyond Basic Info / Dungeons / Inventories / Pets, modeled on skyblock-pv's Collections, Mining, Bestiary,
 * Crimson Isle, Museum, Rift, Farming and networth displays. Every remote piece is an async future polled per frame.
 */
final class ExtraPages {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm", Locale.US);

    private final ProfileViewerScreen s;

    private final Map<String, CompletableFuture<ProfileViewerApi.AuxResult>> aux = new HashMap<>();
    private boolean bypassAux = false;
    private final Map<SbProfile, CompletableFuture<Networth.Result>> networth = new IdentityHashMap<>();
    private final Map<SbProfile, Boolean> networthHasMuseum = new IdentityHashMap<>();
    /** The last finished estimate per profile, so the per-frame ask is one map read. */
    private final Map<SbProfile, NetworthState> networthSettled = new IdentityHashMap<>();
    /** The pricing each cached networth was calculated with; a different choice calculates again. */
    private final Map<SbProfile, PriceData.Pricing> networthPriced = new IdentityHashMap<>();
    private final Map<JsonObject, CompletableFuture<MuseumView>> museumViews = new IdentityHashMap<>();
    private final Map<SbProfile, CompletableFuture<RiftInventory>> riftInventories = new IdentityHashMap<>();

    record MuseumView(double value, boolean appraised, Map<String, List<ItemStack>> items, Set<String> borrowing,
                              List<ItemStack> special) {
        List<ItemStack> allOwned() {
            List<ItemStack> out = new ArrayList<>();
            for (Map.Entry<String, List<ItemStack>> e : items.entrySet()) {
                if (!borrowing.contains(e.getKey())) {
                    out.addAll(e.getValue());
                }
            }
            out.addAll(special);
            return out;
        }
    }

    private record RiftInventory(List<ItemStack> inventory, List<ItemStack> armor, List<ItemStack> equipment,
                                 List<List<ItemStack>> enderChest) {
    }

    ExtraPages(ProfileViewerScreen screen) {
        this.s = screen;
        this.sbpvMuseum = new SbpvMuseum(screen);
    }

    /** Called on every (re)load; a forced refresh also bypasses the museum/garden/player caches once. */
    void reset(boolean force) {
        aux.clear();
        networth.clear();
        networthSettled.clear();
        networthHasMuseum.clear();
        museumViews.clear();
        museumKeyView = null;
        museumKeyTables = null;
        museumStacks.clear();
        collStatsEx = null;
        collStatsCats = null;
        bestiaryStatsEx = null;
        bestiaryStatsCats = null;
        riftInventories.clear();
        bypassAux = force;
    }

    void draw(GuiGraphicsExtractor g, int page, SbProfile p, int mx, int my) {
        switch (page) {
            case ProfileViewerScreen.PAGE_COLLECTIONS -> drawCollections(g, p, mx, my);
            case ProfileViewerScreen.PAGE_MINING -> drawMining(g, p, mx, my);
            case ProfileViewerScreen.PAGE_BESTIARY -> drawBestiary(g, p, mx, my);
            case ProfileViewerScreen.PAGE_CRIMSON -> drawCrimson(g, p, mx, my);
            case ProfileViewerScreen.PAGE_MUSEUM -> drawMuseum(g, p, mx, my);
            case ProfileViewerScreen.PAGE_RIFT -> drawRift(g, p, mx, my);
            case ProfileViewerScreen.PAGE_FARMING -> drawFarming(g, p, mx, my);
            case ProfileViewerScreen.PAGE_NETWORTH -> drawNetworth(g, p, mx, my);
            default -> drawMisc(g, p, mx, my);
        }
    }


    private Font f() { return s.font(); }

    private void title(GuiGraphicsExtractor g, String str, int x, int y) { s.heading(g, str, x, y); }

    private void rightText(GuiGraphicsExtractor g, String str, int right, int y, int color) {
        tx(g, str, right - f().width(str), y, color);
    }

    private static Component line(String str, int color) { return Component.literal(str).withStyle(style(color)); }

    private void tip(List<Component> lines) {
        if (!s.dropdownOpen) {
            s.pendingTooltip = lines;
        }
    }

    private boolean hover(int mx, int my, int x, int y, int w, int h) { return inside(mx, my, x, y, w, h) && !s.dropdownOpen; }

    private void center(GuiGraphicsExtractor g, String str, int x, int w, int color) {
        s.centeredIn(g, str, x, w, s.contentY + s.contentH / 2 - 4, color);
    }

    /** Parsed extras, or null after drawing the loading / failure state. */
    private ProfileExtras extras(GuiGraphicsExtractor g, SbProfile p) {
        CompletableFuture<ProfileExtras> f = p.extras();
        if (!f.isDone()) {
            center(g, "Loading" + s.dots(), s.contentX, s.contentW, VALUE);
            return null;
        }
        ProfileExtras ex = f.isCompletedExceptionally() ? null : f.getNow(null);
        if (ex == null) {
            center(g, "Couldn't read this profile's data.", s.contentX, s.contentW, BAD);
        }
        return ex;
    }

    CompletableFuture<ProfileViewerApi.AuxResult> aux(ProfileViewerApi.AuxKind kind, String id) {
        return aux.computeIfAbsent(kind.name() + ":" + id, k -> ProfileViewerApi.fetchAux(kind, id, bypassAux));
    }

    /** Draws a vertical list of view buttons; returns the selected index. */
    private int nav(GuiGraphicsExtractor g, String[] views, int x, int y, int w, int mx, int my) {
        s.subView = Math.max(0, Math.min(s.subView, views.length - 1));
        for (int i = 0; i < views.length; i++) {
            final int idx = i;
            s.button(g, x, y + i * 19, w, 16, views[i], mx, my, i == s.subView, () -> {
                if (s.subView != idx) {
                    s.subView = idx;
                    s.pageScroll = 0;
                    s.subPage = 0;
                }
            });
        }
        return s.subView;
    }

    private static final int NAV_MIN_ROW = 12;
    private int navBottom;
    /** Bottom edge of the bestiary category list as last drawn; the testkit checks it stays inside the box. */
    volatile int lastBestiaryNavBottom;
    /** Room for a name on one of that list's buttons (the testkit checks no name is cut). */
    volatile int lastBestiaryNavWidth;

    /** {@link #nav} packed into {@code h} pixels: rows shrink from 19 toward 12, in {@code cols} columns, labels
     *  clipped to the button. Sets {@link #navBottom}. Returns the selected index. */
    private int navFit(GuiGraphicsExtractor g, String[] views, int x, int y, int w, int h, int cols, int mx, int my) {
        s.subView = Math.max(0, Math.min(s.subView, views.length - 1));
        int perCol = (views.length + cols - 1) / cols;
        int rowH = Math.max(NAV_MIN_ROW, Math.min(19, h / Math.max(1, perCol)));
        int colW = (w - (cols - 1) * 3) / cols;
        navBottom = y;
        for (int i = 0; i < views.length; i++) {
            final int idx = i;
            int bx = x + (i / perCol) * (colW + 3);
            int by = y + (i % perCol) * rowH;
            s.button(g, bx, by, colW, rowH - 2, f().plainSubstrByWidth(views[i], colW - 4), mx, my, i == s.subView, () -> {
                if (s.subView != idx) {
                    s.subView = idx;
                    s.pageScroll = 0;
                    s.subPage = 0;
                }
            });
            navBottom = Math.max(navBottom, by + rowH - 2);
        }
        return s.subView;
    }

    /** "< title n/count >" pager; returns the wrapped index. */
    private int pager(GuiGraphicsExtractor g, String label, int x, int y, int w, int count, int mx, int my) {
        if (count <= 0) return 0;
        int before = s.subPage;
        s.subPage = Math.floorMod(s.subPage, count);
        if (before != s.subPage && count > 1) {
            s.pageScroll = 0;
        }
        title(g, f().plainSubstrByWidth(label, w - 90), x + 6, y + 5);
        if (count > 1) {
            s.pageArrows(g, x + w - 4, y + 1, s.subPage, count, mx, my, () -> {
                s.subPage--;
                s.pageScroll = 0;
            }, () -> {
                s.subPage++;
                s.pageScroll = 0;
            });
        }
        return s.subPage;
    }

    private int clampScroll(int totalRows, int visibleRows) {
        int max = Math.max(0, totalRows - visibleRows);
        s.pageScroll = Math.max(0, Math.min(s.pageScroll, max));
        return s.pageScroll;
    }

    private void scrollbar(GuiGraphicsExtractor g, int x, int y, int h, int totalRows, int visibleRows) {
        s.scrollbar.draw(g, ProfileViewerScreen.BAR_PAGE, x + 3, y, h, s.pageScroll, totalRows, visibleRows);
    }

    private void progressBar(GuiGraphicsExtractor g, int x, int y, int w, double progress, boolean maxed) {
        com.killer560.hub.gui.ScreenChrome.progress(g, x, y, w, 3, maxed ? 1 : progress, maxed ? MAXED : ACCENT);
    }

    private static String date(long ms) {
        return ms <= 0 ? "-" : DATE.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
    }

    private static String dateTime(long ms) {
        return ms <= 0 ? "-" : DATE_TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
    }

    private static String duration(long seconds) {
        long d = seconds / 86400, h = seconds / 3600 % 24, m = seconds / 60 % 60;
        return d > 0 ? d + "d " + h + "h" : h > 0 ? h + "h " + m + "m" : m + "m " + (seconds % 60) + "s";
    }

    private static String pct(double v) { return String.format(Locale.ROOT, "%.1f%%", v * 100); }

    /** Level from a "level n starts at table[n-1]" threshold table (HOTM / HOTF / garden). */
    private static LevelTables.Level thresholdLevel(long[] table, long xp) {
        return LevelTables.cumulative(table, xp, table.length);
    }

    static int countAtOrBelow(long[] thresholds, long amount) {
        int n = 0;
        for (long t : thresholds) {
            if (amount >= t) {
                n++;
            }
        }
        return n;
    }


    // The Collections page's category names and maxed counts, worked out once per (profile extras, category list)
    // instead of walking every collection item each frame.
    private ProfileExtras collStatsEx;
    private List<ExtraTables.CollectionCategory> collStatsCats;
    private String[] collNames = new String[0];
    /** The right-hand text of each collection row the Default page drew last frame ("9/9  1.2M"); read by the testkit. */
    final List<String> collRowTexts = new ArrayList<>();
    private int[] collMaxedPerCat = new int[0];
    private int collTotalMaxed;
    private int collTotalCount;

    private void computeCollectionStats(ProfileExtras ex, List<ExtraTables.CollectionCategory> cats) {
        String[] names = new String[cats.size()];
        int[] perCat = new int[cats.size()];
        int totalMaxed = 0;
        int totalCount = 0;
        for (int i = 0; i < names.length; i++) {
            ExtraTables.CollectionCategory c = cats.get(i);
            names[i] = c.name();
            for (ExtraTables.CollectionItem it : c.items()) {
                totalCount++;
                if (it.tiers().length > 0 && ex.collections.getOrDefault(it.id(), 0L) >= it.tiers()[it.tiers().length - 1]) {
                    perCat[i]++;
                    totalMaxed++;
                }
            }
        }
        collNames = names;
        collMaxedPerCat = perCat;
        collTotalMaxed = totalMaxed;
        collTotalCount = totalCount;
        collStatsEx = ex;
        collStatsCats = cats;
    }

    private static final String[] ROMAN = new String[21];
    static {
        for (int i = 1; i <= 20; i++) {
            ROMAN[i] = com.killer560.hub.blessings.Blessing.toRoman(i);
        }
    }

    /** NEU Classic's Collections page: the categories down the left, 20 collections a page in a 5 x 4 grid from x 39 (each cell filled orange from the bottom by its share of the max tier, the tier above, the amount below); the minions half is left empty (no minion tiers in our data). */
    private void drawNeuCollections(GuiGraphicsExtractor g, ProfileExtras ex, List<ExtraTables.CollectionCategory> cats, int mx, int my) {
        int px = s.panelX, py = s.panelY, n = cats.size();
        s.subView = Math.max(0, Math.min(s.subView, n - 1));
        int catY = (int) (162f / (n - 1 + 0.0000001f));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            boolean on = i == s.subView;
            int y = py + 10 + catY * i;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, on ? PvStyleChrome.NEU_INV_TAB_ON : PvStyleChrome.NEU_INV_TAB, px + 7, y, 20, 20);
            ExtraTables.CollectionCategory c = cats.get(i);
            if (!c.items().isEmpty()) {
                g.item(ItemIcons.collectionIcon(c.items().get(0).id()), px + (on ? 10 : 9), y + (on ? 3 : 2));
            }
            if (hover(mx, my, px + 7, y, 20, 20)) {
                tip(List.of(line(c.name(), VALUE)));
            }
            s.hotspots.add(new ProfileViewerScreen.Hotspot(px + 7, y, 20, 20, () -> {
                s.subView = idx;
                s.subPage = 0;
            }));
        }
        ExtraTables.CollectionCategory cat = cats.get(s.subView);
        int pages = Math.max(1, (cat.items().size() + 19) / 20);
        s.subPage = Math.floorMod(s.subPage, pages);
        s.centeredIn(g, cat.name() + " Collections", px + 39, 190, py + 10, VALUE);
        s.centeredIn(g, cat.name() + " Minions", px + 231, 190, py + 10, VALUE);
        if (pages > 1) {
            s.button(g, px + 73, py + 6, 12, 16, "<", mx, my, false, () -> s.subPage--);
            s.button(g, px + 365, py + 6, 12, 16, ">", mx, my, false, () -> s.subPage++);
        }
        for (int j = s.subPage * 20; j < Math.min(cat.items().size(), s.subPage * 20 + 20); j++) {
            ExtraTables.CollectionItem it = cat.items().get(j);
            int k = j % 20, x = px + 39 + Math.round(15 + 35 * (k % 5)), y = py + 7 + Math.round(24.4f + 44.4f * (k / 5));
            long amount = ex.collections.getOrDefault(it.id(), 0L);
            long[] tiers = it.tiers();
            int tier = countAtOrBelow(tiers, amount);
            float done = tiers.length == 0 ? 0 : Math.min(1f, (float) amount / tiers[tiers.length - 1]);
            int fill = Math.round(20 * done);
            g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_INV_TAB, x, y, 20, 20);
            if (fill > 0) {
                g.enableScissor(x, y + 20 - fill, x + 20, y + 20);
                g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_PET_SEL, x, y, 20, 20);
                g.disableScissor();
            }
            g.item(ItemIcons.collectionIcon(it.id()), x + 2, y + 2);
            String roman = tier > 0 && tier <= 20 ? ROMAN[tier] : String.valueOf(tier);
            s.centeredIn(g, roman, x - 40, 100, y - 9, done >= 1 ? 0xFFFFD700 : 0xFF808080);
            s.centeredIn(g, shorten(amount), x - 40, 100, y + 22, 0xFF808080);
            if (hover(mx, my, x + 2, y + 2, 16, 16)) {
                tip(List.of(line(it.name() + " " + roman, done >= 1 ? MAXED : DIM), line("Collected: " + commas(amount), TEXT)));
            }
        }
    }

    private static final ItemStack[] SBPV_COL_ICONS = {new ItemStack(Items.GOLDEN_HOE), new ItemStack(Items.STONE_PICKAXE),
            new ItemStack(Items.STONE_SWORD), new ItemStack(Items.JUNGLE_SAPLING), new ItemStack(Items.FISHING_ROD), new ItemStack(Items.MYCELIUM)};
    private static final List<String> SBPV_COL_IDS = List.of("FARMING", "MINING", "COMBAT", "FORAGING", "FISHING", "RIFT");

    /** SkyBlockPV's collection order inside a category; an id it does not list comes first. */
    private static final List<String> SBPV_COL_ORDER = List.of("WHEAT", "CARROT_ITEM", "POTATO_ITEM", "PUMPKIN", "MELON", "SEEDS",
            "MUSHROOM_COLLECTION", "INK_SACK:3", "CACTUS", "SUGAR_CANE", "FEATHER", "LEATHER", "PORK", "RAW_CHICKEN", "MUTTON", "RABBIT",
            "NETHER_STALK", "COBBLESTONE", "COAL", "IRON_INGOT", "GOLD_INGOT", "DIAMOND", "INK_SACK:4", "EMERALD", "REDSTONE", "QUARTZ",
            "OBSIDIAN", "GLOWSTONE_DUST", "GRAVEL", "ICE", "NETHERRACK", "SAND", "ENDER_STONE", "MITHRIL_ORE", "HARD_STONE",
            "GEMSTONE_COLLECTION", "MYCEL", "SAND:1", "SULPHUR_ORE", "GLACITE", "TUNGSTEN", "UMBER", "ROTTEN_FLESH", "BONE", "STRING",
            "SPIDER_EYE", "SULPHUR", "ENDER_PEARL", "GHAST_TEAR", "SLIME_BALL", "BLAZE_ROD", "MAGMA_CREAM", "CHILI_PEPPER", "RAW_FISH",
            "RAW_FISH:1", "RAW_FISH:2", "RAW_FISH:3", "PRISMARINE_SHARD", "PRISMARINE_CRYSTALS", "CLAY_BALL", "WATER_LILY", "INK_SACK",
            "SPONGE", "MAGMA_FISH", "AGARICUS_CAP", "CADUCOUS_STEM", "HALF_EATEN_CARROT", "HEMOVIBE", "METAL_HEART", "WILTED_BERBERIS", "TIMITE");
    private static final ItemStack GRAY_DYE = new ItemStack(McItems.GRAY_DYE);

    private List<ExtraTables.CollectionCategory> sbpvColFor;
    private final List<List<ExtraTables.CollectionItem>> sbpvColSorted = new ArrayList<>();

    /** SkyBlockPV's Collections page: its categories (and Minion, once the profile crafted one) as right-edge tabs and the
     *  category's collections two to a row (one under 375 px), centered and scrolling: the item, then "Name: amount" over a
     *  91 px bar and "N% to tier" or "Maxed". */
    private void drawSbpvCollections(GuiGraphicsExtractor g, ProfileExtras ex, List<ExtraTables.CollectionCategory> cats, int mx, int my) {
        if (sbpvColFor != cats) {
            sbpvColFor = cats;
            sbpvColSorted.clear();
            for (ExtraTables.CollectionCategory c : cats) {
                List<ExtraTables.CollectionItem> sorted = new ArrayList<>(c.items());
                sorted.sort(Comparator.comparingInt(it -> SBPV_COL_ORDER.indexOf(it.id())));
                sbpvColSorted.add(sorted);
            }
        }
        int tabs = cats.size() + (ex.minions.isEmpty() ? 0 : 1);
        s.subView = Math.max(0, Math.min(s.subView, tabs - 1));
        for (int i = 0; i < tabs; i++) {
            final int idx = i;
            ExtraTables.CollectionCategory c = i < cats.size() ? cats.get(i) : null;
            int tx = s.panelX + PvStyleChrome.SIDE_DX, ty = s.panelY + 20 + 22 * i, k = c == null ? -1 : SBPV_COL_IDS.indexOf(c.id());
            PvStyleChrome.sideTab(g, s.pvStyle(), tx, ty, i == s.subView);
            g.item(c == null ? ItemIcons.collectionIcon("SNOW_GENERATOR_12") : k >= 0 ? SBPV_COL_ICONS[k]
                    : c.items().isEmpty() ? ItemStack.EMPTY : ItemIcons.collectionIcon(c.items().get(0).id()), tx + PvStyleChrome.SIDE_ICON_DX, ty + 2);
            if (hover(mx, my, tx, ty, 31, 20)) {
                tip(List.of(line(c == null ? "Minion" : c.name(), VALUE)));
            }
            s.hotspots.add(new ProfileViewerScreen.Hotspot(tx, ty, 31, 20, () -> { s.subView = idx; s.pageScroll = 0; s.subPage = 0; }));
        }
        if (s.subView >= cats.size()) {
            drawSbpvMinions(g, ex, mx, my);
            return;
        }
        List<ExtraTables.CollectionItem> items = sbpvColSorted.get(s.subView);
        int cols = s.panelW < 375 ? 1 : 2, w0 = 0, w1 = 0;
        for (int j = 0; j < items.size(); j++) {
            int w = sbpvColWidth(ex, items.get(j));
            if (j % cols == 0) w0 = Math.max(w0, w); else w1 = Math.max(w1, w);
        }
        int total = (items.size() + cols - 1) / cols * 24 - 5, top = s.panelY + 10, viewH = s.panelH - 20;
        s.pageScroll = Math.max(0, Math.min(s.pageScroll, Math.max(0, total - viewH + 9) / 10));
        int x0 = s.panelX + (s.panelW - (w0 + (w1 > 0 ? 5 + w1 : 0))) / 2;
        int y0 = total <= viewH ? s.panelY + (s.panelH - total) / 2 : top - s.pageScroll * 10;
        boolean inView = my >= top && my < top + viewH;
        g.enableScissor(s.panelX, top, s.panelX + s.panelW, top + viewH);
        for (int j = 0; j < items.size(); j++) {
            int x = x0 + (j % cols) * (w0 + 5), y = y0 + (j / cols) * 24;
            if (y + 19 <= top || y >= top + viewH) continue;
            ExtraTables.CollectionItem it = items.get(j);
            long amount = ex.collections.getOrDefault(it.id(), 0L);
            long[] tiers = it.tiers();
            int tier = countAtOrBelow(tiers, amount);
            boolean maxed = tier >= tiers.length;
            String next = PvNumbers.round(sbpvColNext(tiers, tier, amount) * 100) + "%";
            g.item(ItemIcons.collectionIcon(it.id()), x, y + 1);
            g.text(s.font(), it.name() + ": " + PvNumbers.shorten(amount, 1), x + 21, y, 0xFFFFFFFF, true);
            PvStyleChrome.bar(g, x + 21, y + 10, maxed ? 1f : sbpvColNext(tiers, tier, amount));
            g.text(s.font(), maxed ? "§2Maxed" : next + " to " + (tier + 1), x + 115, y + 10, 0xFFFFFFFF, true);
            if (inView && hover(mx, my, x, y, j % cols == 0 ? w0 : w1, 19)) {
                List<Component> tip = new ArrayList<>(List.of(Component.literal("§l" + it.name()), Component.literal("§7Collected: " + PvNumbers.fmt(amount))));
                if (!maxed) {
                    tip.add(Component.literal("§7Progress to " + (tier + 1) + ": " + next));
                }
                tip.add(Component.literal("§7Progress to Max: " + (maxed ? "§2Maxed"
                        : PvNumbers.round(Math.min(1f, (float) amount / Math.max(1, tiers[tiers.length - 1])) * 100) + "%")));
                tip(tip);
            }
        }
        g.disableScissor();
    }

    /** The bar's share toward the next tier, counted from the FIRST tier's amount once that is reached (as the original does). */
    private static float sbpvColNext(long[] tiers, int tier, long amount) {
        if (tier >= tiers.length) return 1f;
        long from = amount >= tiers[0] ? tiers[0] : 0;
        return (float) (amount - from) / Math.max(1, tiers[tier] - from);
    }

    /** One SkyBlockPV collection entry's width: item 16 + 5, then the wider of its name line and bar + 3 + progress text. */
    private int sbpvColWidth(ProfileExtras ex, ExtraTables.CollectionItem it) {
        long amount = ex.collections.getOrDefault(it.id(), 0L);
        int tier = countAtOrBelow(it.tiers(), amount);
        String prog = tier >= it.tiers().length ? "Maxed" : PvNumbers.round(sbpvColNext(it.tiers(), tier, amount) * 100) + "% to " + (tier + 1);
        return 21 + Math.max(s.font().width(it.name() + ": " + PvNumbers.shorten(amount, 1)), 94 + s.font().width(prog));
    }

    private record MinionCategory(String title, ItemStack icon, List<String> minions) {
    }

    private List<MinionCategory> minionCats;
    private List<ItemStack> minionIcons;
    private Set<String> minionMax11;
    private int minionRows;

    /** SkyBlockPV's Minion tab: a category icon each, then that category's minions in a carousel page 5 wide, each the
     *  highest crafted tier's item with the tier on it (green at its max tier), a gray dye while never crafted. */
    private void drawSbpvMinions(GuiGraphicsExtractor g, ProfileExtras ex, int mx, int my) {
        if (minionCats == null) {
            JsonObject t = SbProfile.asObj(ExtraTables.bundled().get("sbpv_minions"));
            minionCats = new ArrayList<>();
            minionIcons = new ArrayList<>();
            minionMax11 = new LinkedHashSet<>(t == null ? List.of() : ExtraTables.strings(t.get("max11")));
            for (JsonElement el : t == null ? new com.google.gson.JsonArray() : t.getAsJsonArray("categories")) {
                JsonObject c = el.getAsJsonObject();
                MinionCategory cat = new MinionCategory(c.get("title").getAsString(), ItemIcons.collectionIcon(c.get("display").getAsString()),
                        ExtraTables.strings(c.get("minions")));
                minionCats.add(cat);
                minionIcons.add(cat.icon());
                minionRows = Math.max(minionRows, (Math.max(20, cat.minions().size()) + 4) / 5);
            }
        }
        int n = minionCats.size();
        if (n == 0) return;
        s.subPage = Math.floorMod(s.subPage, n);
        int y = s.panelY + (s.panelH - 20 - 10 - (minionRows * 20 + 14)) / 2;
        int over = s.carouselIcons(g, minionIcons, s.subPage, y, false, i -> s.subPage = i, mx, my);
        if (over >= 0) {
            tip(List.of(Component.literal(minionCats.get(over).title())));
        }
        s.carouselBody(g, s.subPage, Math.floorMod(s.subPage - 1, n), Math.floorMod(s.subPage + 1, n), 5, y + 30, new ProfileViewerScreen.CarouselCells() {
            @Override public int count(int page) { return Math.max(20, minionCats.get(page).minions().size()); }
            @Override public void draw(GuiGraphicsExtractor gg, int page, int i, int x, int cy, int cmx, int cmy) {
                List<String> minions = minionCats.get(page).minions();
                if (i >= minions.size()) return;
                String type = minions.get(i);
                int tier = ex.minions.getOrDefault(type, -1), max = minionMax11.contains(type) ? 11 : 12;
                ItemStack icon = tier < 0 ? GRAY_DYE : ItemIcons.collectionIcon(type + "_GENERATOR_" + Math.max(tier, 1));
                gg.item(icon, x + 2, cy + 2);
                if (tier >= 0) {
                    gg.itemDecorations(s.font(), icon, x + 2, cy + 2, (tier == max ? "§a" : "§e") + tier);
                }
                if (hover(cmx, cmy, x, cy, 20, 20)) {
                    tip(List.of(Component.literal("§9" + SbProfile.titleCase(type) + " Minion"), Component.literal("§7Max Tier: §e" + max),
                            Component.literal("§7Highest Unlocked: " + (tier < 0 ? "§cNone" : (tier == max ? "§a" : "§e") + tier))));
                }
            }
        }, () -> s.subPage--, () -> s.subPage++, mx, my);
    }

    private ProfileExtras sbpvBeEx;
    private List<ExtraTables.BestiaryCategory> sbpvBeCats;
    /** Category -> its subcategories (one unnamed when it has none) -> their mobs. */
    private final List<List<List<ExtraTables.BestiaryFamily>>> sbpvBeGrids = new ArrayList<>();
    private final List<ItemStack> sbpvBeIcons = new ArrayList<>();
    private final List<List<Component>> sbpvBeTips = new ArrayList<>();
    private final List<List<ItemStack>> sbpvBeSubIcons = new ArrayList<>();
    private final List<List<List<Component>>> sbpvBeSubTips = new ArrayList<>();
    private List<Component> sbpvBeOverTip = List.of();
    private String sbpvBeLevel = "", sbpvBeMile = "";
    private float sbpvBeBar;
    private int sbpvBeRows = 2;
    private boolean sbpvBeTabs;
    private int[] sbpvBeSub = new int[0];

    private static ItemStack bestiaryIcon(String item, String texture) {
        return texture != null ? LegacyItems.skull(texture, null) : ItemIcons.forItem(item);
    }

    /** A category's hover: its name, tiers unlocked, share and mobs maxed. */
    private List<Component> bestiaryTierTip(String name, ProfileExtras ex, List<ExtraTables.BestiaryFamily> mobs) {
        int cur = 0, max = 0, maxed = 0;
        for (ExtraTables.BestiaryFamily f : mobs) {
            int t = countAtOrBelow(f.tiers(), familyKills(ex, f));
            cur += t;
            max += f.tiers().length;
            if (f.tiers().length > 0 && t >= f.tiers().length) maxed++;
        }
        return List.of(Component.literal(name), Component.literal("§7Tiers: §e" + cur + "§6/§e" + max),
                Component.literal("§7Progress: §a" + PvNumbers.round(max == 0 ? 100.0 : cur * 100.0 / max) + "%"),
                Component.literal("§7Mobs Maxed: §e" + maxed + "§6/§e" + mobs.size()));
    }

    private void sbpvBestiaryBuild(ProfileExtras ex, List<ExtraTables.BestiaryCategory> cats) {
        sbpvBeEx = ex;
        sbpvBeCats = cats;
        sbpvBeGrids.clear();
        sbpvBeIcons.clear();
        sbpvBeTips.clear();
        sbpvBeSubIcons.clear();
        sbpvBeSubTips.clear();
        sbpvBeSub = new int[cats.size()];
        sbpvBeRows = 2;
        sbpvBeTabs = false;
        int unlocked = 0, possible = 0, maxed = 0, mobs = 0;
        for (ExtraTables.BestiaryCategory c : cats) {
            List<List<ExtraTables.BestiaryFamily>> grids = new ArrayList<>();
            List<ItemStack> subIcons = new ArrayList<>();
            List<List<Component>> subTips = new ArrayList<>();
            if (c.groups().isEmpty()) {
                grids.add(c.families());
            }
            for (ExtraTables.BestiaryGroup gr : c.groups()) {
                List<ExtraTables.BestiaryFamily> in = new ArrayList<>();
                for (ExtraTables.BestiaryFamily f : c.families()) {
                    if (gr.name().equals(f.group())) in.add(f);
                }
                grids.add(in);
                subIcons.add(bestiaryIcon(gr.icon(), gr.texture()));
                subTips.add(bestiaryTierTip(gr.name(), ex, in));
                sbpvBeTabs = true;
            }
            for (List<ExtraTables.BestiaryFamily> in : grids) {
                sbpvBeRows = Math.max(sbpvBeRows, (in.size() + 7) / 8);
            }
            for (ExtraTables.BestiaryFamily f : c.families()) {
                int t = countAtOrBelow(f.tiers(), familyKills(ex, f));
                unlocked += t;
                possible += f.tiers().length;
                mobs++;
                if (f.tiers().length > 0 && t >= f.tiers().length) maxed++;
            }
            sbpvBeGrids.add(grids);
            sbpvBeIcons.add(bestiaryIcon(c.icon(), c.texture()));
            sbpvBeTips.add(bestiaryTierTip(c.name(), ex, c.families()));
            sbpvBeSubIcons.add(subIcons);
            sbpvBeSubTips.add(subTips);
        }
        boolean full = unlocked >= possible && possible > 0;
        int minor = unlocked % 10;
        sbpvBeBar = full ? 1f : minor / 10f;
        sbpvBeLevel = "§7Bestiary Level: §e" + unlocked / 10 + "." + minor;
        sbpvBeMile = "§e" + minor + "§6/§e10";
        List<Component> tip = new ArrayList<>(List.of(Component.literal(sbpvBeLevel), Component.literal("§7Tiers: §e" + unlocked + "§6/§e" + possible),
                Component.literal("§7Progress: §a" + PvNumbers.round(possible == 0 ? 100.0 : unlocked * 100.0 / possible) + "%"),
                Component.literal("§7Mobs Maxed: §e" + maxed + "§6/§e" + mobs)));
        if (!full) {
            tip.add(Component.literal("§7Next Milestone: " + sbpvBeMile));
        }
        sbpvBeOverTip = tip;
    }

    /** Where a carousel step from category cur lands: the next subcategory first, then the neighbor category (its
     *  first subcategory going forward, its last going back), as category * 64 + subcategory. */
    private int sbpvBestiaryStep(int cur, int dir) {
        int sub = sbpvBeSub[cur] + dir, n = sbpvBeGrids.size();
        if (sub >= 0 && sub < sbpvBeGrids.get(cur).size()) return cur * 64 + sub;
        int to = Math.floorMod(cur + dir, n);
        return to * 64 + (dir > 0 ? 0 : sbpvBeGrids.get(to).size() - 1);
    }

    private void sbpvBestiaryGo(int target) {
        s.subPage = target / 64;
        sbpvBeSub[target / 64] = target % 64;
    }

    /** SkyBlockPV's Bestiary page: the level row (book, level, 100 px milestone bar), a button per category, the open
     *  category's subcategory buttons, then its mobs 8 to a row in a carousel page; scrolls when taller than the panel. */
    private void drawSbpvBestiary(GuiGraphicsExtractor g, ProfileExtras ex, List<ExtraTables.BestiaryCategory> cats, int mx, int my) {
        if (sbpvBeEx != ex || sbpvBeCats != cats) {
            sbpvBestiaryBuild(ex, cats);
        }
        int n = cats.size();
        s.subPage = Math.floorMod(s.subPage, n);
        int cur = s.subPage, iconsH = (n + 8) / 9 * 21 - 1;
        int total = 20 + 5 + iconsH + 5 + (sbpvBeTabs ? 25 : 0) + sbpvBeRows * 20 + 14, top = s.panelY + 10, viewH = s.panelH - 20;
        boolean clip = total > viewH;
        s.pageScroll = Math.max(0, Math.min(s.pageScroll, Math.max(0, total - viewH + 9) / 10));
        int y = clip ? top - s.pageScroll * 10 : s.panelY + (s.panelH - total) / 2, from = s.hotspots.size();
        int hmx = clip && (my < top || my >= top + viewH) ? -1000 : mx;
        if (clip) {
            g.enableScissor(s.panelX, top, s.panelX + s.panelW, top + viewH);
        }
        Font f = s.font();
        int rowW = 104 + f.width(sbpvBeMile), cw = Math.max(f.width(sbpvBeLevel), rowW), ox = s.panelX + (s.panelW - 22 - cw) / 2;
        g.item(BESTIARY_BOOK, ox, y + 2);
        g.text(f, sbpvBeLevel, ox + 22 + (cw - f.width(sbpvBeLevel)) / 2, y, 0xFFFFFFFF, true);
        PvStyleChrome.bar(g, ox + 22 + (cw - rowW) / 2, y + 13, 100, sbpvBeBar);
        g.text(f, sbpvBeMile, ox + 22 + (cw - rowW) / 2 + 104, y + 11, 0xFFFFFFFF, true);
        if (hover(hmx, my, ox, y, 22 + cw, 20)) {
            tip(sbpvBeOverTip);
        }
        y += 25;
        int over = s.carouselIcons(g, sbpvBeIcons, cur, y, false, i -> s.subPage = i, hmx, my);
        if (over >= 0) {
            tip(sbpvBeTips.get(over));
        }
        y += iconsH + 5;
        if (sbpvBeTabs) {
            List<ItemStack> subs = sbpvBeSubIcons.get(cur);
            int sx = s.panelX + (s.panelW - (subs.size() * 21 - 1)) / 2;
            for (int i = 0; i < subs.size(); i++) {
                int idx = i, bx = sx + i * 21;
                PvStyleChrome.slot(g, s.pvStyle(), bx, y, 20, i == sbpvBeSub[cur] ? 0xFF55FF55 : -1);
                g.item(subs.get(i), bx + 2, y + 2);
                if (hover(hmx, my, bx, y, 20, 20)) {
                    tip(sbpvBeSubTips.get(cur).get(i));
                }
                s.hotspots.add(new ProfileViewerScreen.Hotspot(bx, y, 20, 20, () -> sbpvBeSub[cur] = idx));
            }
            y += 25;
        }
        int back = sbpvBestiaryStep(cur, -1), forward = sbpvBestiaryStep(cur, 1);
        s.carouselBody(g, cur * 64 + sbpvBeSub[cur], back, forward, 8, y, new ProfileViewerScreen.CarouselCells() {
            @Override public int count(int page) { return Math.max(16, sbpvBeGrids.get(page / 64).get(page % 64).size()); }
            @Override public void draw(GuiGraphicsExtractor gg, int page, int i, int x, int cy, int cmx, int cmy) {
                List<ExtraTables.BestiaryFamily> mobs = sbpvBeGrids.get(page / 64).get(page % 64);
                if (i >= mobs.size()) return;
                ExtraTables.BestiaryFamily fam = mobs.get(i);
                long kills = familyKills(ex, fam);
                int[] tiers = fam.tiers();
                int level = countAtOrBelow(tiers, kills), max = tiers.length;
                ItemStack icon = kills == 0 ? GRAY_DYE : familyIcon(fam);
                gg.item(icon, x + 2, cy + 2);
                gg.itemDecorations(f, icon, x + 2, cy + 2, (level == max ? "§6" : "§f") + level);
                if (hover(cmx, cmy, x + 2, cy + 2, 16, 16)) {
                    tip(sbpvMobTip(fam, kills, level));
                }
            }
        }, () -> sbpvBestiaryGo(back), () -> sbpvBestiaryGo(forward), hmx, my);
        if (clip) {
            g.disableScissor();
            s.clipHotspots(from, top, top + viewH);
        }
    }

    private static final ItemStack BESTIARY_BOOK = new ItemStack(Items.WRITABLE_BOOK);

    private static List<Component> sbpvMobTip(ExtraTables.BestiaryFamily fam, long kills, int level) {
        int[] tiers = fam.tiers();
        int max = tiers.length, required = max == 0 ? 0 : tiers[max - 1];
        double share = kills * 100.0 / required;
        List<Component> tip = new ArrayList<>(List.of(Component.literal(fam.name()), Component.literal("§7Level: §e" + level + "§6/§e" + max),
                Component.literal("§7Kills: §e" + PvNumbers.fmt(kills) + (share >= 100 ? " §cMaxed!"
                        : "§6/§e" + PvNumbers.fmt(required) + "§7 (§a" + PvNumbers.round(share) + "%§7)"))));
        if (level != max) {
            tip.add(Component.literal("§7Next Level: §e" + PvNumbers.fmt(kills) + "§6/§e" + PvNumbers.fmt(tiers[level])
                    + "§7 (§a" + PvNumbers.round(kills * 100.0 / tiers[level]) + "%§7)"));
        }
        return tip;
    }

    private void drawCollections(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        if (ex.collections == null) {
            center(g, "Collections API is disabled.", s.contentX, s.contentW, DIM);
            return;
        }
        CompletableFuture<List<ExtraTables.CollectionCategory>> tf = ExtraTables.collections();
        List<ExtraTables.CollectionCategory> cats = ExtraTables.now(tf);
        if (cats == null) {
            center(g, tf.isDone() ? "Couldn't load collection tiers." : "Loading collection tiers" + s.dots(), s.contentX, s.contentW, tf.isDone() ? BAD : VALUE);
            return;
        }
        if (s.neuPage()) {
            drawNeuCollections(g, ex, cats, mx, my);
            return;
        }
        if (s.sbpvStyle()) {
            drawSbpvCollections(g, ex, cats, mx, my);
            return;
        }
        int navW = 84;
        s.box(g, s.contentX, s.contentY, navW, s.contentH);
        if (collStatsEx != ex || collStatsCats != cats) {
            computeCollectionStats(ex, cats);
        }
        String[] names = collNames;
        int sel = nav(g, names, s.contentX + 4, s.contentY + 4, navW - 8, mx, my);
        int totalMaxed = collTotalMaxed;
        int totalCount = collTotalCount;
        int ny = s.contentY + 16 + names.length * 19;
        tx(g, "Maxed", s.contentX + 6, ny, DIM);
        ny += 10;
        tx(g, totalMaxed + " / " + totalCount, s.contentX + 6, ny, totalMaxed == totalCount ? MAXED : VALUE);

        ExtraTables.CollectionCategory cat = cats.get(sel);
        int rx = s.contentX + navW + 6;
        int rw = s.contentW - navW - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        int maxed = collMaxedPerCat[Math.min(sel, collMaxedPerCat.length - 1)];
        // the category is named by the list on the left (killer560, 2026-12-02): only its count here
        rightText(g, "Maxed " + maxed + " / " + cat.items().size(), rx + rw - 12, s.contentY + 5, VALUE);

        int rowH = 22;
        int top = s.contentY + 26;
        int bottom = s.contentY + s.contentH - 3;
        int visible = Math.max(1, (bottom - top) / rowH); // whole rows; the next one is drawn clipped at the edge
        int rows = (cat.items().size() + 1) / 2;
        int scroll = clampScroll(rows, visible);
        int colW = (rw - 30) / 2;
        collRowTexts.clear();
        g.enableScissor(rx, top - 2, rx + rw, bottom);
        for (int i = scroll * 2; i < cat.items().size(); i++) {
            int row = i / 2 - scroll;
            if (top + row * rowH >= bottom) break;
            ExtraTables.CollectionItem it = cat.items().get(i);
            int x = rx + 6 + (i % 2) * (colW + 6);
            int y = top + row * rowH;
            long amount = ex.collections.getOrDefault(it.id(), 0L);
            long[] tiers = it.tiers();
            int tier = countAtOrBelow(tiers, amount);
            int max = Math.max(tiers.length, it.maxTiers());
            boolean isMaxed = tiers.length > 0 && tier >= tiers.length;
            long prev = tier == 0 ? 0 : tiers[Math.min(tier, tiers.length) - 1];
            long next = isMaxed || tiers.length == 0 ? prev : tiers[tier];
            double progress = isMaxed ? 1 : next <= prev ? 0 : (double) (amount - prev) / (next - prev);

            g.item(ItemIcons.collectionIcon(it.id()), x, y + 1);
            // The total collected sits on the row (the usual short number), after the tier; the name takes what is left.
            String tierText = tier + "/" + max + "  " + shorten(amount);
            int tx = x + 19;
            int tw = colW - 19;
            tx(g, f().plainSubstrByWidth(it.name(), tw - f().width(tierText) - 6), tx, y, amount > 0 ? TEXT : DIM);
            rightText(g, tierText, tx + tw, y, isMaxed ? MAXED : VALUE);
            collRowTexts.add(tierText);
            progressBar(g, tx, y + 11, tw, progress, isMaxed);
            if (hover(mx, my, x, y, colW, rowH - 2)) {
                List<Component> t = new ArrayList<>();
                t.add(line(it.name(), VALUE));
                t.add(line("Collected: " + commas(amount), TEXT));
                t.add(line("Tier: " + tier + " / " + max, TEXT));
                if (!isMaxed && tiers.length > 0) {
                    t.add(line("Next tier: " + commas(amount) + " / " + commas(next) + " (" + pct(progress) + ")", DIM));
                    t.add(line("Max tier: " + pct(Math.min(1, (double) amount / tiers[tiers.length - 1])), DIM));
                } else if (isMaxed) {
                    t.add(line("MAXED", MAXED));
                }
                tip(t);
            }
        }
        g.disableScissor();
        scrollbar(g, rx + rw - 5, s.contentY + 3, s.contentH - 6, rows, visible);
    }


    static final String[] CRYSTALS = {"jade_crystal", "amethyst_crystal", "topaz_crystal", "sapphire_crystal", "amber_crystal",
            "ruby_crystal", "jasper_crystal", "opal_crystal", "aquamarine_crystal", "citrine_crystal", "peridot_crystal", "onyx_crystal"};
    /** Default style's crystal stand-ins, built once (never per frame). */
    private static final ItemStack[] CRYSTAL_STACKS = java.util.Arrays.stream(new Item[] {McItems.LIME_STAINED_GLASS, McItems.PURPLE_STAINED_GLASS, McItems.YELLOW_STAINED_GLASS,
            McItems.LIGHT_BLUE_STAINED_GLASS, McItems.ORANGE_STAINED_GLASS, McItems.RED_STAINED_GLASS, McItems.MAGENTA_STAINED_GLASS,
            McItems.WHITE_STAINED_GLASS, McItems.BLUE_STAINED_GLASS, McItems.BROWN_STAINED_GLASS, McItems.GREEN_STAINED_GLASS, McItems.BLACK_STAINED_GLASS}).map(ItemStack::new).toArray(ItemStack[]::new);
    private static final long[] ROCK_BRACKETS = {2500, 7500, 20000, 100000, 250000};
    private static final String[] ROCK_RARITIES = {"Common", "Uncommon", "Rare", "Epic", "Legendary"};

    /** The profile whose Mining / Foraging page is being drawn (the tree reads its skill_tree). */
    private SbProfile treeProfile;

    private void drawMining(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        treeProfile = p;
        if (s.neuPage()) {
            drawNeuMining(g, ex, mx, my);
            return;
        }
        int navW = 84;
        s.box(g, s.contentX, s.contentY, navW, s.contentH);
        // "Mountain" is renamed "HOTM" to match the perk tree's own name (Heart of the Mountain).
        int view = nav(g, new String[]{"HOTM", "Glacite", "Foraging"}, s.contentX + 4, s.contentY + 4, navW - 8, mx, my);
        int rx = s.contentX + navW + 6;
        int rw = s.contentW - navW - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        switch (view) {
            case 0 -> drawHotm(g, ex.mining, rx, rw, mx, my);
            case 1 -> drawGlacite(g, ex.mining, rx, rw, mx, my);
            default -> drawForaging(g, ex.foraging, rx, rw, mx, my);
        }
    }

    private static final ItemStack[] NEU_MINING_ICONS = {new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.PACKED_ICE),
            new ItemStack(Items.OAK_SAPLING)};
    private static final String[] NEU_MINING_VIEWS = {"HOTM", "Glacite", "Foraging"};
    /** The crystal colors (MiningPage.crystalToColor), in {@link #CRYSTALS}' order. */
    private static final int[] NEU_CRYSTAL_COLORS = {0xFF55FF55, 0xFFAA00AA, 0xFFFFFF55, 0xFF55FFFF, 0xFFFFAA00, 0xFFFF5555,
            0xFFFF55FF, 0xFFFFFFFF, 0xFF5555FF, 0xFFAA0000, 0xFF00AA00, 0xFF555555};

    /** NEU Classic's Mining page (MiningPage): the HOTM bar at 23, 25 (110 wide), the powder table under it, the crystals in two columns from 20, 101 with the nucleus runs at the box's foot, the forge anvil at 149, 20 and our perk list in the reference's tree area; Glacite and Foraging are two more cells beside HOTM at 226, 18. */
    private void drawNeuMining(GuiGraphicsExtractor g, ProfileExtras ex, int mx, int my) {
        int l = s.panelX, t = s.panelY;
        s.subView = Math.max(0, Math.min(s.subView, 2));
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            int cx = l + 226, cy = t + 18 + 22 * i, o = i == s.subView ? 1 : 0;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, o == 1 ? PvStyleChrome.NEU_INV_TAB_ON : PvStyleChrome.NEU_INV_TAB, cx, cy, 20, 20);
            g.item(NEU_MINING_ICONS[i], cx + 2 + o, cy + 2 + o);
            if (hover(mx, my, cx, cy, 20, 20)) {
                tip(List.of(line(NEU_MINING_VIEWS[i], VALUE)));
            }
            s.hotspots.add(new ProfileViewerScreen.Hotspot(cx, cy, 20, 20, () -> {
                s.subView = idx;
                s.pageScroll = 0;
            }));
        }
        ProfileExtras.Mining m = ex.mining;
        if (s.subView != 0) {
            if (s.subView == 1) drawGlacite(g, m, l + 4, 218, mx, my); else drawForaging(g, ex.foraging, l + 4, 218, mx, my);
            return;
        }
        if (!m.present()) {
            s.centeredIn(g, "No Heart of the Mountain data.", l, 222, t + 100, DIM);
            return;
        }
        long[] table = ExtraTables.tableLongs(ExtraTables.bundled().get("hotm_levels"));
        s.bar(g, l + 23, t + 25, 110, NEU_MINING_ICONS[0], "HOTM", thresholdLevel(table, m.hotmXp()), mx, my, m.hotmXp());
        int x = l + 22, y = t + 27;
        String[] names = {"Mithril", "Gemstone", "Glacite"};
        int[] colors = {0xFF00AA00, 0xFFFF55FF, 0xFF55FFFF}, head = {45, 85, 145};
        tx(g, "Powder:", x, y + 44, 0xFFFFFFFF);
        tx(g, "Total:", x, y + 54, 0xFFFFFFFF);
        for (int i = 0; i < 3; i++) {
            tx(g, names[i], x + head[i], y + 24, colors[i]);
            tx(g, shorten(m.powderAvailable()[i]), x + 50 + 50 * i, y + 44, colors[i]);
            tx(g, shorten(m.powderTotal()[i]), x + 50 + 50 * i, y + 54, colors[i]);
        }
        // Crystals: the rect 16, 97 (214 x 89) less 4 padding, two columns 101 wide 105 apart, filled down first.
        int rows = (CRYSTALS.length + 1) / 2, runs = Integer.MAX_VALUE;
        for (int i = 0; i < CRYSTALS.length; i++) {
            ProfileExtras.Crystal c = m.crystals().get(CRYSTALS[i]);
            int cx = l + 20 + (i / rows) * 105, cy = t + 101 + (i % rows) * 10;
            tx(g, SbProfile.titleCase(CRYSTALS[i].replace("_crystal", "")) + ":", cx, cy, NEU_CRYSTAL_COLORS[i]);
            boolean found = c != null && c.state().equals("FOUND");
            rightText(g, found ? "\u2714" : "\u2716", cx + 101, cy, found ? 0xFF55FF55 : 0xFFFF5555);
            if (i < 5) {
                runs = Math.min(runs, c == null ? 0 : c.placed());
            }
        }
        tx(g, "Nucleus Runs Completed:", l + 20, t + 172, 0xFF5555FF);
        rightText(g, commas(runs), l + 226, t + 172, 0xFFFFFFFF);
        // The forge: the anvil at 149, 20, its slots in the tooltip.
        int fx = l + 149, fy = t + 20;
        g.item(new ItemStack(Items.ANVIL), fx, fy);
        if (hover(mx, my, fx, fy, 16, 16)) {
            List<Component> lines = new ArrayList<>();
            lines.add(line("Forge", 0xFFFFAA00));
            for (ProfileExtras.ForgeSlot slot : m.forge()) {
                lines.add(line(slot.slot() + ": " + SbProfile.titleCase(slot.id()), TEXT));
            }
            if (m.forge().isEmpty()) {
                lines.add(line("Empty", DIM));
            }
            tip(lines);
        }
        HotmTree.draw(s, g, m.nodes(), m.selectedAbility(), thresholdLevel(table, m.hotmXp()).level(), l + 253, t + 20, 155, 170, mx, my);
    }

    private void drawHotm(GuiGraphicsExtractor g, ProfileExtras.Mining m, int rx, int rw, int mx, int my) {
        if (!m.present()) {
            center(g, "No Heart of the Mountain data.", rx, rw, DIM);
            return;
        }
        int x = rx + 6;
        int w = 160;
        int y = s.contentY + 5;
        long[] table = ExtraTables.tableLongs(ExtraTables.bundled().get("hotm_levels"));
        LevelTables.Level lvl = thresholdLevel(table, m.hotmXp());
        s.bar(g, x, y, w, new ItemStack(Items.DIAMOND_PICKAXE), "Heart of the Mountain", lvl, mx, my, m.hotmXp());
        y += 32;
        title(g, "Powder", x, y);
        rightText(g, "Available / Total", x + w, y, DIM);
        y += 14;
        String[] names = {"Mithril", "Gemstone", "Glacite"};
        int[] colors = {0xFF00AA00, 0xFFFF55FF, 0xFF55FFFF};
        for (int i = 0; i < 3; i++) {
            tx(g, names[i], x, y, colors[i]);
            rightText(g, shorten(m.powderAvailable()[i]) + " / " + shorten(m.powderTotal()[i]), x + w, y, VALUE);
            if (hover(mx, my, x, y, w, 10)) {
                tip(List.of(line(names[i] + " Powder", colors[i]), line("Available: " + commas(m.powderAvailable()[i]), TEXT),
                        line("Total: " + commas(m.powderTotal()[i]), TEXT)));
            }
            y += 13;
        }
        y += 10;
        int runs = Integer.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            ProfileExtras.Crystal c = m.crystals().get(CRYSTALS[i]);
            runs = Math.min(runs, c == null ? 0 : c.placed());
        }
        y = s.stat2(g, x, y, w, "Nucleus Runs", commas(runs == Integer.MAX_VALUE ? 0 : runs));
        int rock = countAtOrBelow(ROCK_BRACKETS, m.oresMined());
        int rockY = y;
        y = s.stat2(g, x, y, w, "Rock Pet", rock == 0 ? "None" : ROCK_RARITIES[rock - 1]);
        if (hover(mx, my, x, rockY, w, 10)) {
            tip(List.of(line("Ores Mined: " + commas(m.oresMined()), TEXT)));
        }
        if (m.selectedAbility() != null && !m.selectedAbility().isEmpty()) {
            y = s.stat2(g, x, y, w, "Ability", f().plainSubstrByWidth(SbProfile.titleCase(m.selectedAbility()), 90));
        }
        y += 10;
        title(g, "Forge", x, y);
        y += 14;
        if (m.forge().isEmpty()) {
            tx(g, "Empty", x, y, DIM);
        }
        for (ProfileExtras.ForgeSlot slot : m.forge()) {
            if (y > s.contentY + s.contentH - 66) break;
            String label = "Slot " + slot.slot();
            tx(g, label, x, y, DIM);
            String item = f().plainSubstrByWidth(SbProfile.titleCase(slot.id()), w - f().width(label) - 6);
            rightText(g, item, x + w, y, VALUE);
            if (hover(mx, my, x, y, w, 10)) {
                tip(List.of(line(SbProfile.titleCase(slot.id()), VALUE), line("Started: " + dateTime(slot.startTime()), DIM)));
            }
            y += 10;
        }

        // Crystals under the forge (the right half is the perk tree), tree beside them
        int cx = x;
        int perRow = Math.max(1, Math.min(8, w / 20));
        int cy = s.contentY + s.contentH - 4 - ((CRYSTALS.length + perRow - 1) / perRow) * 20 - 11;
        title(g, "Crystals", cx, cy);
        cy += 11;
        for (int i = 0; i < CRYSTALS.length; i++) {
            int ix = cx + (i % perRow) * 20;
            int iy = cy + (i / perRow) * 20;
            ProfileExtras.Crystal c = m.crystals().get(CRYSTALS[i]);
            String state = c == null ? "NOT_FOUND" : c.state();
            boolean have = state.equals("FOUND") || state.equals("PLACED");
            s.slotBox(g, ix, iy, 18, have ? ACCENT : 0);
            g.item(CRYSTAL_STACKS[i], ix + 1, iy + 1);
            g.itemDecorations(f(), CRYSTAL_STACKS[i], ix + 1, iy + 1, have ? "§a✔" : "§c✘");
            if (hover(mx, my, ix, iy, 18, 18)) {
                tip(List.of(line(SbProfile.titleCase(CRYSTALS[i]), VALUE), line("State: " + SbProfile.titleCase(state), TEXT),
                        line("Found: " + commas(c == null ? 0 : c.found()), DIM), line("Placed: " + commas(c == null ? 0 : c.placed()), DIM)));
            }
        }
        int tx0 = rx + 6 + w + 12, treeTop = s.contentY + 5;
        SbpvPages.Tree tree = treeProfile == null ? null : SbpvPages.skillTree(treeProfile, 0);
        if (tree != null) {
            HotmTree.drawGrid(s, g, tree, tx0, treeTop, rx + rw - 6 - tx0, s.contentY + s.contentH - 4 - treeTop, mx, my);
            return;
        }
        title(g, "Perks", tx0, treeTop);
        HotmTree.draw(s, g, m.nodes(), m.selectedAbility(), lvl.level(), tx0, treeTop + 11, rx + rw - 6 - tx0,
                s.contentY + s.contentH - 4 - treeTop - 11, mx, my);
    }

    private void perkList(GuiGraphicsExtractor g, String label, Map<String, Integer> nodes, int x, int y, int w, int mx, int my) {
        title(g, label, x, y);
        rightText(g, String.valueOf(nodes.size()), x + w, y, VALUE);
        y += 11;
        int bottom = s.contentY + s.contentH - 4;
        int visible = Math.max(1, (bottom - y) / 10);
        List<Map.Entry<String, Integer>> list = new ArrayList<>(nodes.entrySet());
        int scroll = clampScroll(list.size(), visible);
        for (int i = scroll; i < list.size() && i - scroll < visible; i++) {
            Map.Entry<String, Integer> e = list.get(i);
            int ly = y + (i - scroll) * 10;
            String lv = String.valueOf(e.getValue());
            tx(g, f().plainSubstrByWidth(SbProfile.titleCase(e.getKey()), w - f().width(lv) - 8), x, ly, TEXT);
            rightText(g, lv, x + w - 4, ly, VALUE);
        }
        if (list.isEmpty()) {
            tx(g, "None", x, y, DIM);
        }
        scrollbar(g, x + w - 2, y, visible * 10, list.size(), visible);
    }

    /** The bundled corpse milestone requirements, parsed on first use (the table never changes). */
    private static List<Map<String, Integer>> corpseMilestones;

    /** The highest corpse milestone whose every requirement the looted counts meet. */
    static int corpseMilestone(Map<String, Integer> corpses) {
        List<Map<String, Integer>> milestones = corpseMilestones();
        int milestone = 0;
        for (int i = 0; i < milestones.size(); i++) {
            boolean ok = true;
            for (Map.Entry<String, Integer> e : milestones.get(i).entrySet()) {
                if (corpses.getOrDefault(e.getKey(), 0) < e.getValue()) ok = false;
            }
            if (ok) milestone = i + 1;
        }
        return milestone;
    }

    static synchronized List<Map<String, Integer>> corpseMilestones() {
        if (corpseMilestones == null) {
            List<Map<String, Integer>> out = new ArrayList<>();
            JsonObject bundled = ExtraTables.bundled();
            for (JsonElement el : bundled.has("corpse_milestones") ? bundled.getAsJsonArray("corpse_milestones") : new com.google.gson.JsonArray()) {
                Map<String, Integer> req = new LinkedHashMap<>();
                if (el.isJsonObject()) {
                    for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
                        req.put(e.getKey(), e.getValue().getAsInt());
                    }
                }
                out.add(req);
            }
            corpseMilestones = out;
        }
        return corpseMilestones;
    }

    private void drawGlacite(GuiGraphicsExtractor g, ProfileExtras.Mining m, int rx, int rw, int mx, int my) {
        int x = rx + 6;
        int w = (rw - 24) / 2;
        int y = s.contentY + 5;
        JsonObject fossils = ExtraTables.section("fossils");
        // one row step for both columns: the fossil list sets it so the page fills its box (10 to 16 px)
        int step = Math.max(10, Math.min(16, (s.contentH - 10 - 12) / Math.max(1, fossils.size() + 1)));
        title(g, "Glacite Tunnels", x, y);
        y += step + 2;
        y = s.stat2(g, x, y, w, "Mineshafts Entered", commas(m.mineshafts()), step);
        y = s.stat2(g, x, y, w, "Corpse Milestone", corpseMilestone(m.corpses()) + " / " + corpseMilestones().size(), step);
        y += step / 2;
        title(g, "Corpses Looted", x, y);
        y += step + 1;
        for (String corpse : List.of("lapis", "umber", "tungsten", "vanguard")) {
            y = s.stat2(g, x, y, w, SbProfile.titleCase(corpse), commas(m.corpses().getOrDefault(corpse, 0)), step);
        }

        int fx = x + w + 12;
        int fy = s.contentY + 5;
        Set<String> donated = new LinkedHashSet<>(m.fossils());
        title(g, "Fossils", fx, fy);
        rightText(g, donated.size() + " / " + fossils.size(), fx + w, fy, VALUE);
        fy += step + 2;
        for (Map.Entry<String, JsonElement> e : fossils.entrySet()) {
            JsonObject fo = e.getValue().isJsonObject() ? e.getValue().getAsJsonObject() : new JsonObject();
            boolean have = donated.contains(e.getKey());
            String name = fo.has("name") ? fo.get("name").getAsString() : SbProfile.titleCase(e.getKey());
            tx(g, name, fx, fy, have ? TEXT : DIM);
            rightText(g, have ? "✔" : "✘", fx + w, fy, have ? GOOD : BAD);
            if (hover(mx, my, fx, fy, w, 10) && fo.has("pet")) {
                tip(List.of(line(name, VALUE), line("Pet: " + SbProfile.titleCase(fo.get("pet").getAsString()), DIM)));
            }
            fy += step;
        }
    }

    /** SkyBlockPV's HotF Tree category: the Foraging view in one box left of the category tabs. */
    void drawForagingTree(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        treeProfile = p;
        int rw = s.contentW - 30;
        s.box(g, s.contentX, s.contentY, rw, s.contentH);
        drawForaging(g, ex.foraging, s.contentX, rw, mx, my);
    }

    private void drawForaging(GuiGraphicsExtractor g, ProfileExtras.Foraging fo, int rx, int rw, int mx, int my) {
        if (!fo.present()) {
            center(g, "No Heart of the Forest data.", rx, rw, DIM);
            return;
        }
        int x = rx + 6;
        int w = 160;
        int y = s.contentY + 5;
        long[] table = ExtraTables.tableLongs(ExtraTables.bundled().get("hotf_levels"));
        LevelTables.Level lvl = thresholdLevel(table, fo.hotfXp());
        s.bar(g, x, y, w, new ItemStack(Items.OAK_SAPLING), "Heart of the Forest", lvl, mx, my, fo.hotfXp());
        y += 32;
        title(g, "Whispers", x, y);
        rightText(g, "Available / Total", x + w, y, DIM);
        y += 14;
        y = s.stat2(g, x, y, w, "Forest", shorten(fo.forestAvailable()) + " / " + shorten(fo.forestTotal()));
        y = s.stat2(g, x, y, w, "Desert", shorten(fo.desertAvailable()) + " / " + shorten(fo.desertTotal()));
        if (!fo.treeGifts().isEmpty()) {
            y += 4;
            title(g, "Tree Gifts", x, y);
            y += 11;
            for (Map.Entry<String, Integer> e : fo.treeGifts().entrySet()) {
                y = s.stat2(g, x, y, w, SbProfile.titleCase(e.getKey()), commas(e.getValue()));
            }
        }
        int cx = rx + 6 + w + 12;
        SbpvPages.Tree tree = treeProfile == null || s.neuPage() ? null : SbpvPages.skillTree(treeProfile, 1);
        if (tree != null) {
            HotmTree.drawGrid(s, g, tree, cx, s.contentY + 5, rx + rw - 6 - cx, s.contentH - 9, mx, my);
            return;
        }
        perkList(g, "Perks", fo.nodes(), cx, s.contentY + 5, rx + rw - 6 - cx, mx, my);
    }


    private void drawBestiary(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        if (ex.bestiaryKills == null) {
            center(g, "No bestiary data on this profile.", s.contentX, s.contentW, DIM);
            return;
        }
        CompletableFuture<List<ExtraTables.BestiaryCategory>> tf = ExtraTables.bestiary();
        List<ExtraTables.BestiaryCategory> cats = ExtraTables.now(tf);
        if (cats == null) {
            center(g, tf.isDone() ? "Couldn't load bestiary data." : "Loading bestiary data" + s.dots(), s.contentX, s.contentW, tf.isDone() ? BAD : VALUE);
            return;
        }
        if (bestiaryStatsEx != ex || bestiaryStatsCats != cats) {
            computeBestiaryStats(ex, cats);
        }
        if (s.neuPage()) {
            drawNeuBestiary(g, ex, cats, mx, my);
            return;
        }
        if (s.sbpvStyle()) {
            drawSbpvBestiary(g, ex, cats, mx, my);
            return;
        }
        // Overview first, then one button per category; the list is as wide as its longest name.
        String[] catNames = bestiaryCatNames;
        int navH = s.contentH - 8;
        boolean twoCols = catNames.length * NAV_MIN_ROW > navH;
        int longest = 0;
        for (String n : catNames) {
            longest = Math.max(longest, f().width(n));
        }
        int lw = Math.min(twoCols ? 2 * (longest + 8) + 11 : longest + 16, s.contentW * 9 / 20);
        s.box(g, s.contentX, s.contentY, lw, s.contentH);
        int idx = navFit(g, catNames, s.contentX + 4, s.contentY + 4, lw - 8, navH, twoCols ? 2 : 1, mx, my);
        lastBestiaryNavBottom = navBottom;
        lastBestiaryNavWidth = twoCols ? (lw - 11) / 2 - 4 : lw - 12;

        int rx = s.contentX + lw + 6;
        int rw = s.contentW - lw - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        if (idx == 0) {
            drawBestiaryOverview(g, cats, rx, rw, mx, my);
            return;
        }
        ExtraTables.BestiaryCategory cat = cats.get(idx - 1);
        String own = "Maxed " + bestiaryCatMaxed[idx - 1] + "/" + cat.families().size() + " · Kills " + shorten(bestiaryCatKills[idx - 1]);
        title(g, f().plainSubstrByWidth(cat.name(), rw - 18 - f().width(own)), rx + 6, s.contentY + 5);
        rightText(g, own, rx + rw - 6, s.contentY + 5, VALUE);
        drawBestiaryTiles(g, ex, cat, rx + 5, s.contentY + 18, rw - 12, s.contentH - 22, mx, my);
    }

    /** The whole bestiary's totals, then every category's maxed count with a bar (a click opens it). */
    private void drawBestiaryOverview(GuiGraphicsExtractor g, List<ExtraTables.BestiaryCategory> cats, int rx, int rw, int mx, int my) {
        title(g, "Overview", rx + 6, s.contentY + 5);
        String[][] totals = {{"Milestone", String.valueOf(bestiaryTotalTiers / 10)}, {"Family Tiers", commas(bestiaryTotalTiers)},
                {"Maxed", bestiaryMaxed + "/" + bestiaryFamilies}, {"Kills", shorten(bestiaryKillsTotal)}};
        int quarter = (rw - 8) / 4;
        for (int i = 0; i < 4; i++) {
            int cx = rx + 4 + quarter * i + quarter / 2;
            fitCentered(g, totals[i][0], cx, s.contentY + 18, quarter - 2, DIM);
            fitCentered(g, totals[i][1], cx, s.contentY + 28, quarter - 2, VALUE);
        }
        int top = s.contentY + 42, avail = s.contentH - 46, n = cats.size();
        int cols = avail / ((n + 1) / 2) >= 15 ? 2 : 3;
        int rows = (n + cols - 1) / cols;
        int rowH = Math.min(34, avail / rows);
        int colW = (rw - 12 - (cols - 1) * 8) / cols;
        for (int i = 0; i < n; i++) {
            ExtraTables.BestiaryCategory c = cats.get(i);
            int x = rx + 6 + (i % cols) * (colW + 8), y = top + (i / cols) * rowH;
            int size = c.families().size(), done = bestiaryCatMaxed[i];
            boolean all = done == size;
            String count = done + "/" + size;
            tx(g, f().plainSubstrByWidth(c.name(), colW - f().width(count) - 4), x, y, TEXT);
            rightText(g, count, x + colW, y, all ? MAXED : VALUE);
            progressBar(g, x, y + 10, colW, size == 0 ? 0 : done / (double) size, all);
            if (hover(mx, my, x, y, colW, 14)) {
                tip(List.of(line(c.name(), VALUE), line("Maxed: " + count, TEXT),
                        line("Kills: " + commas(bestiaryCatKills[i]), DIM)));
            }
            int to = i + 1;
            s.hotspots.add(new ProfileViewerScreen.Hotspot(x, y, colW, 14, () -> {
                s.subView = to;
                s.pageScroll = 0;
            }));
        }
    }

    /** Text centered on {@code cx}, scaled down to {@code w} when it is wider. */
    private void fitCentered(GuiGraphicsExtractor g, String str, int cx, int y, int w, int color) {
        float sc = Math.min(1f, w / (float) Math.max(1, f().width(str)));
        g.pose().pushMatrix();
        g.pose().translate(cx - f().width(str) * sc / 2f, y);
        g.pose().scale(sc, sc);
        tx(g, str, 0, 0, color);
        g.pose().popMatrix();
    }

    /** One line of the tile grid: a sub category's name, or {@code count} families from {@code from}. */
    private record TileLine(String group, int from, int count) {
    }

    private ExtraTables.BestiaryCategory tilesFor;
    private int tilesW, tilesH;
    private List<TileLine> tileLines = List.of();
    /** {width, height, columns} of a tile as last drawn (the testkit reads it). */
    private final int[] bestiaryTile = new int[3];

    private static List<TileLine> tileLines(ExtraTables.BestiaryCategory cat, int cols) {
        List<TileLine> out = new ArrayList<>();
        String group = null;
        int from = 0, i = 0;
        for (ExtraTables.BestiaryFamily fam : cat.families()) {
            boolean header = fam.group() != null && !fam.group().equals(group);
            if (i > from && (header || i - from == cols)) {
                out.add(new TileLine(null, from, i - from));
                from = i;
            }
            if (header) {
                group = fam.group();
                out.add(new TileLine(group, i, 0));
            }
            i++;
        }
        if (i > from) out.add(new TileLine(null, from, i - from));
        return out;
    }

    /** The largest tiles that show the whole category in the box; only a category too big for 22 px tiles scrolls.
     *  Fishing and Critter Safari split into their sub categories: a short name line, then that group's mobs. */
    private void layoutTiles(ExtraTables.BestiaryCategory cat, int w, int h) {
        int size = 72;
        List<TileLine> lines;
        long headers;
        int cols, mobRows;
        while (true) {
            cols = Math.max(1, w / size);
            lines = tileLines(cat, cols);
            headers = lines.stream().filter(l -> l.group() != null).count();
            mobRows = (int) (lines.size() - headers);
            if (size <= 22 || headers * 11 + (long) mobRows * size <= h) break;
            size -= 2;
        }
        bestiaryTile[0] = Math.min(w / cols, size * 3 / 2);
        bestiaryTile[1] = Math.max(size, Math.min((int) (h - headers * 11) / Math.max(1, mobRows), bestiaryTile[0] + 10));
        bestiaryTile[2] = cols;
        tileLines = lines;
        tilesFor = cat;
        tilesW = w;
        tilesH = h;
    }

    private void drawBestiaryTiles(GuiGraphicsExtractor g, ProfileExtras ex, ExtraTables.BestiaryCategory cat, int x, int y, int w,
                                   int h, int mx, int my) {
        if (tilesFor != cat || tilesW != w || tilesH != h) layoutTiles(cat, w, h);
        int cw = bestiaryTile[0], ch = bestiaryTile[1], n = tileLines.size();
        int fromEnd = 0, used = 0;
        while (fromEnd < n) {
            used += tileLines.get(n - 1 - fromEnd).group() != null ? 11 : ch;
            if (used > h) break;
            fromEnd++;
        }
        int visible = Math.max(1, fromEnd);
        int scroll = clampScroll(n, visible);
        int startX = x + (w - bestiaryTile[2] * cw) / 2;
        int iy = y + (fromEnd == n ? (h - used) / 2 : 0);
        for (int l = scroll; l < n; l++) {
            TileLine line = tileLines.get(l);
            int height = line.group() != null ? 11 : ch;
            if (iy + height > y + h) break;
            if (line.group() != null) tx(g, line.group(), startX + 2, iy + 2, ACCENT);
            for (int i = 0; i < line.count(); i++) {
                bestiaryTileAt(g, ex, cat.families().get(line.from() + i), startX + i * cw, iy, cw, ch, mx, my);
            }
            iy += height;
        }
        scrollbar(g, x + w - 2, y, h, n, visible);
    }

    private void bestiaryTileAt(GuiGraphicsExtractor g, ProfileExtras ex, ExtraTables.BestiaryFamily fam, int x, int y, int w,
                                int h, int mx, int my) {
        long k = familyKills(ex, fam);
        int[] tiers = fam.tiers();
        int tier = countAtOrBelow(tiers, k);
        boolean isMaxed = tiers.length > 0 && tier >= tiers.length;
        ItemStack icon = k == 0 ? new ItemStack(McItems.GRAY_DYE) : familyIcon(fam);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0x30000000);
        g.outline(x + 1, y + 1, w - 2, h - 2, isMaxed ? MAXED : (ACCENT & 0xFFFFFF) | 0x50000000);
        boolean named = h >= 40 && f().width(fam.name()) * 0.6f <= w - 6;
        boolean info = h >= 31 && w >= 28;
        int text = (named ? 9 : 0) + (info ? 9 : 0);
        float sc = Math.max(1f, Math.min(3f, (float) Math.floor(Math.min(w - 6, h - text - 6) / 8f) / 2f));
        int side = Math.round(16 * sc);
        g.pose().pushMatrix();
        g.pose().translate(x + (w - side) / 2, y + 2 + Math.max(0, (h - text - 4 - side) / 2));
        g.pose().scale(sc, sc);
        g.item(icon, 0, 0);
        if (!info) g.itemDecorations(f(), icon, 0, 0, (isMaxed ? "§6" : "§f") + tier);
        g.pose().popMatrix();
        int ty = y + h - text - 2;
        if (named) {
            fitCentered(g, fam.name(), x + w / 2, ty, w - 6, TEXT);
            ty += 9;
        }
        if (info) {
            String full = "T" + tier + " · " + shorten(k);
            fitCentered(g, f().width(full) * 0.7f <= w - 6 ? full : "T" + tier, x + w / 2, ty, w - 6, isMaxed ? MAXED : VALUE);
        }
        if (hover(mx, my, x, y, w, h)) {
            List<Component> t = new ArrayList<>();
            t.add(line(fam.name(), VALUE));
            t.add(line("Tier: " + tier + " / " + tiers.length, TEXT));
            if (isMaxed || tiers.length == 0) {
                t.add(line("Kills: " + commas(k) + (isMaxed ? "  MAXED" : ""), isMaxed ? MAXED : TEXT));
            } else {
                t.add(line("Kills: " + commas(k) + " / " + commas(tiers[tiers.length - 1]), TEXT));
                t.add(line("Next tier: " + commas(k) + " / " + commas(tiers[tier]), DIM));
            }
            tip(t);
        }
    }

    private final Map<ExtraTables.BestiaryCategory, ItemStack> categoryIcons = new IdentityHashMap<>();

    /** NEU Classic's Bestiary page (BestiaryPage): the category cells over 350 px from 30, 10, the families 9 a row in the left 240 px, and Milestone, Families Found and Completed with bars from 280, 50 (110 wide). */
    private void drawNeuBestiary(GuiGraphicsExtractor g, ProfileExtras ex, List<ExtraTables.BestiaryCategory> cats, int mx, int my) {
        int l = s.panelX, t = s.panelY, n = cats.size(), step = (int) (350f / (n - 1 + 0.0000001f));
        s.subView = Math.max(0, Math.min(s.subView, n - 1));
        for (int i = 0; i < n; i++) {
            final int idx = i;
            ExtraTables.BestiaryCategory c = cats.get(i);
            int cx = l + 30 + step * i, cy = t + 10;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, i == s.subView ? PvStyleChrome.NEU_INV_TAB_ON : PvStyleChrome.NEU_INV_TAB, cx, cy, 20, 20);
            g.item(categoryIcons.computeIfAbsent(c, k -> k.texture() != null ? LegacyItems.skull(k.texture(), null) : ItemIcons.forItem(k.icon())), cx + 2, cy + 2);
            if (hover(mx, my, cx, cy, 20, 20)) {
                tip(List.of(line(c.name(), 0xFFAAAAAA)));
            }
            s.hotspots.add(new ProfileViewerScreen.Hotspot(cx, cy, 20, 20, () -> s.subView = idx));
        }
        neuAligned(g, "Milestone: ", 0xFFFF5555, "§7" + bestiaryTotalTiers / 10.0, l + 280, t + 50, 110);
        ExtraTables.BestiaryCategory cat = cats.get(s.subView);
        int total = cat.families().size(), found = 0, done = 0;
        for (int i = 0; i < total; i++) {
            ExtraTables.BestiaryFamily fam = cat.families().get(i);
            long k = familyKills(ex, fam);
            int[] tiers = fam.tiers();
            int tier = countAtOrBelow(tiers, k);
            boolean maxed = tiers.length > 0 && tier >= tiers.length;
            found += k > 0 ? 1 : 0;
            done += maxed ? 1 : 0;
            if (i >= 45) {
                continue;
            }
            int x = l + 29 + 26 * (i % 9), y = t + 47 + 37 * (i / 9);
            g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_INV_TAB, x, y, 20, 20);
            g.item(familyIcon(fam), x + 2, y + 2);
            s.centeredIn(g, String.valueOf(tier), x, 20, y + 26, maxed ? 0xFFFFAA00 : 0xFF808080);
            if (hover(mx, my, x + 2, y + 2, 16, 16)) {
                tip(List.of(line(fam.name() + " " + tier, 0xFFAAAAAA), line("Kills: " + commas(k), 0xFF55FF55),
                        line("Tier: " + tier + " / " + tiers.length, 0xFFAAAAAA)));
            }
        }
        neuAligned(g, "Families Found:", 0xFFFF5555, (found == total ? "§6" : "§7") + found + "/" + total, l + 280, t + 70, 110);
        ScreenChrome.progress(g, l + 280, t + 80, 112, 4, total == 0 ? 0 : found / (float) total, found == total ? MAXED : ACCENT);
        neuAligned(g, "Families Completed:", 0xFFFF5555, (done == total ? "§6" : "§7") + done + "/" + total, l + 280, t + 90, 110);
        ScreenChrome.progress(g, l + 280, t + 100, 112, 4, total == 0 ? 0 : done / (float) total, done == total ? MAXED : ACCENT);
    }

    static long familyKills(ProfileExtras ex, ExtraTables.BestiaryFamily fam) {
        long k = 0;
        for (String mob : fam.mobs()) {
            k += ex.bestiaryKills.getOrDefault(mob, 0L);
        }
        return k;
    }

    static int countAtOrBelow(int[] thresholds, long amount) {
        int n = 0;
        for (int t : thresholds) {
            if (amount >= t) {
                n++;
            }
        }
        return n;
    }

    // The Bestiary page's category names and whole-bestiary totals, worked out once per (profile extras, category
    // list) instead of every frame.
    private ProfileExtras bestiaryStatsEx;
    private List<ExtraTables.BestiaryCategory> bestiaryStatsCats;
    private String[] bestiaryCatNames = new String[0];
    private int bestiaryTotalTiers;
    private int bestiaryMaxed;
    private int bestiaryFamilies;
    private long bestiaryKillsTotal;
    private int[] bestiaryCatMaxed = new int[0];
    private long[] bestiaryCatKills = new long[0];

    private void computeBestiaryStats(ProfileExtras ex, List<ExtraTables.BestiaryCategory> cats) {
        int totalTiers = 0;
        int maxed = 0;
        int families = 0;
        long kills = 0;
        for (long k : ex.bestiaryKills.values()) {
            kills += k;
        }
        String[] names = new String[cats.size() + 1];
        names[0] = "Overview";
        bestiaryCatMaxed = new int[cats.size()];
        bestiaryCatKills = new long[cats.size()];
        for (int i = 0; i < cats.size(); i++) {
            ExtraTables.BestiaryCategory c = cats.get(i);
            names[i + 1] = c.name();
            for (ExtraTables.BestiaryFamily fam : c.families()) {
                families++;
                int tier = countAtOrBelow(fam.tiers(), familyKills(ex, fam));
                totalTiers += tier;
                if (fam.tiers().length > 0 && tier >= fam.tiers().length) {
                    maxed++;
                    bestiaryCatMaxed[i]++;
                }
                bestiaryCatKills[i] += familyKills(ex, fam);
            }
        }
        bestiaryCatNames = names;
        bestiaryTotalTiers = totalTiers;
        bestiaryMaxed = maxed;
        bestiaryFamilies = families;
        bestiaryKillsTotal = kills;
        bestiaryStatsEx = ex;
        bestiaryStatsCats = cats;
    }

    private final Map<ExtraTables.BestiaryFamily, ItemStack> familyIcons = new IdentityHashMap<>();

    private ItemStack familyIcon(ExtraTables.BestiaryFamily fam) {
        return familyIcons.computeIfAbsent(fam, f -> {
            if (f.texture() != null) return LegacyItems.skull(f.texture(), null);
            return ItemIcons.forItem(f.icon());
        });
    }


    private void drawCrimson(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        ProfileExtras.Crimson c = ex.crimson;
        if (!c.present()) {
            center(g, "No Crimson Isle data on this profile.", s.contentX, s.contentW, DIM);
            return;
        }
        JsonObject tables = ExtraTables.section("crimson_isle");
        if (s.neuPage()) {
            drawNeuCrimson(g, c, tables, mx, my);
            return;
        }
        int colW = (s.contentW - 12) / 3;
        int x0 = s.contentX;

        // Reputation
        s.box(g, x0, s.contentY, colW, s.contentH);
        int x = x0 + 6;
        int w = colW - 12;
        int y = s.contentY + 5;
        title(g, "Reputation", x, y);
        y += 12;
        JsonObject factionNames = tables.has("faction_names") ? tables.getAsJsonObject("faction_names") : new JsonObject();
        String faction = c.selectedFaction().isEmpty() ? "None"
                : factionNames.has(c.selectedFaction()) ? factionNames.get(c.selectedFaction()).getAsString() : SbProfile.titleCase(c.selectedFaction());
        y = s.stat2(g, x, y, w, "Faction", faction);
        y += 2;
        int[] reps = {c.magesRep(), c.barbariansRep()};
        String[] names = {"Mage", "Barbarian"};
        int[] colors = {0xFFAA00AA, 0xFFFF5555};
        for (int i = 0; i < 2; i++) {
            // the rank sits on the same row as its number: name left, "number  rank" right
            String rank = ExtraTables.threshold(tables.get("faction_reputation"), "name", reps[i]);
            tx(g, names[i], x, y, colors[i]);
            rightText(g, rank, x + w, y, DIM);
            rightText(g, commas(reps[i]), x + w - s.font().width(rank) - 6, y, VALUE);
            y += 11;
        }
        int best = Math.max(reps[0], reps[1]);
        String highest = "None";
        JsonObject req = tables.has("kuudra_requirements") ? tables.getAsJsonObject("kuudra_requirements") : new JsonObject();
        JsonObject kNames = tables.has("kuudra_names") ? tables.getAsJsonObject("kuudra_names") : new JsonObject();
        int bestReq = -1;
        for (Map.Entry<String, JsonElement> e : req.entrySet()) {
            int r = e.getValue().getAsInt();
            if (r <= best && r > bestReq) {
                bestReq = r;
                highest = kNames.has(e.getKey()) ? kNames.get(e.getKey()).getAsString() : SbProfile.titleCase(e.getKey());
            }
        }
        y = s.stat2(g, x, y, w, "Kuudra Unlocked", highest);
        y += 6;
        title(g, "Matriarch", x, y);
        y += 12;
        y = s.stat2(g, x, y, w, "Pearls Collected", commas(c.matriarchPearls()));
        s.stat2(g, x, y, w, "Last Attempt", date(c.matriarchLastAttempt()));

        // Kuudra
        int kx0 = x0 + colW + 6;
        s.box(g, kx0, s.contentY, colW, s.contentH);
        x = kx0 + 6;
        y = s.contentY + 5;
        title(g, "Kuudra", x, y);
        y += 12;
        int total = 0;
        long collection = 0;
        int tierIndex = 0;
        int bestWave = 0;
        for (Map.Entry<String, Integer> e : c.kuudraCompletions().entrySet()) {
            tierIndex++;
            total += e.getValue();
            collection += (long) e.getValue() * tierIndex;
            int wave = c.kuudraHighestWave().getOrDefault(e.getKey(), 0);
            bestWave = Math.max(bestWave, wave);
            String name = kNames.has(e.getKey()) ? kNames.get(e.getKey()).getAsString() : SbProfile.titleCase(e.getKey());
            int ly = y;
            y = s.stat2(g, x, y, w, name, commas(e.getValue()));
            if (hover(mx, my, x, ly, w, 10)) {
                tip(List.of(line(name + " Kuudra", VALUE), line("Completions: " + commas(e.getValue()), TEXT),
                        line("Highest Wave: " + commas(wave), DIM)));
            }
        }
        y += 4;
        y = s.stat2(g, x, y, w, "Total Runs", commas(total));
        long[] colTiers = ExtraTables.tableLongs(tables.get("kuudra_collection"));
        y = s.stat2(g, x, y, w, "Collection", commas(collection));
        y = s.stat2(g, x, y, w, "Collection Tier", countAtOrBelow(colTiers, collection) + " / " + colTiers.length);
        s.stat2(g, x, y, w, "Highest Wave", commas(bestWave));

        // Dojo
        int dx0 = kx0 + colW + 6;
        int dw = s.contentX + s.contentW - dx0;
        s.box(g, dx0, s.contentY, dw, s.contentH);
        x = dx0 + 6;
        w = dw - 12;
        y = s.contentY + 5;
        title(g, "Dojo", x, y);
        y += 12;
        JsonObject dojoNames = tables.has("dojo_names") ? tables.getAsJsonObject("dojo_names") : new JsonObject();
        int points = 0;
        boolean anyDojo = false;
        for (Map.Entry<String, Integer> e : c.dojoPoints().entrySet()) {
            int pts = e.getValue();
            String name = dojoNames.has(e.getKey()) ? dojoNames.get(e.getKey()).getAsString() : SbProfile.titleCase(e.getKey());
            String grade = pts < 0 ? "-" : ExtraTables.threshold(tables.get("dojo_grades"), "grade", pts);
            tx(g, name, x, y, pts < 0 ? DIM : TEXT);
            String val = pts < 0 ? "-" : commas(pts);
            rightText(g, grade, x + w, y, gradeColor(grade));
            rightText(g, val, x + w - 12, y, VALUE);
            if (pts >= 0) {
                anyDojo = true;
                points += pts;
                int time = c.dojoTimes().getOrDefault(e.getKey(), -1);
                if (hover(mx, my, x, y, w, 10)) {
                    tip(List.of(line("Test of " + name, VALUE), line("Points: " + commas(pts) + " (" + grade + ")", TEXT),
                            line("Time: " + (time < 0 ? "-" : String.format(Locale.ROOT, "%.1fs", time / 1000.0)), DIM)));
                }
            }
            y += 10;
        }
        y += 4;
        y = s.stat2(g, x, y, w, "Total Points", anyDojo ? commas(points) : "-");
        s.stat2(g, x, y, w, "Belt", anyDojo ? ExtraTables.threshold(tables.get("dojo_belts"), "belt", points) : "None");
    }

    /** The renderAlignedString: the label at x, the value flush right at x + w; when "label value" is w or wider, the reference
     *  draws it as one line centered on x + w / 2 instead. */
    private void neuAligned(GuiGraphicsExtractor g, String label, int labelColor, String value, int x, int y, int w) {
        int lw = f().width(label), all = lw + f().width(" ") + f().width(value);
        if (all >= w) {
            int lx = x + (w - all) / 2;
            tx(g, label, lx, y, labelColor);
            rightText(g, value, lx + all, y, 0xFFFFFFFF);
            return;
        }
        tx(g, label, x, y, labelColor);
        rightText(g, value, x + w, y, 0xFFFFFFFF);
    }

    /** NEU Classic's Crimson Isle page (CrimsonIslePage): Kuudra on the left (30 apart from 8/23, 30; total runs at 180), Dojo in the middle (lines from 146, 30), Faction Reputation top right and the Last Matriarch Attempt under it (both from 290, 130 wide). */
    private void drawNeuCrimson(GuiGraphicsExtractor g, ProfileExtras.Crimson c, JsonObject tables, int mx, int my) {
        int l = s.panelX, t = s.panelY;
        JsonObject kNames = tables.has("kuudra_names") ? tables.getAsJsonObject("kuudra_names") : new JsonObject();
        s.centeredIn(g, "Kuudra Stats", l + 28, 100, t + 14, 0xFFFF5555);
        int total = 0;
        for (int n : c.kuudraCompletions().values()) {
            total += n;
        }
        if (total == 0) {
            tx(g, "No kuudra stats found!", l + 15, t + 101, 0xFFFF5555);
        } else {
            int y = t + 30; // the five tiers, in KUUDRA_IDS order
            for (Map.Entry<String, Integer> e : c.kuudraCompletions().entrySet()) {
                int wave = c.kuudraHighestWave().getOrDefault(e.getKey(), 0);
                g.item(NEU_KUUDRA_KEY, l + 8, y - 4);
                String name = kNames.has(e.getKey()) ? kNames.get(e.getKey()).getAsString() : SbProfile.titleCase(e.getKey());
                neuAligned(g, name + ": ", 0xFFFF5555, commas(e.getValue()), l + 23, y, 110);
                neuAligned(g, "Highest Wave: ", 0xFFFF5555, wave != 0 ? String.valueOf(wave) : "N/A", l + 23, y + 12, 110);
                y += 30;
            }
            neuAligned(g, "Total runs: ", 0xFFFF5555, commas(total), l + 23, t + 180, 110);
        }
        s.centeredIn(g, "Dojo Stats", l + 161, 100, t + 14, 0xFFFFFF55);
        JsonObject dojoNames = tables.has("dojo_names") ? tables.getAsJsonObject("dojo_names") : new JsonObject();
        int points = 0, y = t + 30;
        for (Map.Entry<String, Integer> e : c.dojoPoints().entrySet()) {
            int pts = Math.max(0, e.getValue());
            points += pts;
            String name = dojoNames.has(e.getKey()) ? dojoNames.get(e.getKey()).getAsString() : SbProfile.titleCase(e.getKey());
            neuAligned(g, name + ": ", 0xFFFFAA00, pts + " (" + ExtraTables.threshold(tables.get("dojo_grades"), "grade", pts) + ")", l + 146, y, 130);
            y += 12;
        }
        neuAligned(g, "Points: ", 0xFFAAAAAA, commas(points), l + 146, y + 10, 130);
        neuAligned(g, "Rank: ", 0xFFAAAAAA, ExtraTables.threshold(tables.get("dojo_belts"), "belt", points), l + 146, y + 22, 130);
        s.centeredIn(g, "Faction Reputation", l + 303, 100, t + 14, 0xFFAA00AA);
        JsonObject factionNames = tables.has("faction_names") ? tables.getAsJsonObject("faction_names") : new JsonObject();
        String f = c.selectedFaction();
        neuAligned(g, "Faction: ", 0xFF55FF55, f.isEmpty() ? "N/A" : factionNames.has(f) ? factionNames.get(f).getAsString() : SbProfile.titleCase(f),
                l + 290, t + 30, 130);
        int mageY = t + 42 + (f.equals("mages") || f.isEmpty() ? 0 : 24), barbY = t + 42 + (f.equals("barbarians") ? 0 : 24);
        neuAligned(g, "Mage Reputation: ", 0xFFAA00AA, String.valueOf(c.magesRep()), l + 290, mageY, 130);
        neuAligned(g, "Title: ", 0xFFAA00AA, ExtraTables.threshold(tables.get("faction_reputation"), "name", c.magesRep()), l + 290, mageY + 12, 130);
        neuAligned(g, "Barbarian Reputation: ", 0xFFFF5555, String.valueOf(c.barbariansRep()), l + 290, barbY, 130);
        neuAligned(g, "Title: ", 0xFFFF5555, ExtraTables.threshold(tables.get("faction_reputation"), "name", c.barbariansRep()), l + 290, barbY + 12, 130);
        s.centeredIn(g, "Last Matriarch Attempt", l + 303, 100, t + 104, 0xFFFFAA00);
        if (c.matriarchLastAttempt() <= 0) {
            tx(g, "No attempts found!", l + 290, t + 119, 0xFFFF5555);
        } else {
            neuAligned(g, "Heavy Pearls Acquired: ", 0xFFFFAA00, commas(c.matriarchPearls()), l + 290, t + 119, 130);
            neuAligned(g, "Last Attempt: ", 0xFFFFAA00, date(c.matriarchLastAttempt()), l + 290, t + 131, 130);
        }
    }

    private static final ItemStack NEU_KUUDRA_KEY = new ItemStack(Items.TRIPWIRE_HOOK);

    private static int gradeColor(String grade) {
        return switch (grade) {
            case "S" -> 0xFFFFAA00;
            case "A" -> 0xFFFF55FF;
            case "B" -> 0xFF5555FF;
            case "C", "D" -> 0xFF55FF55;
            case "F" -> 0xFFFF5555;
            default -> DIM;
        };
    }


    // The Museum page's category list, button labels and per-category item lists, built once per (museum view,
    // tables) rather than every frame.
    private MuseumView museumKeyView;
    private ExtraTables.MuseumTables museumKeyTables;
    private List<String> museumCatIds = List.of();
    private String[] museumCatLabels = new String[0];
    private final Map<String, List<ItemStack>> museumStacks = new HashMap<>();

    private static final MuseumView NO_MUSEUM = new MuseumView(0, false, Map.of(), Set.of(), List.of());
    private final SbpvMuseum sbpvMuseum;

    /** The SkyBlockPV styles' Museum: it draws its own loading and error cells; a museum nobody may read is an empty one. */
    private void drawSbpvMuseum(GuiGraphicsExtractor g, SbProfile p, CompletableFuture<ProfileViewerApi.AuxResult> fut, int mx, int my) {
        MuseumView view = null;
        int state = SbpvMuseum.LOADING;
        if (fut.isCompletedExceptionally()) {
            state = SbpvMuseum.ERROR;
        } else if (fut.isDone()) {
            ProfileViewerApi.AuxResult res = fut.getNow(null);
            JsonObject member = res == null || res.data() == null ? null : SbProfile.asObj(res.data().get(ProfileViewerApi.dashless(p.member)));
            CompletableFuture<MuseumView> vf = member == null ? null : museumView(member);
            view = vf == null ? NO_MUSEUM : ExtraTables.now(vf);
            state = view != null ? SbpvMuseum.READY : vf.isDone() ? SbpvMuseum.ERROR : SbpvMuseum.LOADING;
        }
        sbpvMuseum.draw(g, state, view, mx, my);
    }

    private void drawMuseum(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        CompletableFuture<ProfileViewerApi.AuxResult> fut = aux(ProfileViewerApi.AuxKind.MUSEUM, p.profileId);
        if (s.sbpvStyle()) {
            drawSbpvMuseum(g, p, fut, mx, my);
            return;
        }
        if (!fut.isDone()) {
            center(g, "Loading museum" + s.dots(), s.contentX, s.contentW, VALUE);
            return;
        }
        if (fut.isCompletedExceptionally()) {
            String msg = "";
            try {
                fut.join();
            } catch (Exception e) {
                msg = ProfileViewerApi.messageFor(e);
            }
            auxError(g, "Couldn't load the museum.", msg, ProfileViewerApi.AuxKind.MUSEUM, p.profileId, mx, my);
            return;
        }
        ProfileViewerApi.AuxResult res = fut.getNow(null);
        JsonObject member = res == null || res.data() == null ? null : SbProfile.asObj(res.data().get(ProfileViewerApi.dashless(p.member)));
        if (member == null) {
            center(g, "Museum API is disabled or nothing is donated.", s.contentX, s.contentW, DIM);
            return;
        }
        CompletableFuture<MuseumView> vf = museumView(member);
        MuseumView view = ExtraTables.now(vf);
        if (view == null) {
            center(g, vf.isDone() ? "Couldn't decode the museum items." : "Decoding items" + s.dots(), s.contentX, s.contentW, vf.isDone() ? BAD : VALUE);
            return;
        }
        ExtraTables.MuseumTables tables = ExtraTables.now(ExtraTables.museum());

        if (museumKeyView != view || museumKeyTables != tables) {
            List<String> ids = new ArrayList<>();
            if (tables != null) {
                ids.addAll(tables.categories().keySet());
                ids.remove("special");
            } else {
                ids.add("all");
            }
            ids.add("special");
            String[] labels = new String[ids.size()];
            for (int i = 0; i < labels.length; i++) {
                String id = ids.get(i);
                Integer max = tables == null ? null : tables.maxValues().get(id);
                labels[i] = SbProfile.titleCase(id) + " " + countDonated(view, tables, id) + (max != null && !id.equals("special") ? "/" + max : "");
            }
            museumCatIds = ids;
            museumCatLabels = labels;
            museumStacks.clear();
            museumKeyView = view;
            museumKeyTables = tables;
        }
        List<String> catIds = museumCatIds;
        if (s.neuPage()) {
            drawNeuMuseum(g, view, tables, mx, my);
            return;
        }

        int lw = 140;
        s.box(g, s.contentX, s.contentY, lw, s.contentH);
        int x = s.contentX + 6;
        int w = lw - 12;
        int y = s.contentY + 5;
        title(g, "Museum", x, y);
        y += 12;
        y = s.stat2(g, x, y, w, "Value", shorten(view.value()));
        y = s.stat2(g, x, y, w, "Appraised", view.appraised() ? "Yes" : "No");
        y = s.stat2(g, x, y, w, "Donated", commas(view.items().size()));
        y = s.stat2(g, x, y, w, "Special", commas(view.special().size()));
        if (!view.borrowing().isEmpty()) {
            y = s.stat2(g, x, y, w, "Borrowing", commas(view.borrowing().size()));
        }
        y += 4;
        s.subView = Math.max(0, Math.min(s.subView, catIds.size() - 1));
        for (int i = 0; i < catIds.size(); i++) {
            String label = museumCatLabels[i];
            final int idx = i;
            if (y + 16 > s.contentY + s.contentH) break;
            s.button(g, x, y, w, 15, label, mx, my, i == s.subView, () -> {
                s.subView = idx;
                s.pageScroll = 0;
            });
            y += 17;
        }

        int rx = s.contentX + lw + 6;
        int rw = s.contentW - lw - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        String cat = catIds.get(s.subView);
        List<ItemStack> stacks = museumStacks.computeIfAbsent(cat, c -> {
            List<ItemStack> out = new ArrayList<>();
            if (c.equals("special")) {
                out.addAll(view.special());
            } else if (tables == null) {
                for (List<ItemStack> l : view.items().values()) {
                    out.addAll(l);
                }
            } else {
                for (String id : tables.categories().getOrDefault(c, List.of())) {
                    List<ItemStack> l = view.items().get(id);
                    if (l != null) {
                        out.addAll(l);
                    }
                }
            }
            return out;
        });
        title(g, SbProfile.titleCase(cat), rx + 6, s.contentY + 5);
        rightText(g, stacks.size() + " items", rx + rw - 8, s.contentY + 5, VALUE);
        if (stacks.isEmpty()) {
            center(g, "Nothing donated.", rx, rw, DIM);
            return;
        }
        int cell = 26;
        int cols = Math.max(1, (rw - 16) / cell);
        int visible = Math.max(1, (s.contentH - 24) / cell);
        int top = s.contentY + 18 + Math.max(0, (s.contentH - 24 - visible * cell) / 2);
        int rows = (stacks.size() + cols - 1) / cols;
        int scroll = clampScroll(rows, visible);
        int startX = rx + (rw - cols * cell) / 2;
        for (int i = scroll * cols; i < stacks.size(); i++) {
            int row = i / cols - scroll;
            if (row >= visible) break;
            s.slotBig(g, startX + (i % cols) * cell, top + row * cell, cell, stacks.get(i), mx, my);
        }
        scrollbar(g, rx + rw - 5, top, visible * cell, rows, visible);
    }

    private static final String[] NEU_MUSEUM_CATS = {"weapons", "armor", "rarities", "special"};
    private static final String[] NEU_MUSEUM_NAMES = {"Weapons", "Armor Sets", "Rarities", "Special Items"};
    private static final String NEU_RARITIES_SKULL = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODZhZGRiZDVkZWRhZDQwOTk5NDczYmU0YTdmNDhmNjIzNmE3OWEwZGNlOTcxYjVkYmQ3MzcyMDE0YWUzOTRkIn19fQ";
    private ItemStack[] neuMuseumIcons;

    /** NEU Classic's Museum page (MuseumPage): value and donation bars down the left, the four category cells at 16 + 34 i, 172, a 4-row chest centered on 251, 101 with 7 items a row (28 a page, a missing one as gray dye) and page arrows at 34. */
    private void drawNeuMuseum(GuiGraphicsExtractor g, MuseumView view, ExtraTables.MuseumTables tables, int mx, int my) {
        int l = s.panelX, t = s.panelY;
        if (neuMuseumIcons == null) {
            neuMuseumIcons = new ItemStack[]{new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.DIAMOND_CHESTPLATE),
                    LegacyItems.skull(NEU_RARITIES_SKULL, Component.literal("Rarities")), new ItemStack(Items.CAKE)};
        }
        s.subView = Math.max(0, Math.min(s.subView, 3));
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            int cx = l + 16 + 34 * i, cy = t + 172, o = i == s.subView ? 1 : 0;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, o == 1 ? PvStyleChrome.NEU_INV_TAB_ON : PvStyleChrome.NEU_INV_TAB, cx, cy, 20, 20);
            g.item(neuMuseumIcons[i], cx + 2 + o, cy + 2 + o);
            g.itemDecorations(f(), neuMuseumIcons[i], cx + 2 + o, cy + 2 + o, String.valueOf(i + 1));
            if (hover(mx, my, cx, cy, 20, 20)) {
                tip(List.of(line(NEU_MUSEUM_NAMES[i], 0xFFFFAA00)));
            }
            s.hotspots.add(new ProfileViewerScreen.Hotspot(cx, cy, 20, 20, () -> {
                s.subView = idx;
                s.pageScroll = 0;
            }));
        }
        neuAligned(g, "Museum Value", 0xFFFFAA00, shorten(view.value()), l + 21, t + 25, 114);
        int weapons = countDonated(view, tables, "weapons"), armor = countDonated(view, tables, "armor"),
                rarities = countDonated(view, tables, "rarities");
        int[] donated = {weapons + armor + rarities, weapons, armor, rarities};
        String[] labels = {"Total Donations", "Weapons Donated", "Armor Donated", "Rarities Donated"}, keys = {"total", "weapons", "armor", "rarities"};
        for (int i = 0; i < 4; i++) {
            int y = t + 45 + 25 * i;
            neuAligned(g, labels[i], 0xFF5555FF, String.valueOf(donated[i]), l + 21, y, 114);
            Integer max = tables == null ? null : tables.maxValues().get(keys[i]);
            ScreenChrome.progress(g, l + 20, y + 10, 116, 4, max == null || max <= 0 ? 0 : Math.min(1f, donated[i] / (float) max), ACCENT);
        }
        neuAligned(g, "Special Items Donated", 0xFF5555FF, String.valueOf(view.special().size()), l + 21, t + 145, 114);
        String cat = NEU_MUSEUM_CATS[s.subView];
        s.centeredIn(g, NEU_MUSEUM_NAMES[s.subView], l + 201, 100, t + 14, 0xFF404040);
        int h = 4 * 18 + 17, x = l + 251 - 88, y = t + 101 - (h + 7) / 2;
        g.blit(RenderPipelines.GUI_TEXTURED, ProfileViewerScreen.CHEST_TEXTURE, x, y, 0f, 0f, 176, h, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, ProfileViewerScreen.CHEST_TEXTURE, x, y + h, 0f, 215f, 176, 7, 256, 256);
        List<ItemStack> stacks = museumStacks.computeIfAbsent("neu:" + cat, c -> neuMuseumStacks(cat, view, tables));
        int pages = Math.max(1, (stacks.size() + 27) / 28);
        s.pageScroll = Math.max(0, Math.min(s.pageScroll, pages - 1));
        int page = s.pageScroll;
        if (page > 0) {
            neuArrow(g, "<", l + 251 - 12, t + 34, -1, mx, my);
        }
        if (page < pages - 1) {
            neuArrow(g, ">", l + 251, t + 34, 1, mx, my);
        }
        for (int i = page * 28, end = Math.min(stacks.size(), i + 28); i < end; i++) {
            int k = i - page * 28;
            s.slotItem(g, x + 25 + (k % 7) * 18, t + 70 + (k / 7) * 18, stacks.get(i), mx, my);
        }
    }

    private void neuArrow(GuiGraphicsExtractor g, String arrow, int x, int y, int step, int mx, int my) {
        tx(g, arrow, x + 3, y + 4, hover(mx, my, x, y, 12, 16) ? 0xFFFFFF55 : 0xFFFFFFFF);
        s.hotspots.add(new ProfileViewerScreen.Hotspot(x, y, 12, 16, () -> s.pageScroll += step));
    }

    /** A museum category in the reference order: every item the repo lists (the first donated copy, else a gray dye named for
     *  it), or for Special Items every donated one. */
    private static List<ItemStack> neuMuseumStacks(String cat, MuseumView view, ExtraTables.MuseumTables tables) {
        if (cat.equals("special")) {
            return view.special();
        }
        List<ItemStack> out = new ArrayList<>();
        for (String id : tables == null ? List.<String>of() : tables.categories().getOrDefault(cat, List.of())) {
            List<ItemStack> got = view.items().get(id);
            if (got != null && !got.isEmpty()) {
                out.add(got.get(0));
            } else {
                ItemStack missing = new ItemStack(McItems.GRAY_DYE);
                missing.set(DataComponents.CUSTOM_NAME, Component.literal(SbProfile.titleCase(id) + " (Missing)").withStyle(ChatFormatting.RED));
                out.add(missing);
            }
        }
        return out;
    }

    private static int countDonated(MuseumView view, ExtraTables.MuseumTables tables, String cat) {
        if (cat.equals("special")) return view.special().size();
        if (tables == null) return view.items().size();
        int n = 0;
        for (String id : tables.categories().getOrDefault(cat, List.of())) {
            if (view.items().containsKey(id)) {
                n++;
            }
        }
        return n;
    }

    private void auxError(GuiGraphicsExtractor g, String headline, String detail, ProfileViewerApi.AuxKind kind, String id, int mx, int my) {
        int y = s.contentY + s.contentH / 2 - 20;
        s.centeredIn(g, headline, s.contentX, s.contentW, y, BAD);
        y += 14;
        for (String l : detail.split("\n")) {
            for (var seq : f().split(Component.literal(l), s.contentW - 20)) {
                com.killer560.hub.gui.ScreenChrome.text(g, seq, s.contentX + s.contentW / 2 - f().width(seq) / 2, y, TEXT);
                y += 10;
            }
        }
        s.button(g, s.contentX + s.contentW / 2 - 30, y + 4, 60, 16, "Retry", mx, my, false, () -> {
            aux.remove(kind.name() + ":" + id);
            networth.clear();
            networthSettled.clear();
        });
    }

    private CompletableFuture<MuseumView> museumView(JsonObject member) {
        return museumViews.computeIfAbsent(member, m -> CompletableFuture.supplyAsync(() -> {
            Map<String, List<ItemStack>> items = new LinkedHashMap<>();
            Set<String> borrowing = new LinkedHashSet<>();
            JsonObject obj = SbProfile.asObj(m.get("items"));
            if (obj != null) {
                for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                    JsonObject entry = SbProfile.asObj(e.getValue());
                    if (entry == null) continue;
                    List<ItemStack> stacks = new ArrayList<>();
                    for (ItemStack st : LegacyItems.decodeInventory(entry.get("items"))) {
                        if (!st.isEmpty()) {
                            stacks.add(st);
                        }
                    }
                    items.put(e.getKey(), stacks);
                    if (entry.has("borrowing") && entry.get("borrowing").isJsonPrimitive() && entry.get("borrowing").getAsBoolean()) {
                        borrowing.add(e.getKey());
                    }
                }
            }
            List<ItemStack> special = new ArrayList<>();
            if (m.has("special") && m.get("special").isJsonArray()) {
                for (JsonElement el : m.getAsJsonArray("special")) {
                    JsonObject so = SbProfile.asObj(el);
                    if (so != null) {
                        for (ItemStack st : LegacyItems.decodeInventory(so.get("items"))) {
                            if (!st.isEmpty()) {
                                special.add(st);
                            }
                        }
                    }
                }
            }
            double value = 0;
            boolean appraised = false;
            try {
                value = m.has("value") ? m.get("value").getAsDouble() : 0;
                appraised = m.has("appraisal") && m.get("appraisal").getAsBoolean();
            } catch (Exception ignored) {
            }
            return new MuseumView(value, appraised, items, borrowing, special);
        }, ProfileViewerApi.EXECUTOR).exceptionally(t -> null));
    }


    /** The Rift's items, decoded off the render thread once a profile. */
    private CompletableFuture<RiftInventory> riftInventory(SbProfile p, ProfileExtras.Rift r) {
        return riftInventories.computeIfAbsent(p, prof -> CompletableFuture.supplyAsync(() -> {
            JsonObject inv = r.inventory();
            List<ItemStack> ender = LegacyItems.decodeInventory(inv.get("ender_chest_contents"));
            List<List<ItemStack>> pages = new ArrayList<>();
            for (int i = 0; i < ender.size(); i += 45) {
                pages.add(new ArrayList<>(ender.subList(i, Math.min(ender.size(), i + 45))));
            }
            return new RiftInventory(LegacyItems.decodeInventory(inv.get("inv_contents")), LegacyItems.decodeInventory(inv.get("inv_armor")),
                    LegacyItems.decodeInventory(inv.get("equipment_contents")), pages);
        }, ProfileViewerApi.EXECUTOR).exceptionally(t -> null));
    }

    private ItemStack[] neuRiftIcons;

    /** NEU Classic's Rift page (RiftPage): Motes at 45, 16, armor and equipment columns at 27 and 46 from 64, the pet cell at 35, 156, Timecharms, Vampire, Burger and Enigma Souls on the right, and the Inventory / Ender Chest buttons at 156 and 222 over a chest panel centered on 203. */
    private void drawNeuRift(GuiGraphicsExtractor g, SbProfile p, ProfileExtras.Rift r, int mx, int my) {
        int l = s.panelX, t = s.panelY;
        if (neuRiftIcons == null) {
            neuRiftIcons = new ItemStack[]{new ItemStack(Items.GLASS), new ItemStack(Items.COOKED_BEEF), new ItemStack(McItems.PURPLE_DYE),
                    new ItemStack(Items.CHEST), new ItemStack(Items.ENDER_CHEST)};
        }
        s.centeredIn(g, "§dMotes: §f" + shorten(r.motes()), l + 3, 84, t + 16, 0xFFFFFFFF);
        if (hover(mx, my, l + 3, t + 3, 87, 22)) {
            tip(List.of(line("Lifetime Motes: " + shorten(r.lifetimeMotes()), 0xFFFF55FF)));
        }
        g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_INV_TAB, l + 35, t + 156, 20, 20);
        JsonObject tables = ExtraTables.section("rift");
        int charms = tables.has("trophies") ? tables.getAsJsonArray("trophies").size() : 8;
        neuAligned(g, "Timecharms:", 0xFFFF5555, r.trophies().size() + "/" + charms, l + 336, t + 39, 83);
        g.item(neuRiftIcons[0], l + 316, t + 36);
        LevelTables.Slayer vamp = null;
        for (LevelTables.Slayer sl : LevelTables.slayers()) {
            vamp = sl.apiId().equals("vampire") ? sl : vamp;
        }
        SbProfile.SlayerStat st = p.slayers.get("vampire");
        LevelTables.Level lvl = vamp == null ? null : LevelTables.slayerLevel(vamp, st == null ? 0 : st.xp());
        neuAligned(g, "Vampire", 0xFFFFAA00, String.valueOf(lvl == null ? 0 : lvl.level()), l + 336, t + 61, 60);
        ScreenChrome.progress(g, l + 320, t + 71, 90, 4, lvl == null ? 0 : lvl.maxed() ? 1 : (float) lvl.progress(), lvl != null && lvl.maxed() ? MAXED : ACCENT);
        int grub = tables.has("grubber_max") ? tables.get("grubber_max").getAsInt() : 5;
        neuAligned(g, "Burger:", 0xFFFFAA00, r.grubberStacks() + "/" + grub, l + 331, t + 87, 83);
        g.item(neuRiftIcons[1], l + 314, t + 84);
        int souls = tables.has("enigma_souls") ? tables.get("enigma_souls").getAsInt() : 52;
        neuAligned(g, "Enigma Souls:", 0xFFAA00AA, r.souls().size() + "/" + souls, l + 331, t + 110, 83);
        g.item(neuRiftIcons[2], l + 314, t + 106);
        if (r.inventory() == null) {
            s.centeredIn(g, "Inventory API not enabled!", l, 431, t + 61, 0xFFFF5555);
            return;
        }
        boolean inInv = s.subView != 2;
        for (int b = 0; b < 2; b++) {
            final int view = b == 0 ? 0 : 2;
            int bx = l + (b == 0 ? 156 : 222), by = t + 16;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, inInv == (b == 0) ? PvStyleChrome.NEU_INV_TAB_ON : PvStyleChrome.NEU_INV_TAB, bx, by, 20, 20);
            g.item(neuRiftIcons[3 + b], bx + 2, by + 2);
            if (hover(mx, my, bx, by, 20, 20)) {
                tip(List.of(line(b == 0 ? "Inventory" : "Ender Chest", 0xFFAAAAAA)));
            }
            s.hotspots.add(new ProfileViewerScreen.Hotspot(bx, by, 20, 20, () -> s.subView = view));
        }
        int rows = inInv ? 4 : 5, h = rows * 18 + 17, x = l + 203 - 88, y = t + 130 - (h + 7) / 2;
        g.blit(RenderPipelines.GUI_TEXTURED, ProfileViewerScreen.CHEST_TEXTURE, x, y, 0f, 0f, 176, h, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, ProfileViewerScreen.CHEST_TEXTURE, x, y + h, 0f, 215f, 176, 7, 256, 256);
        g.text(f(), inInv ? "Inventory" : "Ender Chest", l + 122, t + (inInv ? 88 : 79), 0xFF404040, false);
        RiftInventory inv = ExtraTables.now(riftInventory(p, r));
        if (inv == null) {
            return;
        }
        for (int i = 0; i < 4; i++) {
            s.slotItem(g, l + 26, t + 63 + i * 18, inv.armor().size() == 4 ? inv.armor().get(3 - i) : ItemStack.EMPTY, mx, my);
            s.slotItem(g, l + 45, t + 63 + i * 18, ProfileViewerScreen.get(inv.equipment(), i), mx, my);
        }
        if (inInv) {
            for (int i = 0; i < 36; i++) {
                int ix = i < 9 ? l + 123 + i * 18 : x + 8 + (i - 9) % 9 * 18, iy = i < 9 ? t + 154 : y + 18 + (i - 9) / 9 * 18;
                s.slotItem(g, ix - 1, iy - 1, ProfileViewerScreen.get(inv.inventory(), i), mx, my);
            }
        } else if (!inv.enderChest().isEmpty()) {
            s.pageScroll = Math.max(0, Math.min(s.pageScroll, inv.enderChest().size() - 1));
            List<ItemStack> page = inv.enderChest().get(s.pageScroll);
            for (int j = 0; j < page.size(); j++) {
                s.slotItem(g, x + 7 + j % 9 * 18, t + 90 + j / 9 * 18, page.get(j), mx, my);
            }
        }
    }

    private final Map<String, ItemStack> timecharms = new java.util.HashMap<>();

    /** The item Hypixel uses for each charm (NEU repo items/RIFT_TROPHY_*). */
    ItemStack timecharm(String id) {
        return timecharms.computeIfAbsent(id, k -> ItemIcons.forItem(switch (k) {
            case "wyldly_supreme" -> "minecraft:spruce_leaves";
            case "chicken_n_egg" -> "minecraft:soul_sand";
            case "mirrored" -> "minecraft:glass";
            case "citizen" -> "minecraft:jukebox";
            case "lazy_living" -> "minecraft:lapis_ore";
            case "slime" -> "minecraft:slime_block";
            case "vampiric" -> "minecraft:redstone_block";
            case "mountain" -> "minecraft:lapis_block";
            default -> "minecraft:clock";
        }));
    }

    private void drawRift(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        ProfileExtras.Rift r = ex.rift;
        if (!r.present()) {
            center(g, "This profile hasn't visited the Rift.", s.contentX, s.contentW, DIM);
            return;
        }
        if (s.neuPage()) {
            drawNeuRift(g, p, r, mx, my);
            return;
        }
        int navW = 84;
        s.box(g, s.contentX, s.contentY, navW, s.contentH);
        int view = nav(g, new String[]{"Information", "Inventory", "Ender Chest", "Accessories"}, s.contentX + 4, s.contentY + 4, navW - 8, mx, my);
        int rx = s.contentX + navW + 6;
        int rw = s.contentW - navW - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        JsonObject tables = ExtraTables.section("rift");
        if (view == 0) {
            int x = rx + 6;
            int w = Math.max(170, (rw - 26) / 2);
            int step = 16; // "most of the stuff is just a little bit small" (2026-12-02): rows spread over the box
            int y = s.contentY + 7;
            title(g, "Information", x, y);
            s.underline(g, x, y + 12, w);
            step = Math.min(step, (s.contentH - 34) / 9);
            y += 24; // level with the first timecharm's name
            y = s.stat2(g, x, y, w, "Motes", commas(r.motes()), step);
            y = s.stat2(g, x, y, w, "Lifetime Motes", commas(r.lifetimeMotes()), step);
            y = s.stat2(g, x, y, w, "Visits", commas(r.visits()), step);
            y = s.stat2(g, x, y, w, "Time Sitting", duration(r.secondsSitting()), step);
            int souls = tables.has("enigma_souls") ? tables.get("enigma_souls").getAsInt() : 52;
            y = s.stat2(g, x, y, w, "Enigma Souls", r.souls().size() + " / " + souls, step);
            List<String> cats = ExtraTables.tableStrings(tables.get("montezuma"));
            y = listStat(g, x, y, w, "Montezuma Cats", r.cats(), cats, "Missing", step, mx, my);
            List<String> eyes = ExtraTables.tableStrings(tables.get("eyes"));
            y = listStat(g, x, y, w, "Unlocked Eyes", r.eyes(), eyes, "Locked", step, mx, my);
            int grub = tables.has("grubber_max") ? tables.get("grubber_max").getAsInt() : 5;
            s.stat2(g, x, y, w, "Grubber Stacks", r.grubberStacks() + " / " + grub, step);

            int tx = x + w + 14;
            int tw = rx + rw - 6 - tx;
            int ty = s.contentY + 7;
            com.google.gson.JsonArray trophies = tables.has("trophies") ? tables.getAsJsonArray("trophies") : new com.google.gson.JsonArray();
            title(g, "Timecharms", tx, ty);
            rightText(g, r.trophies().size() + " / " + trophies.size(), tx + tw, ty, VALUE);
            s.underline(g, tx, ty + 12, tw);
            ty += 18;
            int charmStep = Math.max(14, Math.min(23, (s.contentH - 28) / Math.max(1, trophies.size())));
            float charmScale = Math.min(1.25f, (charmStep - 2) / 16f);
            for (JsonElement el : trophies) {
                JsonObject t = el.getAsJsonObject();
                String id = t.get("id").getAsString();
                String name = t.get("name").getAsString();
                ProfileExtras.Trophy got = null;
                for (ProfileExtras.Trophy tr : r.trophies()) {
                    if (tr.type().equals(id)) {
                        got = tr;
                    }
                }
                g.pose().pushMatrix();
                g.pose().translate(tx, ty);
                g.pose().scale(charmScale, charmScale);
                g.item(timecharm(id), 0, 0);
                if (got == null) g.fill(0, 0, 16, 16, 0xB0505050);
                g.pose().popMatrix();
                tx(g, f().plainSubstrByWidth(name, tw - 26), tx + 25, ty + (int) (8 * charmScale) - 4, got != null ? TEXT : DIM);
                if (hover(mx, my, tx, ty, tw, charmStep - 2)) {
                    tip(got == null ? List.of(line(name, DIM), line("Not found", BAD))
                            : List.of(line(name, VALUE), line("Found after " + got.visits() + " visits", TEXT), line(dateTime(got.timestamp()), DIM)));
                }
                ty += charmStep;
            }
            return;
        }
        if (view == 3) {
            s.accessoryGrid(g, p.riftAccessories(), true, rx, rw, rx + (rw - 9 * 18) / 2, s.contentY + 22, mx, my);
            return;
        }
        if (r.inventory() == null) {
            center(g, "Rift inventory API is disabled.", rx, rw, DIM);
            return;
        }
        CompletableFuture<RiftInventory> inf = riftInventory(p, r);
        RiftInventory inv = ExtraTables.now(inf);
        if (inv == null) {
            center(g, inf.isDone() ? "Couldn't decode the Rift items." : "Decoding items" + s.dots(), rx, rw, inf.isDone() ? BAD : VALUE);
            return;
        }
        int top = s.contentY + 22, bottom = s.contentY + s.contentH - 4;
        if (view == 1) {
            s.scaled(g, rx, rw, top, bottom, 208, 78, mx, my,
                    (lx, ly) -> s.inventoryBlock(g, inv.armor(), inv.equipment(), inv.inventory(), lx, ly));
        } else {
            if (inv.enderChest().isEmpty()) {
                center(g, "Empty.", rx, rw, DIM);
                return;
            }
            int idx = pager(g, "", rx, s.contentY + 1, rw, inv.enderChest().size(), mx, my);
            List<ItemStack> page = inv.enderChest().get(idx);
            s.scaled(g, rx, rw, top, bottom, 9 * 18, Math.max(1, (page.size() + 8) / 9) * 18, mx, my,
                    (lx, ly) -> s.grid(g, page, 0, 0, lx, ly, -1));
        }
    }

    private int listStat(GuiGraphicsExtractor g, int x, int y, int w, String label, List<String> have, List<String> all,
                         String missingLabel, int step, int mx, int my) {
        int ly = y;
        y = s.stat2(g, x, y, w, label, have.size() + " / " + all.size(), step);
        if (hover(mx, my, x, ly, w, 10)) {
            List<Component> t = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            for (String a : all) {
                if (!have.contains(a)) {
                    missing.add(a);
                }
            }
            t.add(line(missing.isEmpty() ? "All found" : missingLabel + " (" + missing.size() + ")", missing.isEmpty() ? GOOD : TEXT));
            for (String m : missing) {
                t.add(line(SbProfile.titleCase(m), DIM));
            }
            tip(t);
        }
        return y;
    }


    private static final Map<String, String> CROP_NAMES = Map.of("INK_SACK:3", "Cocoa Beans", "CARROT_ITEM", "Carrot",
            "POTATO_ITEM", "Potato", "MUSHROOM_COLLECTION", "Mushroom", "NETHER_STALK", "Nether Wart", "DOUBLE_PLANT", "Sunflower",
            "MELON", "Melon");
    private static final List<String> MEDALS = List.of("diamond", "platinum", "gold", "silver", "bronze");

    /** GardenPage's CropType order (API names), NEU-REPO's plots (id and x * 5 + y), visitor rarities and compost rows. */
    private static final String[] NEU_CROPS = {"WHEAT", "NETHER_STALK", "SUGAR_CANE", "CARROT_ITEM", "POTATO_ITEM", "INK_SACK:3", "PUMPKIN",
            "MELON", "CACTUS", "MUSHROOM_COLLECTION"},
            NEU_CROP_NAMES = {"Wheat", "Nether Wart", "Sugar Cane", "Carrot", "Potato", "Cocoa Beans", "Pumpkin", "Melon", "Cactus", "Mushroom"},
            NEU_PLOTS = {"beginner_1","beginner_2","beginner_3","beginner_4","intermediate_1","intermediate_2","intermediate_3","intermediate_4","advanced_1","advanced_2","advanced_3","advanced_4","advanced_5","advanced_6","advanced_7","advanced_8","advanced_9","advanced_10","advanced_11","advanced_12","expert_1","expert_2","expert_3","expert_4"},
            NEU_RARITIES = {"§aUncommon", "§9Rare", "§6Legendary", "§dMythic", "§cSpecial", "§7Total"},
            NEU_COMPOST = {"speed", "multi_drop", "fuel_cap", "organic_matter_cap", "cost_reduction"},
            NEU_COMPOST_NAMES = {"§aSpeed", "§aMulti Drop", "§aFuel Cap", "§aOrganic Matter Cap", "§aCost Reduction"};
    private static final int[] NEU_PLOT_AT = {7, 11, 13, 17, 6, 8, 16, 18, 1, 2, 3, 5, 9, 10, 14, 15, 19, 21, 22, 23, 0, 4, 20, 24};
    private ItemStack[] neuGardenIcons;
    private JsonObject neuGardenFor;
    private final String[][] neuGardenText = new String[2][10];
    private final long[][] neuGardenHave = new long[2][10];
    private final String[] neuVisitorText = new String[7], neuCompostText = new String[5];
    private final boolean[] neuPlotOpen = new boolean[NEU_PLOTS.length];
    private LevelTables.Level neuGardenLevel;
    private String neuGardenLevelText, neuCopperText;

    /** NEU Classic's Garden page (GardenPage) for Farming: Crop Milestones from 26, 10 and Crop Upgrades from 26, 105, the garden level at 206, 20, the 5 x 5 plots (22 apart) at 192, 79, Visitors at 322, 17 and Compost Upgrades at 322, 122. Worked out once a garden. */
    private void drawNeuGarden(GuiGraphicsExtractor g, ProfileExtras.Farming fa, JsonObject garden, JsonObject tables, boolean done, int mx, int my) {
        int l = s.panelX, t = s.panelY;
        if (garden == null) {
            s.centeredIn(g, done ? "§cMissing Profile Data" : "§eLoading Data", l + 170, 100, t + 97, 0xFFFFFFFF);
            return;
        }
        if (neuGardenIcons == null) {
            neuGardenIcons = new ItemStack[NEU_CROPS.length + 3];
            for (int i = 0; i < NEU_CROPS.length; i++) {
                neuGardenIcons[i] = ItemIcons.forId(NEU_CROPS[i]);
            }
            neuGardenIcons[10] = new ItemStack(Items.GRASS_BLOCK);
            neuGardenIcons[11] = new ItemStack(Items.BARRIER);
            neuGardenIcons[12] = new ItemStack(Items.OAK_PLANKS);
        }
        if (neuGardenFor != garden) {
            neuGardenFor = garden;
            JsonObject milestones = tables.has("crop_milestones") ? tables.getAsJsonObject("crop_milestones") : new JsonObject();
            for (int part = 0; part < 2; part++) {
                JsonObject src = SbProfile.asObj(garden.get(part == 0 ? "resources_collected" : "crop_upgrade_levels"));
                for (int i = 0; i < 10; i++) {
                    long have = src == null ? 0 : (long) SbProfile.num(src.get(NEU_CROPS[i]));
                    neuGardenHave[part][i] = have;
                    neuGardenText[part][i] = String.valueOf(part == 1 ? have : thresholdLevel(ExtraTables.tableCumulative(milestones.get(NEU_CROPS[i])), have).level());
                }
            }
            neuGardenLevel = thresholdLevel(ExtraTables.tableCumulative(tables.get("garden_level")), (long) SbProfile.num(garden.get("garden_experience")));
            neuGardenLevelText = "§aGarden Level " + neuGardenLevel.level();
            neuCopperText = commas(fa.copper());
            List<String> unlocked = ExtraTables.strings(garden.get("unlocked_plots_ids")); // API data: never the identity cache
            for (int i = 0; i < NEU_PLOTS.length; i++) {
                neuPlotOpen[i] = unlocked.contains(NEU_PLOTS[i]);
            }
            JsonObject comm = SbProfile.asObj(garden.get("commission_data"));
            JsonObject rarity = tables.has("neu_visitors") ? tables.getAsJsonObject("neu_visitors") : new JsonObject();
            long[][] counts = new long[2][6];
            for (int k = 0; k < 2; k++) {
                JsonObject per = comm == null ? null : SbProfile.asObj(comm.get(k == 0 ? "visits" : "completed"));
                for (Map.Entry<String, JsonElement> e : per == null ? java.util.Set.<Map.Entry<String, JsonElement>>of() : per.entrySet()) {
                    int r = rarity.has(e.getKey()) ? "URLMS".indexOf(rarity.get(e.getKey()).getAsString()) : -1;
                    if (r >= 0) {
                        counts[k][r] += (long) SbProfile.num(e.getValue());
                        counts[k][5] += (long) SbProfile.num(e.getValue());
                    }
                }
            }
            neuVisitorText[6] = commas(comm == null ? 0 : SbProfile.num(comm.get("unique_npcs_served"))) + "/" + rarity.size();
            for (int r = 0; r < 6; r++) {
                neuVisitorText[r] = commas(counts[1][r]) + "/" + commas(counts[0][r]);
            }
            JsonObject comp = SbProfile.asObj(garden.get("composter_data"));
            JsonObject up = comp == null ? null : SbProfile.asObj(comp.get("upgrades"));
            for (int i = 0; i < 5; i++) {
                neuCompostText[i] = up == null ? null : String.valueOf((long) SbProfile.num(up.get(NEU_COMPOST[i])));
            }
        }
        for (int part = 0; part < 2; part++) {
            int top = t + (part == 0 ? 10 : 105);
            s.centeredIn(g, part == 0 ? "§eCrop Milestones" : "§eCrop Upgrades", l + 44, 105, top + 5, 0xFFFFFFFF);
            for (int i = 0; i < 10; i++) {
                int x = l + 26 + (i / 5) * 70, y = top + 14 * (i % 5 + 1);
                g.item(neuGardenIcons[i], x + 2, y);
                neuAligned(g, "§e" + NEU_CROP_NAMES[i], 0xFFFFFFFF, neuGardenText[part][i], x + 20, y + 5, 50);
                if (hover(mx, my, x + 20, y, 50, 14)) {
                    tip(List.of(line(NEU_CROP_NAMES[i], 0xFF55FF55), line((part == 0 ? "Collected: " : "Tier: ") + commas(neuGardenHave[part][i]), 0xFFAAAAAA)));
                }
            }
        }
        g.item(neuGardenIcons[10], l + 206, t + 14);
        s.centeredIn(g, neuGardenLevelText, l + 226, 80, t + 18, 0xFFFFFFFF);
        ScreenChrome.progress(g, l + 206, t + 30, 80, 4, neuGardenLevel.maxed() ? 1 : (float) neuGardenLevel.progress(), neuGardenLevel.maxed() ? MAXED : ACCENT);
        neuAligned(g, "§cBrass", 0xFFFFFFFF, neuCopperText, l + 206, t + 40, 80);
        neuAligned(g, "§eFarming Weight", 0xFFFFFFFF, "-", l + 201, t + 51, 90);
        for (int i = 0; i <= NEU_PLOTS.length; i++) {
            int at = i < NEU_PLOTS.length ? NEU_PLOT_AT[i] : 12, x = l + 192 + at / 5 * 22, y = t + 79 + at % 5 * 22;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_INV_TAB, x, y, 20, 20);
            g.item(neuGardenIcons[i == NEU_PLOTS.length ? 12 : neuPlotOpen[i] ? 10 : 11], x + 2, y + 2);
        }
        s.centeredIn(g, "§eVisitors", l + 322, 80, t + 15, 0xFFFFFFFF);
        neuAligned(g, "§eUnique Visitors", 0xFFFFFFFF, neuVisitorText[6], l + 322, t + 27, 80);
        for (int r = 0; r < 6; r++) {
            neuAligned(g, NEU_RARITIES[r], 0xFFFFFFFF, neuVisitorText[r], l + 322, t + 37 + 12 * r, 80);
        }
        s.centeredIn(g, "§eCompost Upgrades", l + 322, 80, t + 120, 0xFFFFFFFF);
        for (int i = 0; i < 5 && neuCompostText[i] != null; i++) {
            neuAligned(g, NEU_COMPOST_NAMES[i], 0xFFFFFFFF, neuCompostText[i], l + 322, t + 134 + 12 * i, 80);
        }
    }

    private void drawFarming(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        ProfileExtras.Farming fa = ex.farming;
        JsonObject gardenTables = ExtraTables.section("garden");
        CompletableFuture<ProfileViewerApi.AuxResult> gf = aux(ProfileViewerApi.AuxKind.GARDEN, p.profileId);
        JsonObject garden = gf.isDone() && !gf.isCompletedExceptionally() && gf.getNow(null) != null ? gf.getNow(null).data() : null;
        if (s.neuPage()) {
            drawNeuGarden(g, fa, garden, gardenTables, gf.isDone(), mx, my);
            return;
        }

        int lw = 150;
        s.box(g, s.contentX, s.contentY, lw, s.contentH);
        int x = s.contentX + 6;
        int w = lw - 12;
        int y = s.contentY + 6;
        s.rowStep = 15; // the left column spread over its box (2026-12-02: "a little bit more split so it looks better")
        title(g, "Garden", x, y);
        y += 16;
        if (garden != null) {
            long xp = (long) SbProfile.num(garden.get("garden_experience"));
            long[] levels = ExtraTables.tableCumulative(gardenTables.get("garden_level"));
            s.bar(g, x, y, w, new ItemStack(Items.SUNFLOWER), "Garden Level", thresholdLevel(levels, xp), mx, my, xp);
            y += 28;
            JsonObject comm = SbProfile.asObj(garden.get("commission_data"));
            y = s.stat2(g, x, y, w, "Visitors Served", commas(comm == null ? 0 : SbProfile.num(comm.get("unique_npcs_served"))));
            y = s.stat2(g, x, y, w, "Offers Accepted", commas(comm == null ? 0 : SbProfile.num(comm.get("total_completed"))));
        } else if (!gf.isDone()) {
            tx(g, "Loading garden" + s.dots(), x, y, VALUE);
            y += 11;
        } else {
            int ly = y;
            tx(g, gf.isCompletedExceptionally() ? "Garden unavailable" : "No garden", x, y, DIM);
            if (gf.isCompletedExceptionally() && hover(mx, my, x, ly, w, 10)) {
                String msg = "";
                try {
                    gf.join();
                } catch (Exception e) {
                    msg = ProfileViewerApi.messageFor(e);
                }
                List<Component> t = new ArrayList<>();
                for (String l : msg.split("\n")) {
                    t.add(line(l, DIM));
                }
                t.add(line("Click to retry", ACCENT));
                tip(t);
            }
            if (gf.isCompletedExceptionally()) {
                s.hotspots.add(new ProfileViewerScreen.Hotspot(x, ly, w, 10, () -> aux.remove(ProfileViewerApi.AuxKind.GARDEN.name() + ":" + p.profileId)));
            }
            y += 11;
        }
        y = s.stat2(g, x, y, w, "Brass", commas(fa.copper()));
        int larvaMax = gardenTables.has("max_larva_consumed") ? gardenTables.get("max_larva_consumed").getAsInt() : 5;
        y = s.stat2(g, x, y, w, "Larva Consumed", fa.larvaConsumed() + " / " + larvaMax);
        y += 12;
        title(g, "Jacob's Contests", x, y);
        y += 16;
        if (!fa.present()) {
            tx(g, "No contest data", x, y, DIM);
        } else {
            y = s.stat2(g, x, y, w, "Contests Entered", commas(fa.contests()));
            int my0 = y;
            y = s.stat2(g, x, y, w, "Medals", fa.medalInventory().get("gold") + "G " + fa.medalInventory().get("silver") + "S "
                    + fa.medalInventory().get("bronze") + "B");
            if (hover(mx, my, x, my0, w, 10)) {
                List<Component> t = new ArrayList<>();
                t.add(line("Medal inventory", VALUE));
                for (Map.Entry<String, Integer> e : fa.medalInventory().entrySet()) {
                    t.add(line(SbProfile.titleCase(e.getKey()) + ": " + e.getValue(), TEXT));
                }
                t.add(line("Medals earned", VALUE));
                for (Map.Entry<String, Integer> e : fa.medalsEarned().entrySet()) {
                    t.add(line(SbProfile.titleCase(e.getKey()) + ": " + commas(e.getValue()), DIM));
                }
                tip(t);
            }
            y = s.stat2(g, x, y, w, "Double Drops", fa.doubleDrops() + " / 15");
            y = s.stat2(g, x, y, w, "Farming Level Cap", fa.levelCapPerk() + " / 10");
            s.stat2(g, x, y, w, "Personal Bests", fa.personalBestsPerk() ? "Unlocked" : "Locked");
        }
        s.rowStep = 11;

        // Crops table
        int rx = s.contentX + lw + 6;
        int rw = s.contentW - lw - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        JsonObject milestonesObj = gardenTables.has("crop_milestones") ? gardenTables.getAsJsonObject("crop_milestones") : new JsonObject();
        JsonObject collected = garden == null ? null : SbProfile.asObj(garden.get("resources_collected"));
        int[] cols = {rx + 22, rx + (int) (rw * 0.33), rx + (int) (rw * 0.52), rx + (int) (rw * 0.69), rx + (int) (rw * 0.86)};
        int ty = s.contentY + 5;
        String[] headers = {"Crop", "Milestone", "Contests", "Bracket", "Best"};
        for (int i = 0; i < headers.length; i++) {
            tx(g, headers[i], cols[i], ty, ACCENT);
        }
        ty += 12;
        int rowH = Math.max(11, Math.min(15, (s.contentH - 20) / Math.max(1, milestonesObj.size())));
        int row = 0;
        for (Map.Entry<String, JsonElement> e : milestonesObj.entrySet()) {
            String crop = e.getKey();
            if (ty + rowH > s.contentY + s.contentH) break;
            if (row++ % 2 == 0) {
                g.fill(rx + 2, ty - 2, rx + rw - 2, ty + rowH - 2, STRIPE);
            }
            // Not getOrDefault: titleCase builds a String eagerly, once per row per frame, and CROP_NAMES covers every vanilla crop.
            String mapped = CROP_NAMES.get(crop);
            String name = mapped != null ? mapped : SbProfile.titleCase(crop);
            ItemStack icon = ItemIcons.forId(crop);
            g.pose().pushMatrix();
            g.pose().translate(rx + 5, ty - 2);
            g.pose().scale(0.7f, 0.7f);
            g.item(icon, 0, 0);
            g.pose().popMatrix();
            tx(g, f().plainSubstrByWidth(name, cols[1] - cols[0] - 4), cols[0], ty, TEXT);
            long[] cum = ExtraTables.tableCumulative(e.getValue());
            long amount = collected == null ? -1 : (long) SbProfile.num(collected.get(crop));
            int milestone = amount < 0 ? -1 : countAtOrBelow(cum, amount);
            boolean maxed = milestone >= cum.length && cum.length > 0;
            tx(g, milestone < 0 ? "-" : milestone + "/" + cum.length, cols[1], ty, milestone < 0 ? DIM : maxed ? MAXED : VALUE);
            tx(g, commas(fa.contestsPerCrop().getOrDefault(crop, 0)), cols[2], ty, VALUE);
            String bracket = "-";
            for (String medal : MEDALS) {
                List<String> crops = fa.uniqueBrackets().get(medal);
                if (crops != null && crops.contains(crop)) {
                    bracket = SbProfile.titleCase(medal);
                    break;
                }
            }
            tx(g, bracket, cols[3], ty, medalColor(bracket));
            long pb = fa.personalBests().getOrDefault(crop, 0L);
            tx(g, pb > 0 ? shorten(pb) : "-", cols[4], ty, pb > 0 ? VALUE : DIM);
            if (hover(mx, my, rx + 2, ty - 2, rw - 4, rowH)) {
                List<Component> t = new ArrayList<>();
                t.add(line(name, VALUE));
                if (amount >= 0) {
                    t.add(line("Collected: " + commas(amount), TEXT));
                    if (!maxed && cum.length > 0) {
                        long prev = milestone == 0 ? 0 : cum[milestone - 1];
                        t.add(line("Next milestone: " + commas(amount - prev) + " / " + commas(cum[milestone] - prev), DIM));
                    }
                }
                t.add(line("Personal best: " + commas(pb), DIM));
                tip(t);
            }
            ty += rowH;
        }
    }

    private static int medalColor(String medal) {
        return switch (medal) {
            case "Diamond" -> 0xFF55FFFF;
            case "Platinum" -> 0xFF00AAAA;
            case "Gold" -> 0xFFFFAA00;
            case "Silver" -> 0xFFAAAAAA;
            case "Bronze" -> 0xFFFF5555;
            default -> DIM;
        };
    }


    /** A networth estimate for {@code p}: the result, or null with {@code failed} saying whether it is still coming. */
    record NetworthState(Networth.Result result, boolean failed) {
    }

    private static final NetworthState NW_PENDING = new NetworthState(null, false);
    private static final NetworthState NW_FAILED = new NetworthState(null, true);

    /** Starts (once per profile, cached) and reads the networth calculation, shared by the Networth page and the Basic Info line so both show one number. Recalculated once Bazaar prices arrive. */
    NetworthState networthState(SbProfile p) {
        // The Basic Info page asks every frame. A finished estimate only changes when Bazaar prices arrive for one
        // calculated without them, so hand it back as is until then.
        PriceData.Pricing pricing = com.killer560.hub.profileviewer.ProfileViewerConfig.getInstance().getNetworthPricing();
        NetworthState settled = networthSettled.get(p);
        if (settled != null && !Networth.stale(settled.result()) && networthPriced.get(p) == pricing) return settled;
        CompletableFuture<ProfileExtras> ef = p.extras();
        if (!ef.isDone()) return NW_PENDING;
        ProfileExtras ex = ef.isCompletedExceptionally() ? null : ef.getNow(null);
        if (ex == null) return NW_FAILED;
        CompletableFuture<Map<String, Double>> bins = ExtraTables.lowestBins();
        CompletableFuture<SbProfile.Inventories> inv = p.inventoryApi ? p.inventories() : null;
        CompletableFuture<ProfileViewerApi.AuxResult> museum = aux(ProfileViewerApi.AuxKind.MUSEUM, p.profileId);
        CompletableFuture<MuseumView> museumView = null;
        boolean museumSettled = museum.isDone();
        if (museum.isDone() && !museum.isCompletedExceptionally() && museum.getNow(null) != null && museum.getNow(null).data() != null) {
            JsonObject member = SbProfile.asObj(museum.getNow(null).data().get(ProfileViewerApi.dashless(p.member)));
            if (member != null) {
                museumView = museumView(member);
                museumSettled = museumView.isDone();
            }
        }
        if (!bins.isDone() || (inv != null && !inv.isDone()) || !museumSettled) return NW_PENDING;
        MuseumView mv = museumView == null ? null : ExtraTables.now(museumView);
        boolean withMuseum = mv != null;
        CompletableFuture<Networth.Result> nf = networth.get(p);
        Networth.Result done = nf == null ? null : ExtraTables.now(nf);
        boolean pricesArrived = done != null && Networth.stale(done);
        if (nf == null || pricesArrived || networthPriced.get(p) != pricing || (withMuseum && !networthHasMuseum.getOrDefault(p, false))) {
            SbProfile.Inventories inventories = inv == null || inv.isCompletedExceptionally() ? null : inv.getNow(null);
            Map<String, Double> lbin = ExtraTables.now(bins);
            List<ItemStack> museumItems = mv == null ? null : mv.allOwned();
            nf = CompletableFuture.supplyAsync(() -> Networth.calculate(p, inventories, ex, lbin, museumItems, pricing), ProfileViewerApi.EXECUTOR)
                    .exceptionally(t -> null);
            networth.put(p, nf);
            networthHasMuseum.put(p, withMuseum);
            if (networthPriced.put(p, pricing) != pricing) networthSettled.remove(p); // another pricing mode's number
        }
        Networth.Result r = ExtraTables.now(nf);
        if (r == null) {
            // A recalculation for fresh prices keeps showing the last number until the new one lands.
            NetworthState last = networthSettled.get(p);
            return nf.isDone() ? NW_FAILED : last != null ? last : NW_PENDING;
        }
        NetworthState ready = new NetworthState(r, false);
        networthSettled.put(p, ready);
        return ready;
    }

    private static void stepNetworth(com.killer560.hub.profileviewer.ProfileViewerConfig c, int dir) {
        c.setNetworthView(com.killer560.hub.gui.SettingsButtonWidget.step(c.getNetworthView(), dir));
        c.save();
    }

    private static void stepPricing(com.killer560.hub.profileviewer.ProfileViewerConfig c, int dir) {
        c.setNetworthPricing(com.killer560.hub.gui.SettingsButtonWidget.step(c.getNetworthPricing(), dir));
        c.save();
    }

    private void drawNetworth(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        NetworthState st = networthState(p);
        Networth.Result r = st.result();
        if (r == null) {
            center(g, st.failed() ? "Couldn't calculate networth." : "Calculating networth" + s.dots(), s.contentX, s.contentW, st.failed() ? BAD : VALUE);
            return;
        }

        com.killer560.hub.profileviewer.ProfileViewerConfig cfgNw = com.killer560.hub.profileviewer.ProfileViewerConfig.getInstance();
        NetworthView view = cfgNw.getNetworthView();
        int lw = 150;
        s.box(g, s.contentX, s.contentY, lw, s.contentH);
        int x = s.contentX + 6;
        int w = lw - 12;
        int y = s.contentY + 6;
        s.rowStep = 16; // spread the left column
        title(g, view == NetworthView.ALL ? "Networth (estimate)" : "Networth (" + view.label.toLowerCase(Locale.ROOT) + ")", x, y);
        y += 17;
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(1.5f, 1.5f);
        tx(g, shorten(r.total(view)), 0, 0, MAXED);
        g.pose().popMatrix();
        if (hover(mx, my, x, y, w, 13)) {
            tip(List.of(line(commas(r.total(view)) + " coins", VALUE)));
        }
        y += 24;
        s.button(g, x, y, w, 14, "Showing: " + view.label, mx, my, view != NetworthView.ALL, () -> stepNetworth(cfgNw, 1), () -> stepNetworth(cfgNw, -1));
        if (hover(mx, my, x, y, w, 14)) {
            tip(List.of(line("Click for the next total, right click for the previous", DIM),
                    line("All Value: everything. Non-Cosmetic: without pet skins, armor skins, dyes, runes", DIM),
                    line("Non-Soulbound: only what can be traded, without soulbound items and the Museum", DIM)));
        }
        y += 24;
        y = s.stat2(g, x, y, w, "All Value", shorten(r.total()));
        y = s.stat2(g, x, y, w, "Non-Cosmetic", shorten(r.totalNonCosmetic()));
        y = s.stat2(g, x, y, w, "Non-Soulbound", shorten(r.totalNonSoulbound()));
        s.button(g, x, y, w, 14, "Priced at: " + cfgNw.getNetworthPricing().label, mx, my, false, () -> stepPricing(cfgNw, 1), () -> stepPricing(cfgNw, -1));
        if (hover(mx, my, x, y, w, 14)) {
            tip(List.of(line("Click for the next pricing, right click for the previous", DIM),
                    line("Est. Item Value: Bazaar buy price, else lowest BIN, plus enchants, stars and the rest", DIM),
                    line("Instant Sell: what the Bazaar pays at once, else lowest BIN, same additions", DIM),
                    line("Average BIN: the 3 day average lowest BIN, same additions", DIM),
                    line("NPC Sell: the coins an NPC pays for the item itself, nothing added", DIM)));
        }
        y += 24;
        y = s.stat2(g, x, y, w, "Museum", r.museumIncluded() ? "Included" : "Not included");
        s.stat2(g, x, y, w, "Inventory API", p.inventoryApi ? "On" : "Off");
        s.rowStep = 11;

        int rx = s.contentX + lw + 6;
        int rw = s.contentW - lw - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        title(g, "Categories", rx + 6, s.contentY + 5);
        int top = s.contentY + 18;
        int rowH = 16;
        int visible = Math.max(1, (s.contentH - 22) / rowH);
        List<Networth.Category> cats = r.categories(view);
        int scroll = clampScroll(cats.size(), visible);
        long maxCat = cats.isEmpty() ? 1 : Math.max(1, cats.get(0).total());
        for (int i = scroll; i < cats.size() && i - scroll < visible; i++) {
            Networth.Category c = cats.get(i);
            int cy = top + (i - scroll) * rowH;
            int cw = rw - 20;
            tx(g, c.name(), rx + 6, cy, c.total() > 0 ? TEXT : DIM);
            String val = shorten(c.total()) + (r.total(view) > 0 ? String.format(Locale.ROOT, "  %.1f%%", 100.0 * c.total() / r.total(view)) : "");
            rightText(g, val, rx + 6 + cw, cy, VALUE);
            progressBar(g, rx + 6, cy + 10, (int) Math.max(0, (long) cw * c.total() / maxCat), 1, false);
            if (hover(mx, my, rx + 4, cy - 1, cw + 4, rowH)) {
                List<Component> t = new ArrayList<>();
                t.add(line(c.name() + ": " + commas(c.total()), VALUE));
                for (Map.Entry<String, Long> e : c.top()) {
                    t.add(line(f().plainSubstrByWidth(LegacyText.strip(e.getKey()), 180) + "  " + shorten(e.getValue()), DIM));
                }
                tip(t);
            }
        }
        scrollbar(g, rx + rw - 5, top, visible * rowH, cats.size(), visible);
    }


    private void drawMisc(GuiGraphicsExtractor g, SbProfile p, int mx, int my) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        ProfileExtras.Misc m = ex.misc;
        int navW = 84;
        s.box(g, s.contentX, s.contentY, navW, s.contentH);
        int view = nav(g, new String[]{"General", "Kills", "Deaths"}, s.contentX + 4, s.contentY + 4, navW - 8, mx, my);
        int rx = s.contentX + navW + 6;
        int rw = s.contentW - navW - 6;
        s.box(g, rx, s.contentY, rw, s.contentH);
        switch (view) {
            case 0 -> drawGeneral(g, p, m, ex.bag, rx, rw, mx, my);
            case 1 -> drawCounts(g, "Kills", m.kills(), rx, rw, false, mx, my, null);
            default -> drawCounts(g, "Deaths", m.deaths(), rx, rw, false, mx, my, null);
        }
    }

    /** The Sacks view of the Inventories tab: the sack list with icons, matches first and the rest dimmed while the search has a query. */
    void drawSacks(GuiGraphicsExtractor g, SbProfile p, int rx, int rw, int mx, int my, PvSearch find) {
        ProfileExtras ex = extras(g, p);
        if (ex == null) return;
        if (!ex.misc.sacksApi()) {
            center(g, "Inventory API is disabled.", rx, rw, DIM);
        } else {
            drawCounts(g, "Sacks", ex.misc.sacks(), rx, rw, true, mx, my, find);
        }
    }

    /** The map's "total" entry, or the largest entry when the profile has no "total". Walks the values only in
     *  the second case - see the note at the call site about getOrDefault evaluating its default eagerly. */
    private static long maxOrTotal(Map<String, Long> counts) {
        if (counts == null || counts.isEmpty()) return 0L;
        Long total = counts.get("total");
        if (total != null) return total;
        long best = 0L;
        for (Long v : counts.values()) {
            if (v != null && v > best) {
                best = v;
            }
        }
        return best;
    }

    private void drawGeneral(GuiGraphicsExtractor g, SbProfile p, ProfileExtras.Misc m, ProfileExtras.AccessoryBag bag,
                             int rx, int rw, int mx, int my) {
        int x = rx + 6;
        int w = (rw - 24) / 2;
        int y = s.contentY + 5;
        title(g, "Player", x, y);
        y += 12;
        tx(g, "Rank", x, y, DIM);
        CompletableFuture<ProfileViewerApi.AuxResult> pf = aux(ProfileViewerApi.AuxKind.PLAYER, p.member.toString());
        if (!pf.isDone()) {
            rightText(g, "..." , x + w, y, DIM);
        } else if (pf.isCompletedExceptionally() || pf.getNow(null) == null) {
            rightText(g, "Unavailable", x + w, y, DIM);
        } else {
            Component rank = rank(pf.getNow(null).data());
            tx(g, rank, x + w - f().width(rank), y, TEXT);
        }
        y += 11;
        y = s.stat2(g, x, y, w, "First Join", date(p.firstJoin));
        y = s.stat2(g, x, y, w, "SkyBlock XP", commas(m.sbXp()));
        y = s.stat2(g, x, y, w, "Cookie Buff", m.cookieBuff() ? "Active" : "Inactive");
        // getOrDefault evaluates its default eagerly (a Stream, LongStream and OptionalLong per frame, thrown away since "total" is nearly always present), so the lookup answers first.
        long kills = maxOrTotal(m.kills());
        long deaths = maxOrTotal(m.deaths());
        y = s.stat2(g, x, y, w, "Kills", commas(kills));
        y = s.stat2(g, x, y, w, "Deaths", commas(deaths));
        y = s.stat2(g, x, y, w, "K/D", deaths == 0 ? "-" : String.format(Locale.ROOT, "%.2f", (double) kills / deaths));
        y = s.stat2(g, x, y, w, "Highest Crit", shorten(m.highestCrit()));
        y = s.stat2(g, x, y, w, "Items Fished", commas(m.itemsFished()));
        y = s.stat2(g, x, y, w, "Mythos Kills", commas(m.mythosKills()));
        y = s.stat2(g, x, y, w, "Magical Power", commas(m.magicalPower()));
        if (!m.selectedPower().isEmpty()) {
            y = s.stat2(g, x, y, w, "Power", SbProfile.titleCase(m.selectedPower()));
        }
        // The API sends the points spent in the active tuning and the bag upgrades bought, but not the total Tuning Points or slot count.
        if (bag.tuningInUse() > 0) {
            y = s.stat2(g, x, y, w, "Tuning Points In Use", commas(bag.tuningInUse()));
        }
        if (bag.bagUpgrades() > 0) {
            y = s.stat2(g, x, y, w, "Bag Upgrades", commas(bag.bagUpgrades()));
        }
        y = s.stat2(g, x, y, w, "Minions Crafted", commas(m.minionsCrafted()));
        y = s.stat2(g, x, y, w, "Fairy Exchanges", commas(m.fairyExchanges()));
        int giftsY = y;
        y = s.stat2(g, x, y, w, "Gifts Given", commas(m.giftsGiven()));
        if (hover(mx, my, x, giftsY, w, 10)) {
            tip(List.of(line("Gifts received: " + commas(m.giftsReceived()), TEXT)));
        }

        int ex0 = x + w + 12;
        int ey = s.contentY + 5;
        title(g, "Essence", ex0, ey);
        ey += 12;
        if (m.essence().isEmpty()) {
            tx(g, "None", ex0, ey, DIM);
            ey += 11;
        }
        for (Map.Entry<String, Long> e : m.essence().entrySet()) {
            ey = s.stat2(g, ex0, ey, w, SbProfile.titleCase(e.getKey()), commas(e.getValue()));
        }
        ey += 4;
        title(g, "Auctions", ex0, ey);
        ey += 12;
        if (m.auctions().isEmpty()) {
            tx(g, "None", ex0, ey, DIM);
        }
        for (String key : List.of("created", "completed", "bids", "won", "gold_spent", "gold_earned", "highest_bid")) {
            if (ey > s.contentY + s.contentH - 11) break;
            Long v = m.auctions().get(key);
            if (v != null) {
                boolean coins = key.startsWith("gold") || key.equals("highest_bid");
                ey = s.stat2(g, ex0, ey, w, SbProfile.titleCase(key), coins ? shorten(v) : commas(v));
            }
        }
    }

    private void drawCounts(GuiGraphicsExtractor g, String label, Map<String, Long> counts, int rx, int rw, boolean icons, int mx, int my,
                            PvSearch find) {
        boolean finding = find != null && find.active();
        List<Map.Entry<String, Long>> list = new ArrayList<>();
        for (Map.Entry<String, Long> e : counts.entrySet()) {
            if (!e.getKey().equals("total") && e.getValue() > 0) {
                list.add(e);
            }
        }
        if (finding) { // matches first, order kept inside each group
            list.sort(Comparator.comparingInt(e -> find.matchesSack(e.getKey()) ? 0 : 1));
        }
        title(g, label, rx + 6, s.contentY + 5);
        Long total = counts.get("total");
        rightText(g, total != null ? "Total " + commas(total) : list.size() + " entries", rx + rw - 8, s.contentY + 5, VALUE);
        if (list.isEmpty()) {
            center(g, "None.", rx, rw, DIM);
            return;
        }
        int rowH = icons ? 18 : 11;
        int top = s.contentY + 18;
        int visible = Math.max(1, (s.contentH - 22) / rowH);
        int rows = (list.size() + 1) / 2;
        int scroll = clampScroll(rows, visible);
        int colW = (rw - 24) / 2;
        for (int i = scroll * 2; i < list.size(); i++) {
            int row = i / 2 - scroll;
            if (row >= visible) break;
            Map.Entry<String, Long> e = list.get(i);
            int x = rx + 6 + (i % 2) * (colW + 8);
            int y = top + row * rowH;
            int tx = x;
            if (icons) {
                g.item(ItemIcons.forId(e.getKey()), x, y);
                tx += 19;
                y += 4;
            }
            String val = shorten(e.getValue());
            String name = SbProfile.titleCase(e.getKey());
            tx(g, f().plainSubstrByWidth(name, x + colW - tx - f().width(val) - 6), tx, y, TEXT);
            rightText(g, val, x + colW, y, VALUE);
            if (finding && !find.matchesSack(e.getKey())) {
                g.fill(x, top + row * rowH, x + colW, top + (row + 1) * rowH, 0xA0000000);
            }
            if (hover(mx, my, x, top + row * rowH, colW, rowH)) {
                tip(List.of(line(name, VALUE), line(commas(e.getValue()), TEXT)));
            }
        }
        scrollbar(g, rx + rw - 5, top, visible * rowH, rows, visible);
    }

    /** Hypixel network rank prefix from {@code /v2/player} (same precedence Hypixel uses). */
    private static Component rank(JsonObject player) {
        String r = rankPrefix(player);
        return LegacyText.parse(r == null ? "§7None" : r);
    }

    /** The rank prefix in legacy codes ("§b[MVP§c+§b]"), or null for no rank / no player record. */
    static String rankPrefix(JsonObject player) {
        if (player == null) return null;
        String prefix = str(player, "prefix");
        if (prefix != null && !prefix.isBlank()) return prefix;
        String special = str(player, "rank");
        if (special != null && !special.equals("NORMAL")) {
            String s = switch (special) {
                case "ADMIN" -> "§c[ADMIN]";
                case "GAME_MASTER" -> "§2[GM]";
                case "MODERATOR" -> "§2[MOD]";
                case "HELPER" -> "§9[HELPER]";
                case "YOUTUBER" -> "§c[§fYOUTUBE§c]";
                default -> "§7[" + special + "]";
            };
            return s;
        }
        String plus = colorCode(str(player, "rankPlusColor"), "§c");
        if ("SUPERSTAR".equals(str(player, "monthlyPackageRank"))) {
            String base = "AQUA".equals(str(player, "monthlyRankColor")) ? "§b" : "§6";
            return base + "[MVP" + plus + "++" + base + "]";
        }
        String pkg = str(player, "newPackageRank");
        if (pkg == null || pkg.equals("NONE")) {
            pkg = str(player, "packageRank");
        }
        String s = pkg == null ? null : switch (pkg) {
            case "MVP_PLUS" -> "§b[MVP" + plus + "+§b]";
            case "MVP" -> "§b[MVP]";
            case "VIP_PLUS" -> "§a[VIP§6+§a]";
            case "VIP" -> "§a[VIP]";
            default -> null;
        };
        return s;
    }

    private static String str(JsonObject o, String key) {
        JsonElement el = o.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private static String colorCode(String name, String def) {
        if (name == null) return def;
        net.minecraft.ChatFormatting fmt = com.killer560.hub.util.ChatColors.byName(name.toLowerCase(Locale.ROOT));
        return fmt == null || !com.killer560.hub.util.ChatColors.isColor(fmt) ? def : "§" + com.killer560.hub.util.ChatColors.code(fmt);
    }
}
