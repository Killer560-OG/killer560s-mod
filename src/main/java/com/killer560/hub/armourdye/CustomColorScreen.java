package com.killer560.hub.armourdye;

import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.ColorSwatch;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The Customize Custom Color page. Left: the selected item in a large preview - an armor piece is worn by an armor
 * stand, so a trim pattern shows (an inventory icon draws only the trim's color). Right, one row per change, top to
 * bottom, each with its clear on the right:
 * <ul>
 *   <li>Applies To - this item or every copy.</li>
 *   <li>Color | Reset Color. The color picker carries a Hypixel Dyes button (the dye list moved under Color).</li>
 *   <li>Skin | Clear Skin - Hypixel item skins only ({@link ItemSkins}); "Skin: N/A" when the item has none.</li>
 *   <li>Trim Color | Clear Trim Color, Trim Pattern | Clear Trim Pattern (armor only).</li>
 * </ul>
 * Every change saves at once and the preview redraws with it. Back returns to the main Custom Items page.
 */
public final class CustomColorScreen extends WindowScreen {

    private static final int CLEAR_W = 110;
    /** On a window too narrow for the long labels each row's clear only says Clear; the hover text says what. */
    private static final int SHORT_CLEAR_W = 44;
    /** The preview's well, and where its top is under {@link #top}. */
    private static final int PREVIEW = 124;
    private static final int PREVIEW_Y = 14;

    private final CustomItemsScreen main;
    private int controlX;
    private int controlW;
    private int clearW;
    /** The armor stand that wears the previewed piece; built on first draw, never added to the world. */
    private ArmorStand stand;
    private ItemStack standWears = ItemStack.EMPTY;
    private static final int PREVIEW_ID = -110_100;
    /** Set once the stand preview threw; the icon is drawn from then on. */
    private static boolean standFailed;
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-armourdye");

    public CustomColorScreen(CustomItemsScreen main) {
        super("Customize Custom Color", main, CustomItemsScreen.MAX_W, CONTENT_Y + PREVIEW_Y + PREVIEW + PAD);
        this.main = main;
    }

    private int row(int k) {
        return top + PREVIEW_Y + k * (CONTROL_H + GAP);
    }

    @Override
    protected void build() {
        controlX = left + PREVIEW + PAD;
        controlW = right - controlX;
        clearW = controlW < 2 * CLEAR_W - PAD ? SHORT_CLEAR_W : CLEAR_W;
        int mainW = controlW - clearW - GAP;
        int clearX = controlX + mainW + GAP;

        ArmourDyeEntry e = main.entry();
        boolean has = main.selectedKey() != null;
        boolean armour = ArmourDye.isArmour(main.selectedStack());

        // Row 0: whose look this is - this item, or every copy of it.
        boolean canSwitch = !main.selectedStack().isEmpty() && ArmourDye.uuidOf(main.selectedStack()) != null
                && ArmourDye.identityOf(main.selectedStack()) != null;
        button("Applies To: " + (has && main.selectedKey().startsWith(ArmourDyeEntry.UUID_PREFIX) ? "This Item" : "Every Copy"),
                null, controlX, row(0), controlW, () -> {
                    main.toggleAppliesTo();
                    rebuildWidgets();
                }).active = canSwitch;

        // Row 1: Color (its picker has the Hypixel Dyes list) | Reset Color.
        boolean coloured = e != null && e.colorEnabled;
        add(SettingsButtonWidget.builder(coloured ? ColorSwatch.label("Color", e.color) : Component.literal("Color: Off"),
                b -> openColourPicker()), null, controlX, row(1), mainW).active = has;
        clear("Reset Color", clearX, row(1), () -> main.resetColour()).active = coloured;

        // Row 2: Skin (Hypixel item skins only) | Clear Skin.
        List<ItemSkins.Skin> skins = ItemSkins.forItem(main.selectedStack());
        String skinText = e != null && !e.skinName.isBlank() ? e.skinName : skins.isEmpty() ? "N/A" : "None";
        button("Skin: " + skinText, null, controlX, row(2), mainW, () -> minecraft.setScreenAndShow(new HypixelSkinScreen(this,
                skins, e == null ? "" : e.skinName, main::applyHypixelSkin))).active = has && !skins.isEmpty();
        clear("Clear Skin", clearX, row(2), () -> main.clearSkin()).active = e != null && (!e.skinName.isBlank() || e.skin != ArmourSkin.NONE);

        // Rows 3 and 4: Trim Color and Trim Pattern (armor only), each a dropdown, each with its clear.
        addTrimRow(true, "Trim Color", e == null ? "" : e.trimMaterial, row(3), mainW, clearX, has && armour);
        addTrimRow(false, "Trim Pattern", e == null ? "" : e.trimPattern, row(4), mainW, clearX, has && armour);
    }

    private void addTrimRow(boolean material, String label, String value, int y, int mainW, int clearX, boolean enabled) {
        button(label + ": " + ChoiceListScreen.displayName(value), null, controlX, y, mainW, () -> openChoices(material))
                .active = enabled;
        clear("Clear " + label, clearX, y, () -> main.clearTrim(material)).active =
                enabled && value != null && !value.isBlank();
    }

    private SettingsButtonWidget clear(String label, int x, int y, Runnable press) {
        boolean cut = clearW < CLEAR_W;
        return button(cut ? label.substring(0, 5) : label, cut ? label : null, x, y, clearW, () -> {
            press.run();
            rebuildWidgets();
        });
    }

    /** The color picker, with a Hypixel Dyes button that opens the dye list; a picked dye lands back in the picker. */
    private void openColourPicker() {
        ArmourDyeEntry cur = main.entry();
        int start = cur == null || !cur.colorEnabled ? 0xFFFFFFFF : cur.color;
        ColorPickerScreen picker = new ColorPickerScreen(this, main.selectedLabel() + " Color", start, 0xFFFFFFFF,
                main::setColour);
        picker.withExtraButton("Hypixel Dyes...", p -> Minecraft.getInstance().setScreenAndShow(
                new DyePickerScreen(p, p::setColour, () -> main.resetColour())));
        minecraft.setScreenAndShow(picker);
    }

    private void openChoices(boolean material) {
        ArmourDyeEntry e = main.entry();
        List<String> options = new ArrayList<>();
        options.add("");
        options.addAll(material ? ArmourTrims.materials() : ArmourTrims.patterns());
        String cur = e == null ? "" : (material ? e.trimMaterial : e.trimPattern);
        minecraft.setScreenAndShow(new ChoiceListScreen(this, material ? "Trim Color" : "Trim Pattern", options, cur,
                value -> main.setTrimChoice(material, value)));
    }

    /** The large preview: the item with its look, always (this page is for changing the look). */
    @Override
    protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        ItemStack stack = main.selectedStack();
        String title = main.selectedKey() == null ? "No item selected" : main.selectedLabel();
        ScreenChrome.text(graphics, MenuStyle.ellipsize(title, inner), left, top + 1,
                main.selectedKey() == null ? MenuStyle.DIM : MenuStyle.TXT);
        int y = top + PREVIEW_Y;
        ScreenChrome.well(graphics, left, y, PREVIEW, PREVIEW);
        if (!stack.isEmpty()) {
            ArmorStand wearer = ArmourDye.isArmour(stack) && !standFailed ? standWearing(stack) : null;
            boolean drawn = false;
            if (wearer != null) {
                try {
                    // The entity is drawn as a picture-in-picture at screen coordinates, past the pose: this screen is
                    // drawn through Auto Scale's pose scale, so the well's corners (and the mouse) go through the pose
                    // first, or the stand lands beside the well at the wrong size.
                    org.joml.Matrix3x2f m = new org.joml.Matrix3x2f(graphics.pose());
                    org.joml.Vector2f a = m.transformPosition(new org.joml.Vector2f(left + 1, y + 1));
                    org.joml.Vector2f b = m.transformPosition(new org.joml.Vector2f(left + PREVIEW - 1, y + PREVIEW - 1));
                    org.joml.Vector2f mouse = m.transformPosition(new org.joml.Vector2f(mouseX, mouseY));
                    float k = (float) Math.sqrt(m.m00() * m.m00() + m.m01() * m.m01());
                    InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, Math.round(a.x), Math.round(a.y),
                            Math.round(b.x), Math.round(b.y), Math.max(1, Math.round(54 * k)), 0.0625f, mouse.x, mouse.y,
                            wearer);
                    graphics.item(stack, left + PREVIEW - 20, y + PREVIEW - 20); // the icon too, in the corner
                    drawn = true;
                } catch (RuntimeException ex) {
                    // A preview must never take the menu down: the stand is dropped and the icon drawn instead.
                    if (!standFailed) {
                        LOGGER.warn("[CustomItems] armor stand preview failed, drawing the icon instead", ex);
                    }
                    standFailed = true;
                }
            }
            if (!drawn) {
                graphics.pose().pushMatrix();
                graphics.pose().translate(left + 14, y + 14);
                graphics.pose().scale(6f, 6f);
                graphics.item(stack, 0, 0);
                graphics.pose().popMatrix();
            }
        }
    }

    /** An armor stand (never added to the world) wearing a copy of {@code stack}, or null without a world. The copy keeps
     *  the stack's id and uuid, so its look is the selection's. */
    private ArmorStand standWearing(ItemStack stack) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return null;
        }
        EquipmentSlot slot = ArmourDye.slotOf(stack);
        if (slot == null) {
            return null;
        }
        try {
            if (stand == null || stand.level() != mc.level) {
                stand = new ArmorStand(mc.level, 0, 0, 0);
                // An entity never added to a level has no id, and extracting its render state asks for one
                // (ItemModelResolver.updateForLiving -> Entity.getId threw "before ID assignment", 26.3). Any fixed id
                // will do: it only seeds item model selection, and the stand is looked up nowhere.
                stand.setId(PREVIEW_ID);
                stand.setNoBasePlate(true);
                standWears = ItemStack.EMPTY;
            }
            if (standWears != stack) {
                for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                        EquipmentSlot.FEET}) {
                    stand.setItemSlot(s, s == slot ? stack.copy() : ItemStack.EMPTY);
                }
                standWears = stack;
            }
            return stand;
        } catch (RuntimeException ex) {
            return null; // a preview must never break the menu; the icon is drawn instead
        }
    }

    /** True when the preview is drawn on an armor stand (the selected item is armor). Public for the testkit. */
    public boolean previewOnStand() {
        return stand != null && ArmourDye.isArmour(main.selectedStack()) && standWears == main.selectedStack();
    }

    @Override
    public String themeId() {
        return "custom_items";
    }
}
