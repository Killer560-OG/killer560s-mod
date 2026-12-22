package com.killer560.hub.ap3;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.SettingsButtonWidget;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "/ap3 edit &lt;n&gt;" - one node, the fields its type uses, editable.
 *
 * <p>killer560 (2026-09-29): "add in /ap3 edit (node number). This should pop up a gui showing the coordinates
 * of the node the width and length of it any things like jump or edge attached to it and the pitch and yaw of
 * it. Everything for that node should be editable there."
 *
 * <p>killer560 (2026-10-06): "for the edit menu make it so the type is a drop down of sorts"; "For nodes like align
 * i do not need yaw or pitch so dont have it saved, if i swap to a look node then add those boxes in"; "For use item
 * have it be where it reads my hotbar and that is a dropdown where i click on the item"; and the close gate is gone.
 * So: the Type button opens a grid of every type (the same expand-in-place dropdown as {@code /ar edit}'s Await
 * Secrets, so nothing is ever drawn over another control), and the panel shows only the rows the chosen type reads -
 * {@link Ap3Node.Type#usesYaw()}, {@link Ap3Node.Type#usesPitch()}, {@link Ap3Node.Type#usesItem()},
 * {@link Ap3Node.Type#usesName()}, {@link Ap3Node.Type#usesPrecise()}. Rows come and go the moment the type changes;
 * a yaw or pitch that appears for a node that never had one starts at his current view. A Use node's item is a
 * second dropdown listing his nine hotbar slots, plus "held item" and the node's saved item when it is no longer
 * on the bar.
 *
 * <p><b>Every change goes through {@link Ap3Feature#editNode}</b>, which is the same path the commands use: it
 * writes the chain to disk and prints the same confirmation line, and its {@link Ap3Node#roundToSaved()} drops the
 * fields the type does not read, so what is in memory after an apply is exactly what the file holds.
 *
 * <p>Applied after a typing pause, Enter, leaving a box, a switch click or closing, rather than per keystroke, because a half-typed coordinate is a real coordinate: typing
 * "-" then "1" then "2" through a live responder would move the node to -1 on the way to -12, and a node that
 * moves while you are typing its position is worse than one that waits.
 */
public class Ap3EditScreen extends Screen implements MenuThemedScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "ap3";

    @Override
    public String themeId() {
        return THEME_ID;
    }

    /** {x, y, w, h} of the themed panel as last drawn (the testkit samples it). */
    private int[] themedBounds = new int[4];

    @Override
    public int[] themedPanelBounds() {
        return themedBounds.clone();
    }

    private static final int PANEL_W = 300;
    private static final int PAD = 10;
    private static final int GAP = 4;
    /** Row and line height, shrunk by init when the panel would not fit the window. */
    private int rowH = 16;
    private int lineH = 20;
    private static final int TYPE_COLS = 4;
    private static final int ITEM_COLS = 2;
    private static final int ICON = 16;

    private final Screen parent;
    private final int index;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int statusY;
    private String status = "";

    /** The boxes on screen now, so apply can read them back by name. */
    private final List<Field> fields = new ArrayList<>();
    /** Box text carried across a rebuild - the type changing adds or removes rows. */
    private final Map<String, String> pending = new HashMap<>();
    /** Label text per field: Width reads "Width X" (and Length "Length Z") for a type with no yaw. */
    private final Map<String, String> labels = new HashMap<>();
    /** Item icons drawn over their buttons after the widgets (hotbar dropdown and the Item button). */
    private final List<Icon> icons = new ArrayList<>();

    private boolean loaded;
    private Ap3Node.Type type;
    private Ap3Node.JumpMod jumpMod;
    private boolean precise;
    /** The {@code ss} modifier: fire only once Simon Says is done. */
    private boolean ssGate;
    /** The {@code close} suffix: fire only after a terminal is closed. */
    private boolean closeGate;
    private boolean phaseWait;
    private int crystalWait;
    /** USE: the Skyblock id to swap to, or null for "use whatever is held". */
    private String itemId;
    private boolean typeOpen;
    private boolean itemOpen;
    /** Whether the Yaw / Pitch text holds a real angle (the node's own, or his view once a type needed one). */
    private boolean yawKnown;
    private boolean pitchKnown;

    private record Field(String label, EditBox box, int labelX) {
    }

    private record Icon(ItemStack stack, int x, int y) {
    }

    /** One choice in the hotbar dropdown: {@code id} null = held item; {@code slot} -1 = not on the bar. */
    private record ItemChoice(String id, int slot, ItemStack stack, String text, boolean usable) {
    }

    public Ap3EditScreen(Screen parent, int index) {
        super(Component.literal("AP3 node #" + (index + 1)));
        this.parent = parent;
        this.index = index;
    }

    /** The node this screen edits, or null when the chain changed under it. */
    private Ap3Node node() {
        List<Ap3Node> nodes = Ap3Feature.currentChainNodes();
        return index < 0 || index >= nodes.size() ? null : nodes.get(index);
    }

    @Override
    protected void init() {
        capture();
        icons.clear();
        Ap3Node n = node();
        if (n == null) {
            panelW = Math.min(PANEL_W, this.width - 8);
            panelH = 70;
            panelX = (this.width - panelW) / 2;
            panelY = (this.height - panelH) / 2;
            statusY = -1;
            this.addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Close"), b -> onClose())
                    .bounds(panelX + PAD, panelY + 40, panelW - PAD * 2, 20).build());
            return;
        }
        if (!loaded) {
            loaded = true;
            type = n.type();
            jumpMod = n.jumpMod == null ? Ap3Node.JumpMod.NONE : n.jumpMod;
            precise = n.precise;
            ssGate = n.ssGate;
            closeGate = n.closeGate;
            phaseWait = n.phaseWait;
            crystalWait = n.crystalWait;
            blinkStop = n.blinkStop;
            itemId =n.useItemId == null || n.useItemId.isBlank() ? null : n.useItemId;
            pending.put("X", fmt(n.x));
            pending.put("Y", fmt(n.y));
            pending.put("Z", fmt(n.z));
            pending.put("Width", fmt(n.width));
            pending.put("Length", fmt(n.length));
            pending.put("Wait ms", String.valueOf(n.waitAfterMs));
            pending.put("Leap counter", String.valueOf(n.leapCounter));
            pending.put("Section done", String.valueOf(n.sectionDone));
            pending.put("Blink ticks", n.blinkTicks > 0 ? String.valueOf(n.blinkTicks) : "");
            pending.put("Crystal height", n.crystalHeight > 0 ? fmt(n.crystalHeight) : "");
            pending.put("Name", n.name == null ? "" : n.name);
            yawKnown = type.usesYaw();
            pitchKnown = type.usesPitch();
            pending.put("Yaw", yawKnown ? fmt(n.yaw) : "");
            pending.put("Pitch", pitchKnown ? fmt(n.pitch) : "");
        }

        // The panel is as tall as the rows laid out: build once at the top of the screen to measure, shrinking the
        // rows until it fits the window, then build again centered.
        int avail = this.height - 8;
        for (int[] s : new int[][]{{16, 4}, {14, 3}, {12, 2}}) {
            rowH = s[0];
            lineH = rowH + s[1];
            panelY = 0;
            build();
            if (panelH <= avail) {
                break;
            }
        }
        int h = panelH;
        panelY = Math.max(4, (this.height - h) / 2);
        this.clearWidgets();
        fields.clear();
        icons.clear();
        build();
    }

    /** One half-width control of the flowing rows. */
    private interface Cell {
        void put(int x, int y, int w);
    }

    /** Lays the cells two to a row (an odd last one takes the whole row); returns the y after them. */
    private int flow(List<Cell> cells, int x, int y, int w) {
        int half = (w - GAP) / 2;
        for (int i = 0; i < cells.size(); i += 2) {
            if (i + 1 < cells.size()) {
                cells.get(i).put(x, y, half);
                cells.get(i + 1).put(x + half + GAP, y, w - half - GAP);
            } else {
                cells.get(i).put(x, y, w);
            }
            y += lineH;
        }
        return y;
    }

    private Cell field(String label, String shown, int labelW) {
        return (cx, cy, cw) -> addField(cx, cy, cw, label, shown, labelW);
    }

    private Cell field(String label, int labelW) {
        return field(label, label, labelW);
    }

    private Cell closeGateCell() {
        return (cx, cy, cw) -> button(onOff("After terminal", closeGate).getString(), b -> {
            closeGate = !closeGate;
            b.setMessage(onOff("After terminal", closeGate));
            apply();
        }, cx, cy, cw, rowH);
    }

    /** Builds every widget for the current type and row size, and sets {@link #panelH} from what it laid out. */
    private void build() {
        List<ItemChoice> choices = type.usesItem() && itemOpen ? itemChoices() : List.of();
        int typeRows = (Ap3Node.Type.values().length + TYPE_COLS - 1) / TYPE_COLS;
        int itemRows = (choices.size() + ITEM_COLS - 1) / ITEM_COLS;
        panelW = Math.min(PANEL_W, this.width - 8);
        panelX = (this.width - panelW) / 2;
        int x = panelX + PAD;
        int w = panelW - PAD * 2;
        int half = (w - GAP) / 2;
        int y = panelY + 32;

        // Type, as a dropdown: the grid of every type opens UNDER the button and pushes the rest down.
        button("Type: §6" + type.label() + (typeOpen ? " §7▲" : " §7▼"), b -> {
            typeOpen = !typeOpen;
            itemOpen = false;
            rebuild();
        }, x, y, w, rowH);
        y += lineH;
        if (typeOpen) {
            Ap3Node.Type[] all = Ap3Node.Type.values();
            int cw = (w - GAP * (TYPE_COLS - 1)) / TYPE_COLS;
            for (int i = 0; i < all.length; i++) {
                final Ap3Node.Type t = all[i];
                int col = i % TYPE_COLS;
                int bx = x + col * (cw + GAP);
                int by = y + (i / TYPE_COLS) * lineH;
                button((t == type ? "§6" : "§7") + t.label(), b -> chooseType(t), bx, by,
                        col == TYPE_COLS - 1 ? x + w - bx : cw, rowH);
            }
            y += typeRows * lineH;
        }

        int third = (w - GAP * 2) / 3;
        addField(x, y, third, "X", 12);
        addField(x + third + GAP, y, third, "Y", 12);
        addField(x + (third + GAP) * 2, y, w - (third + GAP) * 2, "Z", 12);
        y += lineH;

        // Every box and switch is a half-width cell flowed two to a row, so no row has an empty half.
        // A type without a yaw has its box square to the world: width is east-west, length north-south.
        boolean world = !type.usesYaw();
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
        cells.add(type.usesName() ? field("Name", 30) : this::ssButton);
        // The leapcounter: suffix (2026-10-26): 0 = none; any node type. Beside it the close suffix (2026-10-27).
        cells.add(field("Leap counter", 70));
        cells.add(closeGateCell());
        // The phase suffix (ap3phasewait-1204): waits for the next P3 section or Maxor crystal phase to finish.
        cells.add((cx, cy, cw) -> button(onOff("After next phase", phaseWait).getString(), b -> {
            phaseWait = !phaseWait;
            b.setMessage(onOff("After next phase", phaseWait));
            apply();
        }, cx, cy, cw, rowH));
        // The sectiondone:<n> suffix (2026-10-27): 0 = none, 1-4 = wait for that P3 section to be done.
        cells.add(field("Section done", 70));
        if (type.usesBlinkTicks()) {
            // Blink Charge / Blink Release: the ticks to bank or fire, 1-20; blank (or 0) = the max.
            cells.add(field("Blink ticks", 58));
        } else if (type == Ap3Node.Type.CRYSTAL) {
            // Crystal: the Spring Boots height in blocks, as /ap3 add crystal <n>; blank = the crystal above the node.
            cells.add(field("Crystal height", "Height", 38));
        }
        // The crystals:<n> suffix (2026-11-09): Off / 1 / 2 Maxor crystal phases complete this run before the node fires.
        cells.add((cx, cy, cw) -> cycleButton(crystalLabel(), (b, dir) -> {
            crystalWait = SettingsButtonWidget.step(crystalWait, dir, 3);
            b.setMessage(Component.literal(crystalLabel()));
            apply();
        }, cx, cy, cw, rowH));
        y = flow(cells, x, y, w);
        if (type == Ap3Node.Type.BLINK_CHARGE) {
            // Momentum kept (default): his physics pauses while the charge banks; Stop: he brakes, then banks standing.
            button(momentumLabel(), b -> {
                blinkStop = !blinkStop;
                b.setMessage(Component.literal(momentumLabel()));
                apply();
            }, x, y, w, rowH);
            y += lineH;
        }

        if (type.usesItem()) {
            ItemStack shown = hotbarStack(itemId);
            String text = itemId == null ? "§7held item / none" : "§6" + itemName(shown, itemId)
                    + (shown == null ? " §c(not in hotbar)" : "");
            button(pad(shown) + "Item: " + text + (itemOpen ? " §7▲" : " §7▼"), b -> {
                itemOpen = !itemOpen;
                typeOpen = false;
                rebuild();
            }, x, y, w, rowH);
            if (shown != null) {
                icons.add(new Icon(shown, x + 2, y));
            }
            y += lineH;
            if (itemOpen) {
                int cw = (w - GAP * (ITEM_COLS - 1)) / ITEM_COLS;
                for (int i = 0; i < choices.size(); i++) {
                    ItemChoice ch = choices.get(i);
                    int col = i % ITEM_COLS;
                    int cx = x + col * (cw + GAP);
                    int cy = y + (i / ITEM_COLS) * lineH;
                    int cwi = col == ITEM_COLS - 1 ? x + w - cx : cw;
                    boolean chosen = java.util.Objects.equals(ch.id(), itemId) && ch.usable();
                    String label = this.font.plainSubstrByWidth(ch.text(), cwi - 2 * (ICON + 6));
                    SettingsButtonWidget opt = button((ch.stack() != null ? "    " : "") + (chosen ? "§6" : ch.usable() ? "§f" : "§8") + label,
                            b -> chooseItem(ch), cx, cy, cwi, rowH);
                    opt.active = ch.usable();
                    if (ch.stack() != null) {
                        icons.add(new Icon(ch.stack(), cx + 2, cy));
                    }
                }
                y += itemRows * lineH;
            }
        }

        // A Stopwatch's wait row holds its name, so its After SS switch sits beside Jump / Edge instead.
        cells = new ArrayList<>();
        if (type.usesName()) {
            cells.add(this::ssButton);
        }
        cells.add((cx, cy, cw) -> cycleButton("Jump / Edge: §6" + jumpMod.name().toLowerCase(Locale.ROOT), (b, dir) -> {
            jumpMod = SettingsButtonWidget.step(jumpMod, dir);
            b.setMessage(Component.literal("Jump / Edge: §6" + jumpMod.name().toLowerCase(Locale.ROOT)));
            apply();
        }, cx, cy, cw, rowH));
        if (type.usesPrecise()) {
            cells.add((cx, cy, cw) -> button(onOff("Precise", precise).getString(), b -> {
                precise = !precise;
                b.setMessage(onOff("Precise", precise));
                apply();
            }, cx, cy, cw, rowH));
        }
        y = flow(cells, x, y, w);

        if (type.usesYaw()) {
            button("Position from me", b -> fillFromPlayer(true, false), x, y, half, rowH);
            button("Look from me", b -> fillFromPlayer(false, true), x + half + GAP, y, w - half - GAP, rowH);
        } else {
            button("Position from me", b -> fillFromPlayer(true, false), x, y, w, rowH);
        }
        y += lineH;

        statusY = y + 1;
        y += 12;
        int bh = rowH + 4;
        button("Done", b -> onClose(), x, y, w, bh);
        panelH = y + bh + PAD - panelY;
    }

    /** Copies every box on screen into {@link #pending} and forgets the boxes (they are about to be rebuilt). */
    private void capture() {
        for (Field f : fields) {
            pending.put(f.label(), f.box().getValue());
        }
        fields.clear();
    }

    private void rebuild() {
        capture();
        rebuildWidgets();
    }

    /**
     * The Type dropdown's pick. A yaw or pitch box that appears for a node that never had that angle starts at his
     * current view, as a freshly placed node would. Going the other way, a box that lay along an east or west yaw has
     * its width and length swapped, so dropping the yaw does not turn the box on the ground (the same rule
     * {@link Ap3Node#clearUnusedFields()} applies on apply), and swapped back when a yaw type returns with that yaw.
     */
    private void chooseType(Ap3Node.Type t) {
        capture();
        Ap3Node.Type old = type;
        type = t;
        typeOpen = false;
        if (old.usesYaw() != t.usesYaw() && (old.usesYaw() || yawKnown)) {
            Double yaw = parse(pending.get("Yaw"));
            if (yaw != null && Math.abs(Math.abs(Math.round(Mth.wrapDegrees(yaw.floatValue()) / 90f) * 90f) - 90f) < 1e-3f) {
                String wv = pending.get("Width");
                pending.put("Width", pending.get("Length"));
                pending.put("Length", wv);
            }
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (t.usesYaw() && !yawKnown && player != null) {
            pending.put("Yaw", fmt(Mth.wrapDegrees(Ap3FreezeState.placementYaw(player))));
            yawKnown = true;
        }
        if (t.usesPitch() && !pitchKnown && player != null) {
            pending.put("Pitch", fmt(Mth.clamp(Ap3FreezeState.placementPitch(player), -90f, 90f)));
            pitchKnown = true;
        }
        apply();
        rebuildWidgets();
    }

    private void chooseItem(ItemChoice ch) {
        if (!ch.usable()) {
            return;
        }
        itemId = ch.id();
        itemOpen = false;
        rebuild();
        apply();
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

    /** Leading room for an icon drawn at a button's left edge (the label is centered). */
    private static String pad(ItemStack icon) {
        return icon == null ? "" : "    ";
    }

    /** The {@code ss} modifier's switch: "After SS: ON" holds the node until Simon Says is done. */
    private void ssButton(int x, int y, int w) {
        button(onOff("After SS", ssGate).getString(), b -> {
            ssGate = !ssGate;
            b.setMessage(onOff("After SS", ssGate));
            apply();
        }, x, y, w, rowH);
    }

    /** A setting that steps through values: left click forward, right click back. */
    private SettingsButtonWidget cycleButton(String label, SettingsButtonWidget.OnStep onStep, int x, int y, int w, int h) {
        return this.addRenderableWidget(SettingsButtonWidget.cycling(Component.literal(label), onStep)
                .bounds(x, y, w, h).build());
    }

    private SettingsButtonWidget button(String label, SettingsButtonWidget.OnPress onPress, int x, int y, int w, int h) {
        return this.addRenderableWidget(SettingsButtonWidget.builder(Component.literal(label), onPress)
                .bounds(x, y, w, h).build());
    }

    private String crystalLabel() {
        return "After Crystal Phases: \u00a76" + (crystalWait == 0 ? "off" : String.valueOf(crystalWait));
    }

    /** BLINK_CHARGE: the plain stop instead of frozen momentum ({@link Ap3Node#blinkStop}). */
    private boolean blinkStop;

    private String momentumLabel() {
        return "Momentum: " + (blinkStop ? "\u00a76stop first" : "\u00a76kept (frozen while charging)");
    }

    private void addField(int x, int y, int w, String label, int labelW) {
        addField(x, y, w, label, label, labelW);
    }

    /** A text box {@code w} wide at {@code x}, {@code shown} drawn in its first {@code labelW} pixels. */
    private void addField(int x, int y, int w, String label, String shown, int labelW) {
        ThemedEditBox box = new ThemedEditBox(this.font, x + labelW, y, w - labelW, rowH, Component.literal(shown));
        box.applies(this::apply);
        box.setMaxLength(32);
        box.setValue(pending.getOrDefault(label, ""));
        this.addRenderableWidget(box);
        fields.add(new Field(label, box, labelW > 0 ? x : -1));
        labels.put(label, shown);
    }

    /** Fills the position and/or look boxes from where he is standing, without applying anything yet. */
    private void fillFromPlayer(boolean position, boolean look) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return;
        }
        if (position) {
            set("X", fmt(client.player.getX()));
            set("Y", fmt(client.player.getY()));
            set("Z", fmt(client.player.getZ()));
        }
        if (look) {
            set("Yaw", fmt(Mth.wrapDegrees(Ap3FreezeState.placementYaw(client.player))));
            set("Pitch", fmt(Mth.clamp(Ap3FreezeState.placementPitch(client.player), -90f, 90f)));
        }
        apply();
    }

    /**
     * Reads every box on screen, refuses the whole save if any of them is not a number, and applies the rest in one
     * {@link Ap3Feature#editNode} call. Fields the type does not show are not read; {@link Ap3Node#roundToSaved()}
     * clears them, so they are not saved either.
     *
     * <p>All-or-nothing on purpose: applying the valid half of a form and reporting the other half as an error
     * leaves the node in a state he did not ask for and did not see.
     */
    private void apply() {
        Ap3Node n = node();
        if (n == null) {
            status = "§cThat node is gone - the chain changed.";
            return;
        }
        Double nx = num("X");
        Double ny = num("Y");
        Double nz = num("Z");
        Double nlen = num("Length");
        Double nwid = num("Width");
        Double nwait = num("Wait ms");
        Double nleap = get("Leap counter").isBlank() ? Double.valueOf(0) : num("Leap counter");
        Double nsection = get("Section done").isBlank() ? Double.valueOf(0) : num("Section done");
        Double nblink = !type.usesBlinkTicks() || get("Blink ticks").isBlank() ? Double.valueOf(0) : num("Blink ticks");
        Double nyaw = type.usesYaw() ? num("Yaw") : Double.valueOf(0);
        Double npitch = type.usesPitch() ? num("Pitch") : Double.valueOf(0);
        Double ncrystal = type != Ap3Node.Type.CRYSTAL || get("Crystal height").isBlank() ? Double.valueOf(0)
                : num("Crystal height");
        if (nx == null || ny == null || nz == null || nyaw == null || npitch == null
                || nlen == null || nwid == null || nwait == null || nleap == null || nsection == null || nblink == null
                || ncrystal == null) {
            status = "§cOne of the numbers is not a number - nothing was changed.";
            return;
        }
        if (ncrystal < 0 || ncrystal > Ap3Node.MAX_CRYSTAL_HEIGHT) {
            // The command's rule (/ap3 add crystal <n>): above 0 up to the max, or blank for the crystal above the node.
            status = "§cCrystal height: above 0 up to " + fmt(Ap3Node.MAX_CRYSTAL_HEIGHT)
                    + " blocks, or blank for the crystal above - nothing was changed.";
            return;
        }
        if (Math.abs(nx) > Ap3Store.MAX_ABS_COORD || Math.abs(ny) > Ap3Store.MAX_ABS_COORD
                || Math.abs(nz) > Ap3Store.MAX_ABS_COORD) {
            status = "§cCoordinates are limited to +/-" + (int) Ap3Store.MAX_ABS_COORD + ".";
            return;
        }
        // The setters clamp length, width and wait to their own limits, and pitch to +/-90. Yaw is left
        // uncapped on purpose: this mod never wraps a yaw to 0..360 - see the project's CLAUDE.md.
        final String newName = type.usesName() && !get("Name").isBlank() ? get("Name").trim() : null;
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
        status = "§7Saved";
    }

    private String get(String label) {
        for (Field f : fields) {
            if (f.label().equals(label)) {
                return f.box().getValue();
            }
        }
        return pending.getOrDefault(label, "");
    }

    private void set(String label, String value) {
        boolean onScreen = false;
        for (Field f : fields) {
            if (f.label().equals(label)) {
                f.box().setValue(value);
                onScreen = true;
            }
        }
        if (!onScreen) {
            pending.put(label, value);
        }
        if (label.equals("Yaw")) {
            yawKnown = true;
        } else if (label.equals("Pitch")) {
            pitchKnown = true;
        }
    }

    private Double num(String label) {
        return parse(get(label));
    }

    private static Double parse(String s) {
        if (s == null) {
            return null;
        }
        try {
            double v = Double.parseDouble(s.trim());
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Component onOff(String label, boolean on) {
        return Component.literal(label + ": " + (on ? "§aon" : "§7off"));
    }

    /**
     * A number in a field, at the node file's precision ({@link Ap3Node#SAVED_DECIMALS}) but without a tail of zeros.
     *
     * <p>The boxes are read back on apply, so this must print at least what the file keeps: at two decimals, simply
     * opening a node's editor and saving it quantized its position and angle; at five (until 2026-10-06) it still
     * dropped the sixth decimal the file has kept since 2026-10-05. Trailing zeros are trimmed so an ordinary value
     * still reads as "3" and not "3.000000".
     */
    /** A float angle (yaw, pitch) at the decimal it was typed as - see {@link Ap3Node#savedAngle}. */
    private static String fmt(float v) {
        return fmt(Ap3Node.savedAngle(v));
    }

    private static String fmt(double v) {
        String out = String.format(Locale.US, "%." + Ap3Node.SAVED_DECIMALS + "f", v);
        if (out.contains(".")) {
            out = out.replaceAll("0+$", "");
            if (out.endsWith(".")) {
                out = out.substring(0, out.length() - 1);
            }
        }
        return out.equals("-0") ? "0" : out;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // The menu theme (screen sweep, 2026-10-13): panel and header bar, title in the cheat red, the field labels in
        // the theme's soft text, the boxes as recessed wells.
        ScreenChrome.backdrop(graphics, this.width, this.height);
        themedBounds = new int[]{panelX, panelY, panelW, panelH};
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.headerBar(graphics, panelX, panelY, panelW);
        ScreenChrome.titleCentred(graphics, this.title.getString(), panelX + panelW / 2, panelY + 6, true);
        Ap3Node n = node();
        String sub = n == null ? "§cno such node" : "§7" + Ap3Feature.currentChainLabel();
        ScreenChrome.centered(graphics, sub, panelX + panelW / 2, panelY + 17, MenuStyle.DIM);
        for (Field f : fields) {
            if (f.labelX() >= 0) {
                ScreenChrome.text(graphics, labels.getOrDefault(f.label(), f.label()), f.labelX(), f.box().getY(), MenuStyle.TXT_SOFT);
            }
        }
        if (!status.isEmpty() && statusY >= 0) {
            ScreenChrome.centered(graphics, status, panelX + panelW / 2, statusY, MenuStyle.TXT);
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        for (Icon icon : icons) {
            graphics.item(icon.stack(), icon.x(), icon.y());
        }
    }

    @Override
    public void onClose() {
        CommitEditBox.finishPending();
        McCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
