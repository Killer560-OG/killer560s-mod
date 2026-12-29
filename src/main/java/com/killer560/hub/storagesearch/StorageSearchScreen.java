package com.killer560.hub.storagesearch;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** The search screen for {@link StorageSearchFeature}, drawn in the active menu theme via {@link ScreenChrome}. */
public class StorageSearchScreen extends WindowScreen implements com.killer560.hub.hud.GuiOverlays.CountsAsContainer {

    private StorageSearchIndex index;
    private List<StorageSearchIndex.Entry> results = new ArrayList<>();
    private ThemedEditBox searchBox;

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return minecraft.level == null ? 0 : results.size();
        }

        @Override
        protected String empty() {
            return minecraft.level == null ? "Join a world to search your storages." : index.entries().isEmpty()
                    ? "Nothing cached yet - open your Ender Chest pages / Backpacks once." : "No matches.";
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            StorageSearchScreen.this.drawRow(g, results.get(i), x, y, w);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            if (McInput.button(event) != 0) {
                return false;
            }
            StorageSearchFeature.onResultClicked(results.get(i), results);
            return true;
        }
    };

    public StorageSearchScreen(Screen parent, String initialQuery) {
        super("Storage Search", parent, 0, 0);
        typed.put("Search", initialQuery == null ? "" : initialQuery);
    }

    @Override
    protected void fit() {
        maxW = Math.max(320, Math.min((int) (this.width * 0.7), 520));
        maxH = Math.max(200, Math.min((int) (this.height * 0.82), 420));
    }

    @Override
    protected void build() {
        if (index == null) {
            index = StorageSearchIndex.build(true);
        }
        StorageSearchConfig cfg = StorageSearchConfig.getInstance();
        int sortW = 16;
        for (StorageSearchConfig.SortMode m : StorageSearchConfig.SortMode.values()) {
            sortW = Math.max(sortW, this.font.width("Sort: " + m.label()) + 12);
        }
        int sourceW = 84;
        int sortX = right - sourceW - GAP - sortW;
        searchBox = ScreenTip.tip(bareBox("Search", hint(), 100, left, top, sortX - GAP - left),
                "Finds items in your saved storage, chests and inventory whose name (and lore, with Lore ON) contains what you type.")
                .wellAlpha((int) Math.round(cfg.getSearchBoxOpacity() * 255 / 100.0));
        searchBox.setResponder(text -> refilter());
        focus(searchBox);
        add(sortRow(this::refilter), "Orders the results: storage order, name, stack size, newest seen, or nearest chest. Left click forward, right click back.",
                sortX, top, sortW);
        add(sourceRow(this::refilter), "Searches everywhere, or only storage, chests, your inventory, or wardrobe and pets. Left click forward, right click back.",
                right - sourceW, top, sourceW);

        int foot = footer(CONTROL_H);
        int w = 62;
        onOff("Inv", cfg.isIncludeInventory(), "ON: the items you carry are searched too.", right - w, foot, w, () -> {
            cfg.setIncludeInventory(!cfg.isIncludeInventory());
            cfg.save();
            rebuildWidgets();
        });
        onOff("Lore", cfg.isSearchLore(), "ON: the search also matches words in an item's lore, not only its name.", right - 2 * w - GAP,
                foot, w, () -> {
                    cfg.setSearchLore(!cfg.isSearchLore());
                    cfg.save();
                    rebuildWidgets();
                });
        button("Scan All", "Opens every Ender Chest page, backpack, wardrobe and pets page in turn so the search knows what is in them. Opening another menu stops it.",
                right - 3 * w - 2 * GAP, foot, w, () -> {
                    onClose();
                    StorageScanAll.start();
                });
        showAge();
        refilter();
        int y = top + CONTROL_H + GAP;
        list.place(left, y, inner, bottom - y);
    }

    /** The footer: that Chunk Cache is off (it limits what the chest search sees), else the stalest cache. */
    private void showAge() {
        StorageSearchIndex.StorageInfo oldest = null;
        for (StorageSearchIndex.StorageInfo s : index.storages()) {
            if (s.hasContents() && s.updatedMs() >= 0 && (oldest == null || s.updatedMs() < oldest.updatedMs())) {
                oldest = s;
            }
        }
        if (StorageSearchConfig.getInstance().isSearchChests() && !index.chunkCacheActive()) {
            complain("Chunk Cache is off - chests only count while their chunk is loaded.");
        } else if (oldest != null) {
            say("Oldest cache: " + oldest.label() + " · " + ageText(oldest.updatedMs(), oldest.updatedIsUpperBound()),
                    ageColor(oldest.updatedMs()));
        }
    }

    @Override
    protected String headerNote() {
        int cached = 0;
        int unopened = index.unopenedChests();
        for (StorageSearchIndex.StorageInfo s : index.storages()) {
            if (s.hasContents()) {
                cached++;
            } else {
                unopened++;
            }
        }
        return count(results.size(), "result") + "  ·  " + count(cached, "storage") + " cached"
                + (StorageSearchConfig.getInstance().isSearchChests() ? "  ·  " + count(index.knownChests(), "chest") : "")
                + (unopened > 0 ? "  ·  " + unopened + " never opened" : "");
    }

    private static String count(int n, String what) {
        return n + " " + what + (n == 1 ? "" : "s");
    }

    private static String hint() {
        return "Name, Skyblock id" + (StorageSearchConfig.getInstance().isSearchLore() ? " or lore" : "") + "...";
    }

    private void refilter() {
        StorageSearchConfig cfg = StorageSearchConfig.getInstance();
        results = index.filter(searchBox.getValue(), cfg.isSearchLore(), cfg.isIncludeInventory());
        list.reset();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if ((event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) && !results.isEmpty()) {
            StorageSearchFeature.onResultClicked(results.get(0), results);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    protected void drawOver(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int i = list.rowAt(mouseX, mouseY);
        if (i >= 0) {
            com.killer560.hub.pricetooltip.PriceTooltipFeature.drawItemTooltip(g, this.font, results.get(i).stack(), mouseX, mouseY);
        }
    }

    private void drawRow(GuiGraphicsExtractor graphics, StorageSearchIndex.Entry e, int x, int y, int w) {
        graphics.item(e.stack(), x + 3, y + 3);

        String count = "x" + e.stack().getCount();
        int countW = this.font.width(count);
        MenuStyle.text(graphics, count, x + w - 6 - countW, y + 3, MenuStyle.OR);

        int textX = x + 23;
        int nameMax = w - 23 - countW - 12;
        if (e.rarityRgb() >= 0) {
            MenuStyle.text(graphics, MenuStyle.ellipsize(e.name(), nameMax), textX, y + 3,
                    ScreenChrome.readable(0xFF000000 | e.rarityRgb()));
        } else if (!e.name().equals(e.stack().getHoverName().getString())) {
            MenuStyle.text(graphics, MenuStyle.ellipsize(e.name(), nameMax), textX, y + 3, MenuStyle.TXT);
        } else if (this.font.width(e.stack().getHoverName()) <= nameMax) {
            MenuStyle.text(graphics, ScreenChrome.readable(e.stack().getHoverName()), textX, y + 3, MenuStyle.TXT);
        } else {
            MenuStyle.text(graphics, MenuStyle.ellipsize(e.name(), nameMax), textX, y + 3, MenuStyle.TXT);
        }

        String age;
        int ageColor;
        if (e.type() == StorageSearchIndex.SourceType.INVENTORY) {
            age = "live";
            ageColor = ScreenChrome.good();
        } else {
            age = ageText(e.updatedMs(), e.updatedIsUpperBound());
            ageColor = ageColor(e.updatedMs());
        }
        int ageW = this.font.width(age);
        MenuStyle.text(graphics, age, x + w - 6 - ageW, y + 12, ageColor);
        String loc = MenuStyle.ellipsize(e.location(), w - 23 - ageW - 12);
        MenuStyle.text(graphics, ScreenChrome.readable(loc), textX, y + 12, MenuStyle.DIM);
    }

    private static String ageText(long updatedMs, boolean upperBound) {
        if (updatedMs < 0) return "updated ?";
        return upperBound ? "updated before " + StorageSearchTimestamps.ago(updatedMs) : "updated " + StorageSearchTimestamps.ago(updatedMs);
    }

    /** Accent under an hour, dim under a day, red beyond. */
    private static int ageColor(long updatedMs) {
        if (updatedMs < 0) return ScreenChrome.bad();
        long age = System.currentTimeMillis() - updatedMs;
        if (age < 3_600_000L) return MenuStyle.OR;
        return age < 86_400_000L ? MenuStyle.DIM : ScreenChrome.bad();
    }

    /** The Sort choice, here and on the Storage Search card. */
    public static SettingsButtonWidget.Builder sortRow(Runnable after) {
        StorageSearchConfig cfg = StorageSearchConfig.getInstance();
        return SettingsButtonWidget.cycling(sortText(cfg), (btn, dir) -> {
            cfg.setSortMode(dir > 0 ? cfg.getSortMode().next() : cfg.getSortMode().previous());
            cfg.save();
            btn.setMessage(sortText(cfg));
            after.run();
        });
    }

    /** The Show choice (which sources are searched), here and on the Storage Search card. */
    public static SettingsButtonWidget.Builder sourceRow(Runnable after) {
        StorageSearchConfig cfg = StorageSearchConfig.getInstance();
        return SettingsButtonWidget.cycling(sourceText(cfg), (btn, dir) -> {
            cfg.setSourceFilter(dir > 0 ? cfg.getSourceFilter().next() : cfg.getSourceFilter().previous());
            cfg.save();
            btn.setMessage(sourceText(cfg));
            after.run();
        });
    }

    private static Component sortText(StorageSearchConfig cfg) {
        return Component.literal("Sort: §6" + cfg.getSortMode().label());
    }

    private static Component sourceText(StorageSearchConfig cfg) {
        return Component.literal("Show: §6" + cfg.getSourceFilter().label());
    }

    @Override
    public String themeId() { return "storage_search"; }
}
