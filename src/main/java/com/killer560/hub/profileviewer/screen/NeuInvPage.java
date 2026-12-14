package com.killer560.hub.profileviewer.screen;

import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.LevelTables;
import com.killer560.hub.profileviewer.data.SbProfile;
import com.killer560.hub.profileviewer.item.ItemIcons;
import com.killer560.hub.profileviewer.item.LegacyItems;
import com.killer560.hub.pricetooltip.PriceData;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * NEU Classic's Inventories page (its InventoriesPage over pv_invs): the eight numbered storage icons, three a row, with
 * the search field under them; the best six weapons and three rods (x 143), the worn armor (x 173, boots lowest) and
 * equipment (x 192), arrows and the two candies (x 173); the chosen storage in the vanilla chest texture centered on 320, 101
 * with its page arrows at 177. Keys 1-8 pick a storage, as in the original. Built once per profile, off the render thread.
 */
final class NeuInvPage {
    static final String[] NAMES = {"Inventory", "Ender Chest", "Backpacks", "Personal Vault", "Accessory Bag", "Wardrobe",
            "Fishing Bag", "Potion Bag"};
    /** Rows per page (InventoriesPage.getRowsForInventory). */
    private static final int[] PAGE_ROWS = {6, 5, 5, 6, 6, 4, 6, 6};
    private static final String[] NUMBERS = {"1", "2", "3", "4", "5", "6", "7", "8"};
    private static final Pattern FISHING_SPEED = Pattern.compile("^Fishing Speed: \\+(\\d+)");
    private static final Identifier LEFT = Identifier.withDefaultNamespace("transferable_list/unselect"),
            LEFT_ON = Identifier.withDefaultNamespace("transferable_list/unselect_highlighted"),
            RIGHT = Identifier.withDefaultNamespace("transferable_list/select"),
            RIGHT_ON = Identifier.withDefaultNamespace("transferable_list/select_highlighted");
    private static ItemStack[] icons;
    private static ItemStack arrowIcon, greenCandy, purpleCandy;

    /** One storage: its pages, each a list of rows of nine (null = no item). */
    private record View(List<ItemStack[][]> pages) {
    }

    private static final class Model {
        final View[] views = new View[NAMES.length];
        final List<ItemStack> weapons = new ArrayList<>(), rods = new ArrayList<>();
        int arrows, green, purple;
        String arrowText;
        List<Component> arrowTip;
    }

    private final ProfileViewerScreen s;
    int view;
    private int page;
    private SbProfile modelFor;
    private CompletableFuture<Model> model;

    NeuInvPage(ProfileViewerScreen s) {
        this.s = s;
    }

    /** Keys 1-8 pick a storage (InventoriesPage.keyTyped). */
    boolean key(int glfwKey) {
        int i = glfwKey - 49;
        if (i < 0 || i >= NAMES.length) return false;
        pick(i);
        return true;
    }

    private void pick(int i) {
        view = i;
        page = 0;
    }

    void scroll(int dir) {
        page += dir;
    }

    static ItemStack[] icons() {
        if (icons == null) {
            icons = new ItemStack[]{named(new ItemStack(Items.CHEST), 0), named(new ItemStack(Items.ENDER_CHEST), 1),
                    named(ItemIcons.catalogIcon("JUMBO_BACKPACK").copy(), 2), named(ItemIcons.catalogIcon("IRON_CHEST").copy(), 3),
                    named(new ItemStack(Items.GOLDEN_APPLE), 4), named(new ItemStack(Items.LEATHER_CHESTPLATE), 5),
                    named(new ItemStack(Items.COD), 6), named(new ItemStack(Items.POTION), 7)};
            arrowIcon = ItemIcons.catalogIcon("ARROW");
            greenCandy = ItemIcons.catalogIcon("GREEN_CANDY");
            purpleCandy = ItemIcons.catalogIcon("PURPLE_CANDY");
        }
        return icons;
    }

    private static ItemStack named(ItemStack st, int i) {
        st.set(DataComponents.CUSTOM_NAME, Component.literal("§7" + NAMES[i]));
        st.set(DataComponents.LORE, ItemLore.EMPTY);
        return st;
    }

    void draw(GuiGraphicsExtractor g, SbProfile p, SbProfile.Inventories inv, int mx, int my) {
        if (modelFor != p || model == null) {
            modelFor = p;
            model = CompletableFuture.supplyAsync(() -> build(p, inv), ProfileViewerApi.EXECUTOR);
        }
        int l = s.panelX, t = s.panelY;
        var font = Minecraft.getInstance().font;
        ItemStack[] ic = icons();
        boolean hov = !s.dropdownOpen;
        for (int i = 0; i < NAMES.length; i++) {
            int x = l + 19 + 34 * (i % 3), y = t + 26 + 34 * (i / 3);
            boolean on = i == view;
            g.blitSprite(RenderPipelines.GUI_TEXTURED, on ? PvStyleChrome.NEU_INV_TAB_ON : PvStyleChrome.NEU_INV_TAB, x - 2, y - 2, 20, 20);
            int o = on ? 1 : 0;
            g.item(ic[i], x + o, y + o);
            g.itemDecorations(font, ic[i], x + o, y + o, NUMBERS[i]);
            final int pick = i;
            s.hotspots.add(new ProfileViewerScreen.Hotspot(x, y, 17, 17, () -> pick(pick)));
            if (hov && mx >= x + o && mx <= x + o + 16 && my >= y + o && my <= y + o + 16) s.pendingItemTooltip = ic[i];
        }
        Model m = model.isDone() && !model.isCompletedExceptionally() ? model.getNow(null) : null;
        List<ItemStack> armor = inv.armor();
        for (int i = 0; i < 4; i++) {
            item(g, l + 173, t + 67 - 18 * i, armor.size() == 4 ? armor.get(i) : ItemStack.EMPTY, mx, my, false);
            item(g, l + 192, t + 13 + 18 * i, ProfileViewerScreen.get(inv.equipment(), i), mx, my, false);
        }
        if (m == null) return;
        for (int i = 0; i < m.weapons.size(); i++) item(g, l + 143, t + 13 + 18 * i, m.weapons.get(i), mx, my, false);
        for (int i = 0; i < m.rods.size(); i++) item(g, l + 143, t + 137 + 18 * i, m.rods.get(i), mx, my, false);
        g.item(arrowIcon, l + 173, t + 101);
        g.itemDecorations(font, arrowIcon, l + 173, t + 101, m.arrowText);
        g.item(greenCandy, l + 173, t + 119);
        g.itemDecorations(font, greenCandy, l + 173, t + 119, String.valueOf(m.green));
        g.item(purpleCandy, l + 173, t + 137);
        g.itemDecorations(font, purpleCandy, l + 173, t + 137, String.valueOf(m.purple));
        if (hov && mx > l + 173 && mx < l + 189 && my > t + 101 && my < t + 153) {
            s.pendingTooltip = my < t + 118 ? m.arrowTip : my < t + 136 ? List.of(Component.literal("§aGreen Candy §7x" + m.green))
                    : List.of(Component.literal("§5Purple Candy §7x" + m.purple));
        }

        View v = m.views[view];
        if (v == null || v.pages.isEmpty()) {
            String msg = view == 3 ? "Personal Vault API not enabled!" : view == 2 ? "Inventory API not enabled" : "Inventory API not enabled!";
            centered(g, "§c" + msg, l + 317, t + 101);
            if (view == 2) centered(g, "§cOr has no backpacks!", l + 317, t + 112);
            return;
        }
        page = Math.max(0, Math.min(page, v.pages.size() - 1));
        ItemStack[][] rows = v.pages.get(page);
        int sizeY = rows.length * 18 + 24;
        int x = l + 320 - 88, y = t + 101 - sizeY / 2;
        g.blit(RenderPipelines.GUI_TEXTURED, ProfileViewerScreen.CHEST_TEXTURE, x, y, 0f, 0f, 176, rows.length * 18 + 17, 256, 256);
        g.blit(RenderPipelines.GUI_TEXTURED, ProfileViewerScreen.CHEST_TEXTURE, x, y + rows.length * 18 + 17, 0f, 215f, 176, 7, 256, 256);
        int sel = t + 177;
        if (page > 0) arrow(g, true, l + 320 - 12, sel, mx, my);
        if (page < v.pages.size() - 1) arrow(g, false, l + 320, sel, mx, my);
        if (v.pages.size() > 1) {
            String text = "Page " + (page + 1) + "/" + v.pages.size();
            g.text(font, text, l + 320 - font.width(text) / 2, sel - 10, 0xFF949494, false);
        }
        g.text(font, NAMES[view], x + 8, y + 6, 0xFF404040, false);
        for (int r = 0; r < rows.length; r++) {
            for (int c = 0; c < 9; c++) {
                ItemStack st = rows[r][c];
                item(g, x + 8 + c * 18, y + 18 + r * 18, st == null ? ItemStack.EMPTY : st, mx, my, true);
            }
        }
    }

    /** The resource pack arrows (12 x 16, the highlighted row while the mouse is on it). */
    private void arrow(GuiGraphicsExtractor g, boolean left, int x, int y, int mx, int my) {
        boolean on = mx > x && mx < x + 12 && my > y && my < y + 16;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, left ? (on ? LEFT_ON : LEFT) : (on ? RIGHT_ON : RIGHT), left ? x - 2 : x - 2, y, 16, 16);
        s.hotspots.add(new ProfileViewerScreen.Hotspot(x, y, 12, 16, () -> page += left ? -1 : 1));
    }

    /** An item where the texture already paints its slot; a search the item fails dims it (and empty cells) as NEU does. */
    private void item(GuiGraphicsExtractor g, int x, int y, ItemStack st, int mx, int my, boolean searchDims) {
        if (!st.isEmpty()) {
            ProfileViewerScreen.rarity(g, st, x, y);
            g.item(st, x, y);
            g.itemDecorations(Minecraft.getInstance().font, st, x, y);
            if (!s.dropdownOpen && mx >= x - 1 && mx <= x + 17 && my >= y - 1 && my <= y + 17) s.pendingItemTooltip = st;
        }
        if (searchDims && s.invSearchActive() && (st.isEmpty() || !s.invMatches(st))) {
            g.fill(x, y, x + 16, y + 16, 0x64000000);
        }
    }

    private static void centered(GuiGraphicsExtractor g, String text, int cx, int cy) {
        var f = Minecraft.getInstance().font;
        g.text(f, text, cx - f.width(text) / 2, cy - 4, 0xFFFFFFFF, true);
    }

    private static Model build(SbProfile p, SbProfile.Inventories inv) {
        Model m = new Model();
        // inv_contents: the hotbar (first nine) is the last row.
        List<ItemStack> main = new ArrayList<>(inv.inventory().size() > 9 ? inv.inventory().subList(9, inv.inventory().size()) : List.of());
        main.addAll(inv.inventory().subList(0, Math.min(9, inv.inventory().size())));
        m.views[0] = paged(main, 36, PAGE_ROWS[0]);
        List<ItemStack[][]> ender = new ArrayList<>();
        for (List<ItemStack> pg : inv.enderChest()) ender.addAll(paged(pg, 45, PAGE_ROWS[1]).pages());
        m.views[1] = new View(ender);
        List<ItemStack[][]> bps = new ArrayList<>();
        for (SbProfile.Backpack bp : inv.backpacks()) bps.addAll(paged(bp.items(), Math.max(9, bp.items().size()), 6).pages());
        m.views[2] = new View(bps);
        m.views[3] = paged(inv.personalVault(), -1, PAGE_ROWS[3]);
        List<ItemStack> acc = new ArrayList<>();
        for (List<ItemStack> pg : inv.accessories()) acc.addAll(pg);
        m.views[4] = paged(acc, -1, PAGE_ROWS[4]);
        List<ItemStack[][]> wd = new ArrayList<>();
        for (List<ItemStack> pg : inv.wardrobe()) wd.addAll(paged(pg, 36, PAGE_ROWS[5]).pages());
        m.views[5] = new View(wd);
        m.views[6] = paged(inv.fishingBag(), -1, PAGE_ROWS[6]);
        m.views[7] = paged(inv.potionBag(), -1, PAGE_ROWS[7]);

        List<ItemStack> search = new ArrayList<>(inv.inventory());
        for (List<ItemStack> pg : inv.enderChest()) search.addAll(pg);
        m.weapons.addAll(best(search, 6, null, "SWORD", "BOW"));
        m.rods.addAll(best(search, 3, FISHING_SPEED, "FISHING ROD", "FISHING WEAPON"));
        for (ItemStack st : inv.quiver()) {
            if (LegacyItems.skyblockId(st).contains("ARROW")) m.arrows += st.getCount();
        }
        m.arrowText = m.arrows > 999 ? PvStyleChrome.neuShort(m.arrows) : String.valueOf(m.arrows);
        m.arrowTip = List.of(Component.literal("§7Arrows: §f" + String.format(java.util.Locale.ROOT, "%,d", m.arrows)));
        var invObj = p.memberObj("inventory");
        if (invObj != null && invObj.has("candy_inventory_contents")) {
            for (ItemStack st : LegacyItems.decodeInventory(invObj.get("candy_inventory_contents"))) {
                String id = LegacyItems.skyblockId(st);
                if (id.equals("GREEN_CANDY")) m.green += st.getCount();
                else if (id.equals("PURPLE_CANDY")) m.purple += st.getCount();
            }
        }
        return m;
    }

    /** Pages of {@code rowsPerPage} rows of nine; {@code size} is the slot count (-1: the items' own count, whole rows). */
    private static View paged(List<ItemStack> items, int size, int rowsPerPage) {
        int n = size < 0 ? (items.size() + 8) / 9 * 9 : size;
        List<ItemStack[][]> pages = new ArrayList<>();
        int per = rowsPerPage * 9;
        for (int start = 0; start < n; start += per) {
            int rows = (Math.min(per, n - start) + 8) / 9;
            ItemStack[][] grid = new ItemStack[rows][9];
            for (int j = 0; j < rows * 9; j++) {
                int k = start + j;
                grid[j / 9][j % 9] = k < items.size() ? items.get(k) : null;
            }
            pages.add(grid);
        }
        return new View(pages);
    }

    /** InventoriesPage.findBestItems: items whose rarity line names one of the types, ranked by lowest BIN (or the
     *  pattern's sum, the rods' Fishing Speed), highest first. */
    private static List<ItemStack> best(List<ItemStack> items, int count, Pattern important, String... types) {
        List<ItemStack> found = new ArrayList<>();
        List<Double> score = new ArrayList<>();
        for (ItemStack st : items) {
            if (st == null || st.isEmpty()) continue;
            ItemLore lore = st.get(DataComponents.LORE);
            if (lore == null || !typeMatches(lore, types)) continue;
            double v = 0;
            if (important == null) {
                Double bin = PriceData.lowestBin(LegacyItems.skyblockId(st));
                v = bin == null ? 0 : bin;
            } else {
                for (Component line : lore.lines()) {
                    Matcher mt = important.matcher(ChatFormatting.stripFormatting(line.getString()));
                    if (mt.find()) v += Integer.parseInt(mt.group(1));
                }
            }
            found.add(st);
            score.add(v);
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) order.add(i);
        order.sort(Comparator.comparingDouble((Integer i) -> score.get(i)).reversed());
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < Math.min(count, order.size()); i++) out.add(found.get(order.get(i)));
        return Collections.unmodifiableList(out);
    }

    private static boolean typeMatches(ItemLore lore, String... types) {
        List<Component> lines = lore.lines();
        for (int i = lines.size() - 1; i >= 0; i--) {
            String line = ChatFormatting.stripFormatting(lines.get(i).getString()).trim();
            for (String rarity : LevelTables.RARITIES) {
                if (!line.startsWith(rarity.replace('_', ' '))) continue;
                for (String type : types) {
                    if (line.contains(type)) return true;
                }
            }
        }
        return false;
    }
}
