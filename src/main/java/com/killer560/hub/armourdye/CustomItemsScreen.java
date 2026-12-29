package com.killer560.hub.armourdye;

import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.Optional;

/** The Custom Items menu: item grid and search on the left; the preview and four buttons (Customize Custom Item,
 *  Customize Custom Color, Clear Changes, Copy Look) on the right. Every change is saved at once; nothing is sent to
 *  the server. */
public class CustomItemsScreen extends WindowScreen {

    static final int SLOT = 22;
    static final int GRID_W = 9 * SLOT;
    /** This window's width, and the size of the ones it opens. */
    static final int MAX_W = 470;
    static final int MAX_H = 300;
    private static final int COL_GAP = 12;
    private static final int PREVIEW = 52;
    private static final EquipmentSlot[] ARMOUR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET};

    /** The selected real stack (live, from the inventory), or EMPTY when nothing is selected. */
    private ItemStack selectedStack = ItemStack.EMPTY;
    /** The key the selection edits (an id or UUID: key), or null for no selection. */
    private String selectedKey;
    private String selectedLabel = "";
    private boolean copyingLook;
    /** The search text, kept across rebuilds. */
    private String query = "";
    /** The stack under the mouse in this frame, or EMPTY. */
    private ItemStack hover = ItemStack.EMPTY;
    private int rightX;
    private int rightW;

    public CustomItemsScreen(Screen parent) {
        super("Custom Items", parent, MAX_W, CONTENT_Y + 168 + PAD);
    }

    static ArmourDyeConfig cfg() {
        return ArmourDyeConfig.getInstance();
    }

    /** The entry the selection has now, or null (nothing set yet). */
    public ArmourDyeEntry entry() {
        return selectedKey == null ? null : cfg().get(selectedKey);
    }

    /** The entry, created on first change. */
    ArmourDyeEntry editable() {
        return selectedKey == null ? null : cfg().getOrCreate(selectedKey, selectedLabel);
    }

    /** The live stack the selection is on, or EMPTY. */
    public ItemStack selectedStack() {
        return selectedStack;
    }

    public String selectedKey() {
        return selectedKey;
    }

    public String selectedLabel() {
        return selectedLabel;
    }

    /** Selects a real item. Its existing look is found by UUID first, then by id; a new look defaults to this item only. */
    public void select(ItemStack stack) {
        copyingLook = false;
        if (stack == null || stack.isEmpty()) {
            return;
        }
        selectedStack = stack;
        selectedLabel = stack.getHoverName().getString();
        String key = keyFor(stack);
        if (key == null) {
            selectedKey = null;
            say("That item can't be identified, so a look can't be kept for it.", true);
            return;
        }
        selectedKey = key;
    }

    /** The key a stack's look is kept under: an existing UUID or id look, else its UUID, else its Skyblock id. */
    static String keyFor(ItemStack stack) {
        String uuid = ArmourDye.uuidOf(stack);
        String id = ArmourDye.identityOf(stack);
        String uuidKey = uuid == null ? null : ArmourDyeConfig.normaliseId(ArmourDyeConfig.uuidKey(uuid));
        if (uuidKey != null && cfg().get(uuidKey) != null) {
            return uuidKey;
        }
        if (id != null && (uuidKey == null || cfg().get(id) != null)) {
            return ArmourDyeConfig.normaliseId(id);
        }
        return uuidKey;
    }

    /** Switches between this item (UUID) and every copy (id). */
    void toggleAppliesTo() {
        if (selectedStack.isEmpty() || selectedKey == null) {
            return;
        }
        String uuid = ArmourDye.uuidOf(selectedStack);
        String id = ArmourDye.identityOf(selectedStack);
        if (uuid == null || id == null) {
            say("This item has no " + (uuid == null ? "UUID" : "id") + " - it can only be keyed one way.", true);
            return;
        }
        boolean perItem = selectedKey.startsWith(ArmourDyeEntry.UUID_PREFIX);
        String to = ArmourDyeConfig.normaliseId(perItem ? id : ArmourDyeConfig.uuidKey(uuid));
        ArmourDyeEntry e = entry();
        if (e != null) {
            cfg().rekey(selectedKey, e.copyAs(to));
            cfg().save();
        }
        selectedKey = to;
        say(perItem ? "Now every copy of this item." : "Now only this exact item.", false);
    }

    /** Sets and arms the color. */
    void setColour(int argb) {
        ArmourDyeEntry e = editable();
        if (e == null) {
            return;
        }
        e.color = argb;
        e.colorEnabled = true;
        cfg().save();
    }

    /** Reset Color: the item's own color again. Also what Clear Dye does. */
    void resetColour() {
        ArmourDyeEntry e = entry();
        if (e == null) {
            return;
        }
        e.colorEnabled = false;
        e.color = 0xFFFFFFFF;
        saveOrDrop(e);
    }

    /** Clear Skin: drops the Hypixel skin and any armor-type skin an older version set. */
    void clearSkin() {
        ArmourDyeEntry e = entry();
        if (e == null) {
            return;
        }
        if (!e.skinName.isBlank()) {
            e.headTexture = "";
        }
        e.skinName = "";
        e.skin = ArmourSkin.NONE;
        e.skinAsset = "";
        saveOrDrop(e);
    }

    /** Clear on the Customize Custom Item page: the picked item's look comes off (its model and head texture). */
    void clearCustomItem() {
        ArmourDyeEntry e = entry();
        if (e == null) {
            return;
        }
        if (e.skinName.isBlank()) {
            e.headTexture = "";
        }
        e.iconModel = "";
        e.customItem = "";
        saveOrDrop(e);
    }

    /** Clear Trim Color ({@code material}) / Clear Trim Pattern. */
    void clearTrim(boolean material) {
        ArmourDyeEntry e = entry();
        if (e == null) {
            return;
        }
        if (material) {
            e.trimMaterial = "";
        } else {
            e.trimPattern = "";
        }
        saveOrDrop(e);
    }

    /** Saves after a clear; an entry left with nothing in it is removed, so the grid's "has a look" mark goes too. */
    private void saveOrDrop(ArmourDyeEntry e) {
        if (e.isEmpty() && e.customItem.isBlank() && e.skinName.isBlank() && e.trimMaterial.isBlank()
                && e.trimPattern.isBlank()) {
            cfg().remove(selectedKey);
        }
        cfg().save();
    }

    /** Sets the trim material or pattern picked from a list (blank = none). */
    void setTrimChoice(boolean material, String value) {
        ArmourDyeEntry e = editable();
        if (e == null) {
            return;
        }
        if (material) {
            e.trimMaterial = value;
        } else {
            e.trimPattern = value;
        }
        cfg().save();
    }

    /** Sets a Hypixel item skin ({@link ItemSkins}) as the item's head texture: the Skin row. */
    void applyHypixelSkin(ItemSkins.Skin skin) {
        ArmourDyeEntry e = editable();
        if (e == null || skin == null || skin.texture() == null) {
            return;
        }
        e.headTexture = skin.texture().trim();
        e.iconModel = "";
        e.skinName = skin.name();
        e.customItem = "";
        cfg().save();
    }

    /** Applies another item's model and head texture as the selection's Look; {@code pickedKey} ({@code minecraft:<id>} /
     *  {@code hypixel:<id>}) is kept so the page shows the pick on reopen. */
    void copyLookFrom(ItemStack source, String pickedKey) {
        ArmourDyeEntry e = editable();
        if (e == null || source == null || source.isEmpty()) {
            return;
        }
        String head = ArmourDye.headTextureOf(source);
        Identifier model = ArmourDye.itemModelOf(source);
        e.headTexture = head == null ? "" : head;
        e.iconModel = head != null || model == null ? "" : model.toString();
        e.customItem = pickedKey == null ? "" : pickedKey;
        e.skinName = "";
        cfg().save();
    }

    /** Removes every change from the selected item (its whole saved entry). */
    void clearChanges() {
        if (selectedKey == null || cfg().get(selectedKey) == null) {
            say("Nothing to clear.", true);
            return;
        }
        cfg().remove(selectedKey);
        cfg().save();
    }

    /** Gives {@code target} every change the selected item has (the Copy Look button). */
    void copyChangesTo(ItemStack target) {
        ArmourDyeEntry src = entry();
        if (src == null) {
            say("The selected item has no changes to copy.", true);
            return;
        }
        String key = keyFor(target);
        if (key == null) {
            say("That item can't be identified, so it can't take a look.", true);
            return;
        }
        cfg().rekey(key, src.copyAs(key));
        cfg().save();
        say("Changes copied to " + target.getHoverName().getString() + ".", false);
    }

    void say(String text, boolean bad) {
        say(text, bad ? ScreenChrome.bad() : ScreenChrome.good());
    }

    String status() {
        return status;
    }

    /** Rebuilds this screen's widgets, keeping the search text. */
    void refresh() {
        if (this.minecraft != null) {
            rebuildWidgets();
        }
    }

    /** Search: true when the item name contains EVERY word of the query, case-insensitive; blank matches all. Shared by
     *  the grid, the Custom Item page and the skins page. */
    static boolean matchesQuery(String name, String query) {
        return rank(name, query) >= 0;
    }

    /** Search rank, lower is better, -1 no match: 0 exact name, 1 starts with the query, 2 every word starts a word of the
     *  name, 3 every word is somewhere in it. */
    static int rank(String name, String query) {
        if (query == null || query.isBlank()) {
            return 3;
        }
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        String q = query.trim().toLowerCase(Locale.ROOT);
        boolean atWordStart = true;
        for (String word : q.split("\\s+")) {
            int at = lower.indexOf(word);
            if (at < 0) {
                return -1;
            }
            atWordStart &= lower.startsWith(word) || lower.contains(" " + word);
        }
        return lower.equals(q) ? 0 : lower.startsWith(q) ? 1 : atWordStart ? 2 : 3;
    }

    @Override
    protected String headerNote() {
        return cfg().isEnabledRaw() ? "" : "Custom Items is OFF in its tab - looks are saved but not drawn.";
    }

    @Override
    protected int noteColor() {
        return ScreenChrome.bad();
    }

    @Override
    protected void build() {
        rightX = left + GRID_W + COL_GAP;
        rightW = right - rightX;
        bareBox("Search", "search items by name", 64, left, top, GRID_W).setResponder(text -> query = text);

        boolean has = selectedKey != null;
        int step = CONTROL_H + GAP;
        int y = top + 16 + PREVIEW + PAD;
        String verb = rightW < 130 ? "" : "Customize "; // both would be cut to the same words
        button(verb + "Custom Item", null, rightX, y, rightW,
                () -> minecraft.setScreenAndShow(new CustomItemPickerScreen(this))).active = has;
        button(verb + "Custom Color", null, rightX, y + step, rightW,
                () -> minecraft.setScreenAndShow(new CustomColorScreen(this))).active = has;
        danger("Clear Changes", null, rightX, bottom - CONTROL_H - step, rightW, () -> {
            clearChanges();
            refresh();
        }).active = entry() != null;
        button(!copyingLook ? "Copy Look" : rightW < 130 ? "Pick an item" : "Pick item to copy to...", null, rightX,
                bottom - CONTROL_H, rightW, () -> {
            copyingLook = !copyingLook;
            refresh();
        }).active = has;
    }

    /** Top-left of grid cell {@code index}: 0-3 armor (head first), 4-30 main storage (inventory 9-35), 31-39 hotbar. */
    public int[] cellPos(int index) {
        int gridY = top + CONTROL_H + PAD;
        if (index < 4) {
            return new int[]{left + index * SLOT, gridY};
        }
        if (index < 31) {
            int r = (index - 4) / 9;
            int c = (index - 4) % 9;
            return new int[]{left + c * SLOT, gridY + SLOT + 4 + r * SLOT};
        }
        return new int[]{left + (index - 31) * SLOT, gridY + SLOT + 4 + 3 * SLOT + 4};
    }

    private ItemStack cellStack(int index) {
        Player p = Minecraft.getInstance().player;
        if (p == null) {
            return ItemStack.EMPTY;
        }
        if (index < 4) {
            return p.getItemBySlot(ARMOUR[index]);
        }
        return index < 31 ? p.getInventory().getItem(index - 4 + 9) : p.getInventory().getItem(index - 31);
    }

    /** The stack in a cell when it passes the search, else EMPTY. */
    private ItemStack shownStack(int index) {
        ItemStack stack = cellStack(index);
        return stack.isEmpty() || !matchesQuery(stack.getHoverName().getString(), query) ? ItemStack.EMPTY : stack;
    }

    private int cellAt(double x, double y) {
        for (int i = 0; i < 40; i++) {
            int[] p = cellPos(i);
            if (x >= p[0] && x < p[0] + SLOT && y >= p[1] && y < p[1] + SLOT) {
                return i;
            }
        }
        return -1;
    }

    @Override
    protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        hover = ItemStack.EMPTY;
        for (int i = 0; i < 40; i++) {
            int[] p = cellPos(i);
            ItemStack stack = shownStack(i);
            boolean sel = !selectedStack.isEmpty() && stack == selectedStack;
            ScreenChrome.slot(graphics, p[0], p[1], SLOT, sel, false);
            if (stack.isEmpty()) {
                continue;
            }
            com.killer560.hub.gui.ItemCell.draw(graphics, this.font, stack, p[0] + 1, p[1] + 1, SLOT - 2); // fitted, rarity box behind
            if (ArmourDye.entryFor(stack) != null) {
                graphics.fill(p[0] + SLOT - 4, p[1] + 1, p[0] + SLOT - 1, p[1] + 4, MenuStyle.OR); // has a look
            }
            if (mouseX >= p[0] && mouseX < p[0] + SLOT && mouseY >= p[1] && mouseY < p[1] + SLOT) {
                graphics.fill(p[0] + 1, p[1] + 1, p[0] + SLOT - 1, p[1] + SLOT - 1, 0x40FFFFFF);
                hover = stack;
            }
        }

        String title = selectedKey != null ? selectedLabel : rightW < 180 ? "Click an item" : "Click an item to change its look";
        MenuStyle.text(graphics, ScreenChrome.readable(MenuStyle.ellipsize(title, rightW)), rightX, top + 5,
                selectedKey == null ? MenuStyle.DIM : MenuStyle.TXT);
        ScreenChrome.well(graphics, rightX, top + 16, PREVIEW, PREVIEW);
        if (!selectedStack.isEmpty()) {
            graphics.pose().pushMatrix();
            graphics.pose().translate(rightX + 4, top + 20);
            graphics.pose().scale(2.75f, 2.75f);
            graphics.item(selectedStack, 0, 0);
            graphics.pose().popMatrix();
        }
    }

    @Override
    protected void drawOver(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!hover.isEmpty()) {
            graphics.setTooltipForNextFrame(this.font, Screen.getTooltipFromItem(this.minecraft, hover),
                    Optional.empty(), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int cell = cellAt(event.x(), event.y());
        if (cell >= 0) {
            ItemStack stack = shownStack(cell);
            if (stack.isEmpty()) {
                return true;
            }
            if (copyingLook && selectedKey != null) {
                copyingLook = false;
                copyChangesTo(stack);
            } else {
                select(stack);
            }
            refresh();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    /** Opens the shared color wheel; the choice is applied to the selection and the wheel returns to {@code back}. */
    static void colourPicker(Screen back, String label, int current, java.util.function.IntConsumer onChange) {
        Minecraft.getInstance().setScreenAndShow(new ColorPickerScreen(back, label + " Color", current, 0xFFFFFFFF, onChange));
    }

    @Override
    public String themeId() {
        return "custom_items";
    }
}
