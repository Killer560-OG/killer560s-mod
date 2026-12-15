package com.killer560.hub.profileviewer.screen;

import com.killer560.hub.compat.McItems;
import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.ExtraTables;
import com.killer560.hub.profileviewer.item.LegacyItems;
import com.killer560.hub.storagesearch.StorageSearchIndex;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static com.killer560.hub.profileviewer.screen.ProfileViewerScreen.inside;

/**
 * The SkyBlockPV styles' Museum tab: a category tab per museum category on the window's left edge plus Misc (special
 * items), the search box and Filter button, and one inventory grid of every item of the category (the donated item, else
 * a gray dye, lime when an item that replaces it is donated) followed by its armor sets (the first donated piece, which
 * opens the whole set under the mouse).
 */
final class SbpvMuseum {

    /** A museum item, or an armor set when {@code pieces} (its piece names, helmet first) is not null. */
    record Entry(String id, String parent, String name, List<String> pieces, String search) {
    }

    record Category(String name, List<Entry> entries) {
    }

    record Repo(List<Category> categories, Map<String, Entry> byId) {
    }

    private record Cell(ItemStack stack, List<Component> tip, List<ItemStack> drop) {
    }

    static final int LOADING = 0, ERROR = 1, READY = 2;
    private static final String[][] FILTERS = {{"All", "Donated", "Donated (Through Parent)", "Missing"}, {"All"}};
    private static final Repo NO_REPO = new Repo(List.of(), Map.of());
    private static final String DUNGEON_SKULL = java.util.Base64.getEncoder().encodeToString(("{\"textures\":{\"SKIN\":{\"url\":"
            + "\"http://textures.minecraft.net/texture/9b56895b9659896ad647f58599238af532d46db9c1b0389b8bbeb70999dab33d\"}}}")
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));

    private static Map<String, PriceData.ItemInfo> repoFor;
    private static CompletableFuture<Repo> repo;

    private final ProfileViewerScreen s;
    private final int[] filter = new int[2];
    private Repo iconsFor;
    private List<ItemStack> icons = List.of();
    private List<Cell> cells = List.of();
    private Repo keyRepo;
    private ExtraPages.MuseumView keyView;
    private int keyState = -1, keyTab, keyFilter;
    private String keyQuery;
    private Cell open;
    private long openChanged;
    private long touchedAt;

    SbpvMuseum(ProfileViewerScreen screen) {
        this.s = screen;
    }

    /** The categories from Hypixel's item list (kept by the price data), rebuilt off the render thread when that list changes. */
    private static Repo repo() {
        Map<String, PriceData.ItemInfo> items = PriceData.items();
        if (repo == null || items != repoFor) {
            repoFor = items;
            repo = CompletableFuture.supplyAsync(() -> build(items), ProfileViewerApi.EXECUTOR);
        }
        Repo r = ExtraTables.now(repo);
        return r == null ? NO_REPO : r;
    }

    static Repo build(Map<String, PriceData.ItemInfo> items) {
        Map<String, List<Entry>> plain = new LinkedHashMap<>();
        Map<String, Map<String, List<String>>> sets = new HashMap<>();
        for (Map.Entry<String, PriceData.ItemInfo> e : items.entrySet()) {
            PriceData.ItemInfo info = e.getValue();
            if (info.museumCategory() == null) continue;
            String cat = info.museumCategory().toLowerCase(Locale.ROOT), id = e.getKey();
            List<Entry> list = plain.computeIfAbsent(cat, k -> new ArrayList<>());
            if (info.museumSets().isEmpty()) {
                list.add(new Entry(id, info.museumParent(), SbpvPages.itemName(id, true), null, search(List.of(id), info.museumParent())));
            } else {
                for (String set : info.museumSets()) {
                    sets.computeIfAbsent(cat, k -> new LinkedHashMap<>()).computeIfAbsent(set, k -> new ArrayList<>()).add(id);
                }
            }
        }
        List<Category> cats = new ArrayList<>();
        Map<String, Entry> byId = new HashMap<>();
        for (Map.Entry<String, List<Entry>> c : plain.entrySet()) {
            List<Entry> entries = c.getValue();
            for (Map.Entry<String, List<String>> set : sets.getOrDefault(c.getKey(), Map.of()).entrySet()) {
                List<String> ids = new ArrayList<>(set.getValue()), names = new ArrayList<>();
                ids.sort((a, b) -> pieceRank(b) - pieceRank(a));
                for (String id : ids) names.add(SbpvPages.itemName(id, true));
                entries.add(new Entry(set.getKey(), null, null, List.copyOf(names), search(ids, set.getKey())));
            }
            for (Entry en : entries) byId.putIfAbsent(en.id(), en);
            cats.add(new Category(c.getKey(), List.copyOf(entries)));
        }
        return new Repo(List.copyOf(cats), byId);
    }

    /** Everything a search may hit, lower case: each id with its name, rarity and kind. */
    private static String search(List<String> ids, String extra) {
        StringBuilder sb = new StringBuilder();
        List<String> all = new ArrayList<>(ids);
        if (extra != null) all.add(extra);
        for (String id : all) {
            sb.append(id).append('\n');
            SkyblockItemEntry e = SkyblockItemRepository.findById(id);
            if (e != null) sb.append(e.name()).append('\n').append(e.tier()).append(' ').append(e.category()).append('\n');
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private static int pieceRank(String id) {
        SkyblockItemEntry e = SkyblockItemRepository.findById(id);
        return switch (e == null || e.category() == null ? "" : e.category().toLowerCase(Locale.ROOT)) {
            case "helmet", "hat", "mask" -> 8;
            case "chestplate" -> 7;
            case "leggings" -> 6;
            case "boots" -> 5;
            case "necklace" -> 4;
            case "cloak" -> 3;
            case "belt" -> 2;
            case "bracelet", "gloves" -> 1;
            default -> -1;
        };
    }

    private static ItemStack icon(String category) {
        return switch (category) {
            case "combat" -> new ItemStack(Items.STONE_SWORD);
            case "farming" -> new ItemStack(Items.GOLDEN_HOE);
            case "mining" -> new ItemStack(Items.STONE_PICKAXE);
            case "fishing" -> new ItemStack(Items.FISHING_ROD);
            case "foraging" -> new ItemStack(Items.JUNGLE_SAPLING);
            case "hunting" -> new ItemStack(Items.LEAD);
            case "dungeoneering" -> LegacyItems.skull(DUNGEON_SKULL, null);
            default -> new ItemStack(Items.BARRIER);
        };
    }

    /** The donated item that stands for {@code e} (its parent, or that one's parent, ...), or null. */
    private static String parentDonated(Repo r, ExtraPages.MuseumView view, Entry e, Set<String> checked) {
        String p = e.parent();
        if (p == null) return null;
        if (view.items().containsKey(p)) return p;
        Entry pe = checked.add(p) ? r.byId().get(p) : null;
        return pe == null ? null : parentDonated(r, view, pe, checked);
    }

    private static Cell dye(net.minecraft.world.item.Item item, String... lines) {
        List<Component> tip = new ArrayList<>(lines.length);
        for (String l : lines) tip.add(Component.literal(l));
        return new Cell(new ItemStack(item), tip, null);
    }

    private List<Cell> build(Repo r, int state, ExtraPages.MuseumView view, boolean misc, int f, String q) {
        Cell waiting = state == LOADING ? dye(McItems.ORANGE_DYE, "§6Loading...") : state == ERROR ? dye(Items.BEDROCK, "§cError!") : null;
        List<Cell> out = new ArrayList<>();
        if (misc) {
            if (waiting != null) return List.of(waiting);
            for (ItemStack st : view.special()) {
                if (q.isEmpty() || StorageSearchIndex.matches(StorageSearchIndex.entryFor(st), q, true)) out.add(new Cell(st, null, null));
            }
            return out;
        }
        for (Entry e : r.categories().get(s.subView).entries()) {
            if (!q.isEmpty() && !e.search().contains(q)) continue;
            if (waiting != null) {
                out.add(waiting);
                continue;
            }
            boolean armor = e.pieces() != null;
            List<ItemStack> got = view.items().get(e.id());
            if (got != null && !(armor && got.isEmpty())) {
                if (f >= 2) continue;
                if (armor) {
                    out.add(new Cell(got.get(0), null, got));
                } else {
                    for (ItemStack st : got) out.add(new Cell(st, null, null));
                }
                continue;
            }
            String parent = parentDonated(r, view, e, new HashSet<>());
            if (f == 1 || f == 3 && parent != null || f == 2 && parent == null) continue;
            Entry pe = parent == null ? null : r.byId().get(parent);
            String parentLine = parent == null ? null : "§7Parent donated: " + (pe == null || pe.name() == null ? "Unknown Item" : pe.name());
            List<String> tip = new ArrayList<>();
            if (armor) {
                tip.add(parentLine != null ? parentLine : "§cMissing Armor");
                tip.addAll(e.pieces());
            } else {
                tip.add(e.name());
                tip.add(parentLine != null ? parentLine : "§7This item has not been donated!");
            }
            out.add(dye(parent != null ? McItems.LIME_DYE : McItems.GRAY_DYE, tip.toArray(String[]::new)));
        }
        return out;
    }

    /** {@code state} LOADING / ERROR / READY; {@code view} is only read when READY. */
    void draw(GuiGraphicsExtractor g, int state, ExtraPages.MuseumView view, int mx, int my) {
        long now = System.currentTimeMillis();
        if (now - touchedAt > 10_000) { // keeps the item list loaded while the page is open
            touchedAt = now;
            PriceData.touchFromOtherFeature();
        }
        Repo r = repo();
        if (iconsFor != r) {
            iconsFor = r;
            List<ItemStack> l = new ArrayList<>();
            for (Category c : r.categories()) l.add(icon(c.name()));
            l.add(new ItemStack(Items.CAKE));
            icons = l;
        }
        int tabs = icons.size();
        s.subView = Math.max(0, Math.min(s.subView, tabs - 1));
        for (int i = 0; i < tabs; i++) {
            int tx = s.panelX + PvStyleChrome.SIDE_DX, ty = s.panelY + 20 + 22 * i;
            final int idx = i;
            PvStyleChrome.sideTab(g, s.pvStyle(), tx, ty, i == s.subView);
            g.item(icons.get(i), tx + PvStyleChrome.SIDE_ICON_DX, ty + 2);
            s.hotspots.add(new ProfileViewerScreen.Hotspot(tx, ty, 31, 20, () -> {
                s.subView = idx;
                s.pageScroll = 0;
            }));
        }
        boolean misc = s.subView == tabs - 1;
        int kind = misc ? 1 : 0;
        String query = SbpvPages.filterHeader(s, g, FILTERS[kind], filter, kind, mx, my);
        if (keyRepo != r || keyView != view || keyState != state || keyTab != s.subView || keyFilter != filter[kind] || !query.equals(keyQuery)) {
            keyRepo = r;
            keyView = view;
            keyState = state;
            keyTab = s.subView;
            keyFilter = filter[kind];
            keyQuery = query;
            cells = build(r, state, view, misc, keyFilter, query);
            open = null;
        }
        int bx = s.panelX, bw = s.panelW, fy = s.contentY + 45, fh = s.panelY + s.panelH - s.contentY - 50, n = cells.size();
        if (n == 0) {
            String t = "No Item match the input!";
            g.text(s.font(), t, bx + (bw - s.font().width(t)) / 2, fy + fh / 2 - 4, 0xFFFF5555, false);
            return;
        }
        int per = Math.max(1, Math.min((bw - 20) / 20, Math.min(20, Math.max(n / 3, 3))));
        int cols = Math.min(per, n), rows = (n + per - 1) / per, gw = cols * 20 + 4, gh = rows * 20 + 4;
        s.pageScroll = Math.max(0, Math.min(s.pageScroll, Math.max(0, gh - fh + 9) / 10));
        int x0 = bx + (bw - gw) / 2, y0 = gh <= fh ? fy + (fh - gh) / 2 : fy - s.pageScroll * 10;
        boolean in = my >= fy && my < fy + fh && !s.dropdownOpen;
        Cell over = null;
        int ox = 0, oy = 0;
        g.enableScissor(bx, fy, bx + bw, fy + fh);
        for (int i = 0; i < cols * rows; i++) {
            int x = x0 + 2 + i % cols * 20, y = y0 + 2 + i / cols * 20;
            if (y + 20 <= fy || y >= fy + fh) continue;
            PvStyleChrome.slot(g, s.pvStyle(), x, y, 20);
            if (i >= n) continue;
            Cell c = cells.get(i);
            g.item(c.stack, x + 2, y + 2);
            if (c.drop != null) {
                // The set opens on its item and stays open while the mouse is on the opened column.
                boolean onDrop = open == c && inside(mx, my, x - 2, y - 2, dropW(c), dropH(c)) && !s.dropdownOpen;
                if ((open == null || open == c) && (in && inside(mx, my, x + 2, y + 2, 16, 16) || onDrop)) {
                    over = c;
                    ox = x;
                    oy = y;
                }
            } else if (in && open == null && inside(mx, my, x, y, 20, 20)) {
                if (c.tip != null) {
                    s.pendingTooltip = c.tip;
                } else {
                    s.pendingItemTooltip = c.stack;
                }
            }
        }
        if (over != open) {
            open = over;
            openChanged = now;
        }
        float fade = Math.min(1f, (now - openChanged) / 200f);
        int dim = (int) ((open != null ? fade : 1 - fade) * 0x7F);
        if (dim > 0) g.fill(x0, y0, x0 + gw, y0 + gh, dim << 24);
        g.disableScissor();
        if (open != null) {
            for (int k = 0; k < open.drop.size(); k++) {
                int x = ox + k / 4 * 20, y = oy + k % 4 * 20;
                ItemStack st = open.drop.get(k);
                PvStyleChrome.slot(g, s.pvStyle(), x, y, 20);
                g.item(st, x + 2, y + 2);
                if (inside(mx, my, x, y, 20, 20)) s.pendingItemTooltip = st;
            }
        }
    }

    private static int dropW(Cell c) {
        return (c.drop.size() + 3) / 4 * 20 + 4;
    }

    private static int dropH(Cell c) {
        return Math.min(4, c.drop.size()) * 20 + 4;
    }
}
