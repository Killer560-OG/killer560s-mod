package com.killer560.hub.autosell;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * The Auto Sell sell list as a menu: every identity on the list, each with a Remove button. Type an identity and press
 * Add, Add Held for the item in the main hand, or Add Defaults for the built-in list of dungeon junk. Opened by
 * {@code /autosell list} and the Auto Sell tab's button.
 */
public final class AutoSellListScreen extends WindowScreen {

    private static final String FEATURE = "Auto Sell";
    private static final int ADD_W = 56;
    private static final int REMOVE_W = 54;

    private ThemedEditBox input;
    /** The sell list as its rows show it, read again on every rebuild. */
    private List<String> all = List.of();

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return all.size();
        }

        @Override
        protected String empty() {
            return "The sell list is empty.";
        }

        @Override
        protected long stamp() {
            return AutoSellConfig.getInstance().getSellIdentities().size();
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            danger("Remove", "Takes this item off the sell list. Saved at once.", x + w - REMOVE_W - 2, y, REMOVE_W,
                    () -> remove(all.get(i)));
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            ScreenChrome.text(g, MenuStyle.ellipsize(AutoSellFeature.label(all.get(i)), w - REMOVE_W - 14), x + 6, y + 7,
                    MenuStyle.TXT);
        }
    };

    public AutoSellListScreen(Screen parent) {
        super("Auto Sell List", parent, 340, 300);
    }

    @Override
    protected void build() {
        input = bareBox("Identity", "item id, e.g. ENCHANTED_REDSTONE_BLOCK", 64, left, top, inner - ADD_W - GAP);
        input.onEnter(this::addTyped);
        com.killer560.hub.gui.ScreenTip.tip(input, "A SkyBlock item id to sell, such as ENCHANTED_REDSTONE_BLOCK. Enter or Add puts it on the list.");
        primary("Add", "Adds the item id typed in the box to the sell list.", right - ADD_W, top, ADD_W, this::addTyped);
        int y = top + CONTROL_H + GAP;
        int half = (inner - GAP) / 2;
        button("Add Held", "Adds the item in your main hand to the sell list.", left, y, half, this::addHeld);
        button("Add Defaults", "Adds the built-in list of common junk items; items already on your list are kept once.",
                right - half, y, half, this::addDefaults);
        y += CONTROL_H + PAD;
        all = List.copyOf(AutoSellConfig.getInstance().getSellIdentities());
        list.place(left, y, inner, bottom - y);
        focus(input);
    }

    @Override
    protected String headerNote() {
        return all.size() + " item(s) on the list";
    }

    @Override
    protected String backTip() {
        return "Closes the sell list and goes back. The list is already saved.";
    }

    private void addDefaults() {
        AutoSellConfig cfg = AutoSellConfig.getInstance();
        int added = cfg.addDefaults();
        cfg.save();
        ModChat.send(FEATURE, ModChat.good("Added "), ModChat.value(added + " default item(s)"),
                ModChat.text(" to the sell list" + (added < AutoSellConfig.DEFAULT_SELL_IDENTITIES.size()
                        ? " (the rest were already on it)." : ".")));
    }

    private void addTyped() {
        String raw = input.getValue().trim();
        if (!raw.isEmpty()) {
            addIdentity(raw, raw.toUpperCase());
            input.setValue("");
        }
    }

    private void addHeld() {
        ItemStack held = Minecraft.getInstance().player == null ? ItemStack.EMPTY
                : Minecraft.getInstance().player.getMainHandItem();
        String identity = held.isEmpty() ? null : AutoSellFeature.identityOf(held);
        if (identity == null) {
            ModChat.send(FEATURE, ModChat.bad("Hold an item in your main hand first."));
            return;
        }
        addIdentity(identity, identity);
    }

    private static void addIdentity(String identity, String shown) {
        AutoSellConfig cfg = AutoSellConfig.getInstance();
        boolean added = cfg.addSellIdentity(identity);
        cfg.save();
        ModChat.send(FEATURE, added ? ModChat.good("Added ") : ModChat.text("Already on the list: "), ModChat.value(shown));
    }

    private static void remove(String identity) {
        AutoSellConfig cfg = AutoSellConfig.getInstance();
        cfg.removeSellIdentity(identity);
        cfg.save();
        ModChat.send(FEATURE, ModChat.text("Removed "), ModChat.value(AutoSellFeature.label(identity)),
                ModChat.text(" from the sell list."));
    }
}
