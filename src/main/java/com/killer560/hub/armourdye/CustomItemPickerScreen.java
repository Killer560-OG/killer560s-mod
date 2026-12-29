package com.killer560.hub.armourdye;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.itembrowser.SkyblockItemStackFactory;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The Custom Item page: search every Minecraft item and every Hypixel catalog item by name, pick one, and
 * see it large. Apply gives the selected item that item's look (its model, and its head texture when it has one), so
 * the selected item shows as the picked one. Nothing is sent to the server.
 * <p>
 * Clear takes the applied item off the selection, and reopening the page shows the item applied last, picked and scrolled to (the entry keeps its key,
 * {@link ArmourDyeEntry#customItem}).
 */
public final class CustomItemPickerScreen extends WindowScreen {

    /** One searchable item: a Minecraft item or a Hypixel catalog entry. */
    private record Choice(String name, String source, Item minecraft, SkyblockItemEntry hypixel) {

        /** {@code minecraft:<registry id>} or {@code hypixel:<Skyblock id>}: what {@link ArmourDyeEntry#customItem} keeps. */
        String key() {
            return hypixel != null ? "hypixel:" + hypixel.id() : "minecraft:" + BuiltInRegistries.ITEM.getKey(minecraft).getPath();
        }
    }

    private static final int MAX_RESULTS = 400;
    private static final int LIST_W = 220;

    private final CustomItemsScreen main;
    private final List<Choice> all = new ArrayList<>();
    private final List<Choice> shown = new ArrayList<>();
    private Choice picked;
    private ItemStack pickedStack = ItemStack.EMPTY;
    private int rightX;
    private int rightW;
    private List<String> noItem = List.of();
    private ThemedEditBox search;

    private final RowList list = new RowList(TEXT_ROW_H) {
        @Override
        protected int size() {
            return shown.size();
        }

        @Override
        protected String empty() {
            return "No item matches that search.";
        }

        @Override
        protected boolean selected(int i) {
            return shown.get(i) == picked;
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            pick(shown.get(i));
            rebuildWidgets();
            return true;
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            ScreenChrome.text(g, MenuStyle.ellipsize(shown.get(i).name(), w - 12), x + 6, y + 5,
                    hover || selected(i) ? MenuStyle.OR_HOVER : MenuStyle.TXT);
        }
    };

    public CustomItemPickerScreen(CustomItemsScreen main) {
        super("Custom Item", main, CustomItemsScreen.MAX_W, CustomItemsScreen.MAX_H);
        this.main = main;
    }

    @Override
    protected void build() {
        boolean first = all.isEmpty();
        if (first) {
            loadChoices();
            selectApplied();
        }
        int listW = Math.min(LIST_W, inner - PAD - 104); // 104: what Apply to Selected needs
        search = bareBox("Search", "search Minecraft and Hypixel items", 64, left, top, listW);
        search.setResponder(text -> {
            applyFilter();
            list.reset();
        });
        applyFilter();
        int y = top + CONTROL_H + GAP;
        list.place(left, y, listW, bottom - y);
        if (first && picked != null) {
            list.scrollTo(shown.indexOf(picked));
        }
        focus(search);

        rightX = left + listW + PAD;
        rightW = right - rightX;
        noItem = main.selectedKey() == null ? MenuStyle.wrap("Select an item in the grid first.", rightW, 3) : List.of();
        // Clear: takes the applied item off the selection, and empties the search. It sits under Apply to Selected
        button("Clear", null, rightX, bottom - CONTROL_H, rightW, () -> {
            main.clearCustomItem();
            pick(null);
            search.setValue("");
            rebuildWidgets();
        }).active = main.selectedKey() != null;
        // Apply: give the selected item the picked item's look.
        primary("Apply to Selected", null, rightX, bottom - CONTROL_H * 2 - GAP, rightW, () -> {
            main.copyLookFrom(pickedStack, picked.key());
            onClose();
        }).active = picked != null && main.selectedKey() != null;
    }

    private void pick(Choice c) {
        picked = c;
        pickedStack = c == null ? ItemStack.EMPTY : stackFor(c);
    }

    /** Every Minecraft item with a name, then every Hypixel catalog item. Built once per open of the page. */
    private void loadChoices() {
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == net.minecraft.world.item.Items.AIR) {
                continue;
            }
            String name = new ItemStack(item).getHoverName().getString();
            if (!name.isBlank()) {
                all.add(new Choice(name, "Minecraft item", item, null));
            }
        }
        for (SkyblockItemEntry entry : SkyblockItemRepository.getItems()) {
            if (entry.name() != null && !entry.name().isBlank()) {
                all.add(new Choice(entry.name(), "Hypixel item", null, entry));
            }
        }
    }

    /** Picks the item the selection has applied (its saved key); a search for its name puts it on the list. */
    private void selectApplied() {
        ArmourDyeEntry e = main.entry();
        if (e == null || e.customItem == null || e.customItem.isBlank()) {
            return;
        }
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).key().equals(e.customItem)) {
                pick(all.get(i));
                if (i >= MAX_RESULTS) {
                    typed.put("Search", picked.name());
                }
                return;
            }
        }
    }

    /** The item picked on this page now, or null. Public for the testkit. */
    public String pickedKey() {
        return picked == null ? null : picked.key();
    }

    private void applyFilter() {
        shown.clear();
        List<List<Choice>> ranked = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (Choice c : all) {
            int r = CustomItemsScreen.rank(c.name(), search.getValue());
            if (r >= 0) {
                ranked.get(r).add(c);
            }
        }
        for (List<Choice> bucket : ranked) {
            shown.addAll(bucket.subList(0, Math.min(bucket.size(), MAX_RESULTS - shown.size())));
        }
    }

    /** The stack a choice shows as. Built on pick, not per frame. */
    private static ItemStack stackFor(Choice c) {
        return c.hypixel() != null ? SkyblockItemStackFactory.build(c.hypixel()) : new ItemStack(c.minecraft());
    }

    /** The picked item, large, drawn without any saved look on it. */
    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        ScreenChrome.text(g, MenuStyle.ellipsize(picked == null ? "Pick an item" : picked.name(), rightW), rightX, top + 1,
                picked == null ? MenuStyle.DIM : MenuStyle.TXT);
        if (picked != null) {
            ScreenChrome.text(g, picked.source(), rightX, top + 12, MenuStyle.DIM);
        }
        int y = top + CONTROL_H + GAP;
        ScreenChrome.well(g, rightX, y, 96, 96);
        if (!pickedStack.isEmpty()) {
            g.pose().pushMatrix();
            g.pose().translate(rightX + 12, y + 12);
            g.pose().scale(4.5f, 4.5f);
            ArmourDye.withoutOverrides(() -> g.item(pickedStack, 0, 0));
            g.pose().popMatrix();
        }
        for (int i = 0; i < noItem.size(); i++) {
            ScreenChrome.text(g, noItem.get(i), rightX, y + 100 + i * 10, MenuStyle.DIM);
        }
    }

    @Override
    public String themeId() {
        return "custom_items";
    }
}
