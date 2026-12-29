package com.killer560.hub.ap3;

import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.gui.FormWindow;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.SettingsButtonWidget;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * "/ap3 edit &lt;n&gt;": one node, with the fields its type reads. The Type button opens a grid of every type under it, a Use
 * node's Item button the nine hotbar slots; rows come and go with the type, and a yaw or pitch that appears for a node that
 * never had one starts at the player's view.
 *
 * <p>Every change goes through {@link Ap3Feature#editNode}, the path the commands use: it writes the chain to disk and prints
 * the same line, and {@link Ap3Node#roundToSaved()} drops the fields the type does not read, so memory holds exactly what the
 * file does. Boxes apply after a typing pause and not per key: a half-typed coordinate is a real coordinate.
 */
public class Ap3EditScreen extends FormWindow {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "ap3";

    private static final int ICON = 16;

    private final int index;
    /** Item icons, drawn over their buttons. */
    private final List<Icon> icons = new ArrayList<>();

    private boolean loaded;
    private Ap3Node.Type type;
    private Ap3Node.JumpMod jumpMod;
    private boolean precise;
    /** The {@code ss} modifier: fire only once Simon Says is done. */
    private boolean ssGate;
    /** The {@code close} suffix: fire only after a terminal is closed. */
    private boolean closeGate;
    /** The phase suffix: wait for the next P3 section or Maxor crystal phase to finish. */
    private boolean phaseWait;
    /** The {@code crystals:<n>} suffix: 1 or 2 Maxor crystal phases complete this run before the node fires; 0 = off. */
    private int crystalWait;
    /** BLINK_CHARGE: brake first and bank standing, instead of the momentum frozen while the charge banks. */
    private boolean blinkStop;
    /** USE: the Skyblock id to swap to, or null for "use whatever is held". */
    private String itemId;
    private boolean typeOpen;
    private boolean itemOpen;
    /** Whether the Yaw / Pitch text holds a real angle (the node's own, or the player's view once a type needed one). */
    private boolean yawKnown;
    private boolean pitchKnown;

    private record Icon(ItemStack stack, int x, int y) {
    }

    /** One choice in the hotbar dropdown: {@code id} null = held item; {@code slot} -1 = not on the bar. */
    private record ItemChoice(String id, int slot, ItemStack stack, String text, boolean usable) {
    }

    public Ap3EditScreen(Screen parent, int index) {
        super("AP3 node #" + (index + 1), parent);
        this.index = index;
    }

    @Override
    public String themeId() {
        return THEME_ID;
    }

    @Override
    protected boolean cheat() {
        return true;
    }

    @Override
    protected String headerNote() {
        return Ap3Feature.currentChainLabel();
    }

    @Override
    protected String gone() {
        return node() == null ? "no such node" : null;
    }

    /** A Crystal's refused height is the one message too long for a line. */
    @Override
    protected int footH() {
        return type == Ap3Node.Type.CRYSTAL ? CONTROL_H : 10;
    }

    /** The node this screen edits, or null when the chain changed under it. */
    private Ap3Node node() {
        List<Ap3Node> nodes = Ap3Feature.currentChainNodes();
        return index < 0 || index >= nodes.size() ? null : nodes.get(index);
    }

    private void load(Ap3Node n) {
        loaded = true;
        type = n.type();
        jumpMod = n.jumpMod == null ? Ap3Node.JumpMod.NONE : n.jumpMod;
        precise = n.precise;
        ssGate = n.ssGate;
        closeGate = n.closeGate;
        phaseWait = n.phaseWait;
        crystalWait = n.crystalWait;
        blinkStop = n.blinkStop;
        itemId = n.useItemId == null || n.useItemId.isBlank() ? null : n.useItemId;
        yawKnown = type.usesYaw();
        pitchKnown = type.usesPitch();
        fill("X", fmt(n.x));
        fill("Y", fmt(n.y));
        fill("Z", fmt(n.z));
        fill("Width", fmt(n.width));
        fill("Length", fmt(n.length));
        fill("Yaw", yawKnown ? fmt(n.yaw) : "");
        fill("Pitch", pitchKnown ? fmt(n.pitch) : "");
        fill("Wait ms", String.valueOf(n.waitAfterMs));
        fill("Name", n.name == null ? "" : n.name);
        fill("Leap counter", String.valueOf(n.leapCounter));
        fill("Section done", String.valueOf(n.sectionDone));
        fill("Blink ticks", n.blinkTicks > 0 ? String.valueOf(n.blinkTicks) : "");
        fill("Crystal height", n.crystalHeight > 0 ? fmt(n.crystalHeight) : "");
    }

    @Override
    protected void list() {
        if (!loaded) {
            load(node());
        }
        icons.clear();
        row(button("Type: §6" + type.label() + arrow(typeOpen), () -> {
            typeOpen = !typeOpen;
            itemOpen = false;
            rebuildWidgets();
        }));
        if (typeOpen) {
            List<Cell> types = new ArrayList<>();
            for (Ap3Node.Type t : Ap3Node.Type.values()) {
                types.add(choice(t.label(), t == type, () -> chooseType(t)));
            }
            grid(4, types);
        }
        row(field("X", 12), field("Y", 12), field("Z", 12));

        // A type without a yaw has its box square to the world: width is east-west, length north-south.
        boolean world = !type.usesYaw();
        Cell afterSs = onOff("After SS", ssGate, () -> ssGate = !ssGate);
        List<Cell> cells = new ArrayList<>();
        cells.add(field("Width", world ? "Width X" : "Width", 46));
        cells.add(field("Length", world ? "Length Z" : "Length", 50));
        if (type.usesYaw()) {
            cells.add(field("Yaw", 26));
            if (type.usesPitch()) {
                cells.add(field("Pitch", 30));
            }
        }
        cells.add(field("Wait ms", 46));
        cells.add(type.usesName() ? field("Name", 30) : afterSs);
        cells.add(field("Leap counter", 70)); // 0 = none
        cells.add(onOff("After terminal", closeGate, () -> closeGate = !closeGate));
        cells.add(onOff("After next phase", phaseWait, () -> phaseWait = !phaseWait));
        cells.add(field("Section done", 70)); // 0 = none, 1-4 = wait for that P3 section to be done
        if (type.usesBlinkTicks()) {
            cells.add(field("Blink ticks", 58)); // to bank or fire, 1-20; blank or 0 = the max
        } else if (type == Ap3Node.Type.CRYSTAL) {
            // The Spring Boots height in blocks, as /ap3 add crystal <n>; blank = the crystal above the node.
            cells.add(field("Crystal height", "Height", 38));
        }
        cells.add(cycle("After Crystal Phases: §6" + (crystalWait == 0 ? "off" : crystalWait),
                dir -> crystalWait = SettingsButtonWidget.step(crystalWait, dir, 3)));
        pairs(cells);

        if (type == Ap3Node.Type.BLINK_CHARGE) {
            row(button("Momentum: §6" + (blinkStop ? "stop first" : "kept (frozen while charging)"), () -> {
                blinkStop = !blinkStop;
                save();
                rebuildWidgets();
            }));
        }
        if (type.usesItem()) {
            ItemStack shown = hotbarStack(itemId);
            row(withIcon(shown, button("Item: " + (itemId == null ? "§7held item / none" : "§6" + itemName(shown, itemId)
                    + (shown == null ? " §c(not in hotbar)" : "")) + arrow(itemOpen), () -> {
                itemOpen = !itemOpen;
                typeOpen = false;
                rebuildWidgets();
            })));
            if (itemOpen) {
                grid(2, itemChoices().stream().map(this::choiceCell).toList());
            }
        }
        // A Stopwatch's wait row holds its name, so its After SS switch sits here instead.
        cells = new ArrayList<>();
        if (type.usesName()) {
            cells.add(afterSs);
        }
        cells.add(cycle("Jump / Edge: §6" + jumpMod.name().toLowerCase(Locale.ROOT),
                dir -> jumpMod = SettingsButtonWidget.step(jumpMod, dir)));
        if (type.usesPrecise()) {
            cells.add(onOff("Precise", precise, () -> precise = !precise));
        }
        pairs(cells);
        Cell position = button("Position from me", () -> fillFromPlayer(true, false));
        if (type.usesYaw()) {
            row(position, button("Look from me", () -> fillFromPlayer(false, true)));
        } else {
            row(position);
        }
    }

    /** {@code cell} with {@code stack}'s icon at its left edge. */
    private Cell withIcon(ItemStack stack, Cell cell) {
        return (x, y, w) -> {
            cell.put(x, y, w);
            if (stack != null) {
                icons.add(new Icon(stack, x + 2, y + (controlH - ICON) / 2));
            }
        };
    }

    private Cell choiceCell(ItemChoice c) {
        return withIcon(c.stack(), (x, y, w) -> {
            String label = MenuStyle.ellipsize(c.text(), w - 2 * (ICON + 6));
            add(SettingsButtonWidget.builder(Component.literal((c.usable() ? "" : "§8") + label), b -> chooseItem(c))
                    .toggle(c.usable() && Objects.equals(c.id(), itemId)), null, x, y, w).active = c.usable();
        });
    }

    /**
     * The Type dropdown's pick. A yaw or pitch box that appears for a node that never had that angle starts at his
     * current view, as a freshly placed node would. Going the other way, a box that lay along an east or west yaw has
     * its width and length swapped, so dropping the yaw does not turn the box on the ground (the same rule
     * {@link Ap3Node#clearUnusedFields()} applies on apply), and swapped back when a yaw type returns with that yaw.
     */
    private void chooseType(Ap3Node.Type t) {
        Ap3Node.Type old = type;
        type = t;
        typeOpen = false;
        if (old.usesYaw() != t.usesYaw() && (old.usesYaw() || yawKnown)) {
            Double yaw = number("Yaw");
            if (yaw != null && Math.abs(Math.abs(Math.round(Mth.wrapDegrees(yaw.floatValue()) / 90f) * 90f) - 90f) < 1e-3f) {
                String width = textOf("Width");
                fill("Width", textOf("Length"));
                fill("Length", width);
            }
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (t.usesYaw() && !yawKnown && player != null) {
            fill("Yaw", fmt(Mth.wrapDegrees(Ap3FreezeState.placementYaw(player))));
            yawKnown = true;
        }
        if (t.usesPitch() && !pitchKnown && player != null) {
            fill("Pitch", fmt(Mth.clamp(Ap3FreezeState.placementPitch(player), -90f, 90f)));
            pitchKnown = true;
        }
        save();
        rebuildWidgets();
    }

    private void chooseItem(ItemChoice choice) {
        itemId = choice.id();
        itemOpen = false;
        save();
        rebuildWidgets();
    }

    /**
     * What the hotbar dropdown offers: "held item / none", then hotbar slots 1-9 in order, then the node's saved item
     * when it is no longer on the bar (so opening the editor never loses it). A slot holding an item with no Skyblock
     * id is listed but cannot be picked - a Use node finds its item by that id ({@code ItemIdentity.findHotbarSlotById}),
     * the same identity it is recorded with at placement.
     */
    private List<ItemChoice> itemChoices() {
        List<ItemChoice> out = new ArrayList<>();
        out.add(new ItemChoice(null, -1, null, "Held item / none", true));
        LocalPlayer player = Minecraft.getInstance().player;
        boolean savedOnBar = itemId == null;
        for (int slot = 0; slot <= 8; slot++) {
            ItemStack stack = player == null ? ItemStack.EMPTY : player.getInventory().getItem(slot);
            if (stack.isEmpty()) {
                out.add(new ItemChoice(null, slot, null, (slot + 1) + ": empty", false));
                continue;
            }
            String id = ItemIdentity.skyblockId(stack);
            String name = itemName(stack, id);
            if (id == null || id.isBlank()) {
                out.add(new ItemChoice(null, slot, stack, (slot + 1) + ": " + name + " (no id)", false));
                continue;
            }
            savedOnBar |= id.equalsIgnoreCase(itemId);
            out.add(new ItemChoice(id, slot, stack, (slot + 1) + ": " + name, true));
        }
        if (!savedOnBar) {
            out.add(new ItemChoice(itemId, -1, null, itemId + " (saved, not in hotbar)", true));
        }
        return out;
    }

    /** The hotbar stack whose Skyblock id is {@code id}, or null. */
    private static ItemStack hotbarStack(String id) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (id == null || player == null) {
            return null;
        }
        int slot = ItemIdentity.findHotbarSlotById(player, id);
        return slot < 0 ? null : player.getInventory().getItem(slot);
    }

    private static String itemName(ItemStack stack, String id) {
        if (stack == null || stack.isEmpty()) {
            return id == null ? "" : id;
        }
        String name = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        return name == null || name.isBlank() ? (id == null ? "" : id) : name.trim();
    }

    /** Fills the position or look boxes from where he stands. */
    private void fillFromPlayer(boolean position, boolean look) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        if (position) {
            fill("X", fmt(player.getX()));
            fill("Y", fmt(player.getY()));
            fill("Z", fmt(player.getZ()));
        }
        if (look) {
            fill("Yaw", fmt(Mth.wrapDegrees(Ap3FreezeState.placementYaw(player))));
            fill("Pitch", fmt(Mth.clamp(Ap3FreezeState.placementPitch(player), -90f, 90f)));
        }
        save();
    }

    /**
     * Reads every box on screen, refuses the whole save if any of them is not a number, and applies the rest in one
     * {@link Ap3Feature#editNode} call. Fields the type does not show are not read; {@link Ap3Node#roundToSaved()}
     * clears them, so they are not saved either.
     *
     * <p>All-or-nothing on purpose: applying the valid half of a form and reporting the other half as an error
     * leaves the node in a state he did not ask for and did not see.
     */
    @Override
    protected boolean save() {
        if (node() == null) {
            return refuse("That node is gone - the chain changed.");
        }
        Double nx = number("X");
        Double ny = number("Y");
        Double nz = number("Z");
        Double nlen = number("Length");
        Double nwid = number("Width");
        Double nwait = number("Wait ms");
        Double nleap = textOf("Leap counter").isBlank() ? Double.valueOf(0) : number("Leap counter");
        Double nsection = textOf("Section done").isBlank() ? Double.valueOf(0) : number("Section done");
        Double nblink = !type.usesBlinkTicks() || textOf("Blink ticks").isBlank() ? Double.valueOf(0) : number("Blink ticks");
        Double nyaw = type.usesYaw() ? number("Yaw") : Double.valueOf(0);
        Double npitch = type.usesPitch() ? number("Pitch") : Double.valueOf(0);
        Double ncrystal = type != Ap3Node.Type.CRYSTAL || textOf("Crystal height").isBlank() ? Double.valueOf(0)
                : number("Crystal height");
        if (nx == null || ny == null || nz == null || nyaw == null || npitch == null
                || nlen == null || nwid == null || nwait == null || nleap == null || nsection == null || nblink == null
                || ncrystal == null) {
            return refuse("One of the numbers is not a number - nothing was changed.");
        }
        if (ncrystal < 0 || ncrystal > Ap3Node.MAX_CRYSTAL_HEIGHT) {
            // The command's rule (/ap3 add crystal <n>): above 0 up to the max, or blank for the crystal above the node.
            return refuse("Crystal height: above 0 up to " + fmt(Ap3Node.MAX_CRYSTAL_HEIGHT)
                    + " blocks, or blank for the crystal above - nothing was changed.");
        }
        if (Math.abs(nx) > Ap3Store.MAX_ABS_COORD || Math.abs(ny) > Ap3Store.MAX_ABS_COORD
                || Math.abs(nz) > Ap3Store.MAX_ABS_COORD) {
            return refuse("Coordinates are limited to +/-" + (int) Ap3Store.MAX_ABS_COORD + ".");
        }
        // The setters clamp length, width and wait to their own limits, and pitch to +/-90. Yaw is left
        // uncapped on purpose: this mod never wraps a yaw to 0..360 - see the project's CLAUDE.md.
        final String newName = type.usesName() && !textOf("Name").isBlank() ? textOf("Name").trim() : null;
        final String newItem = type.usesItem() ? itemId : null;
        final Ap3Node.Type newType = type;
        Ap3Feature.editNode(index, "everything", node -> {
            node.x = nx;
            node.y = ny;
            node.z = nz;
            // A type without a yaw already had its box turned to the world in chooseType (or never had a yaw), so the
            // width and length typed here are its X and Z extents and the yaw is simply 0.
            node.yaw = (float) (double) nyaw;
            node.pitch = (float) Math.max(-90.0, Math.min(90.0, npitch));
            node.setLength(nlen);
            node.setWidth(nwid);
            node.setWaitAfterMs((int) Math.round(nwait));
            node.setLeapCounter((int) Math.round(nleap));
            node.sectionDone = (int) Math.max(0, Math.min(4, Math.round(nsection)));
            node.setBlinkTicks(newType.usesBlinkTicks() ? (int) Math.round(nblink) : 0);
            node.blinkStop = newType == Ap3Node.Type.BLINK_CHARGE && blinkStop;
            node.setCrystalHeight(newType == Ap3Node.Type.CRYSTAL ? ncrystal : 0);
            node.type = newType;
            node.jumpMod = jumpMod;
            node.ssGate = ssGate;
            node.closeGate = closeGate;
            node.phaseWait = phaseWait;
            node.crystalWait = crystalWait;
            if (newType.usesPrecise()) {
                node.precise = precise;
            }
            node.name = newName == null ? null : newName.substring(0, Math.min(16, newName.length()));
            node.useItemId = newItem;
        });
        say("Saved", MenuStyle.DIM);
        return true;
    }

    private boolean refuse(String why) {
        complain(why);
        return false;
    }

    /** A float angle (yaw, pitch) at the decimal it was typed as - see {@link Ap3Node#savedAngle}. */
    private static String fmt(float v) {
        return fmt(Ap3Node.savedAngle(v));
    }

    private static String fmt(double v) {
        return fmt(v, Ap3Node.SAVED_DECIMALS);
    }

    @Override
    protected void drawOver(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        for (Icon icon : icons) {
            graphics.item(icon.stack(), icon.x(), icon.y());
        }
    }
}
