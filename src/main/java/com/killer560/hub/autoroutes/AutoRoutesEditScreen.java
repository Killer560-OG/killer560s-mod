package com.killer560.hub.autoroutes;

import com.killer560.hub.autotrap.AutoTrap;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.FormWindow;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.livemap.autoclear.TeleportUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code /ar edit <n>}: one Auto Routes node, every field, editable. Coordinates show in WORLD terms and are turned back to
 * room-relative when they are saved; an untouched box keeps the stored value bit for bit. Every change goes through
 * {@link AutoRoutesFeature#applyNodeEdit}, so {@code /ar undo} reverts a whole save.
 */
public class AutoRoutesEditScreen extends FormWindow {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "autoroutes";

    /** The {@code /ar add} types (the Type button cycles through them). */
    private static final RouteNode.Type[] TYPES = {RouteNode.Type.BOOM, RouteNode.Type.DUNGEON_BREAKER,
            RouteNode.Type.ETHERWARP, RouteNode.Type.USE_ITEM, RouteNode.Type.WALK, RouteNode.Type.PATH,
            RouteNode.Type.CRYPT, RouteNode.Type.BAT, RouteNode.Type.JUMP, RouteNode.Type.ALIGN, RouteNode.Type.UNSNEAK};
    /** The Await Secrets dropdown's choices; 0 is "no await". */
    private static final int AWAIT_MAX = 4;

    private final Route route;
    private final RouteNode node;
    /** The text each box started with, so an untouched box keeps the stored value exactly. */
    private final Map<String, String> original = new HashMap<>();

    private boolean loaded;
    private RouteNode.Type type;
    private boolean start;
    /** 0..4 secrets, or -1 for "leave the node's own await alone" (a hand-edited delay or a count above 4). */
    private int awaitChoice;
    private boolean awaitOpen;
    /** A jump node's count, edited here and applied at once. */
    private int jumps = 1;
    private boolean clearBlocks;
    private boolean confirmDelete;
    /** The type changed here and is not applied yet: cycling drops the fields a new type does not read, so it waits for the
     *  next edit or for closing. */
    private boolean typeDirty;

    public AutoRoutesEditScreen(Route route, RouteNode node) {
        super("Auto Routes node", null);
        this.route = route;
        this.node = node;
    }

    @Override
    public String themeId() {
        return THEME_ID;
    }

    @Override
    protected String tipScope() {
        return "ar edit";
    }

    @Override
    protected boolean cheat() {
        return true;
    }

    @Override
    protected String heading() {
        return alive() ? title.getString() + " #" + number() : title.getString();
    }

    @Override
    protected String headerNote() {
        return alive() ? route.roomName() : "";
    }

    @Override
    protected String gone() {
        return alive() ? null : "that node is gone";
    }

    private void snapshot(RouteCoords.Frame frame) {
        Vec3 real = RouteCoords.toReal(frame, node.relativePos());
        original.put("X", fmt(real.x));
        original.put("Y", fmt(real.y));
        original.put("Z", fmt(real.z));
        original.put("Yaw", fmt(RouteCoords.toRealYaw(frame, node.yaw)));
        original.put("Pitch", fmt(node.pitch));
        original.put("Item", node.item == null ? "" : node.item);
        original.put("Width", RouteNode.fmtSize(node.alignWidth));
        original.put("Length", RouteNode.fmtSize(node.alignLength));
    }

    private int number() {
        return route == null ? -1 : route.indexOf(node) + 1;
    }

    private boolean alive() {
        return route != null && route.indexOf(node) >= 0 && route == AutoRoutesFeature.editableRoute()
                && AutoRoutesFeature.editableFrame() != null;
    }

    private static boolean aims(RouteNode.Type t) {
        return t == RouteNode.Type.ETHERWARP || t == RouteNode.Type.USE_ITEM || t == RouteNode.Type.WALK
                || t == RouteNode.Type.CRYPT || t == RouteNode.Type.BAT;
    }

    private void load() {
        loaded = true;
        type = node.type;
        start = node.start;
        jumps = Math.max(RouteNode.MIN_JUMPS, Math.min(RouteNode.MAX_JUMPS, node.jumpCount));
        if (!node.awaitEnabled) {
            awaitChoice = 0;
        } else if (node.awaitCondition == RouteNode.AwaitCondition.SECRET && node.awaitAmount >= 1
                && node.awaitAmount <= AWAIT_MAX) {
            awaitChoice = node.awaitAmount;
        } else {
            awaitChoice = -1;
        }
        snapshot(AutoRoutesFeature.editableFrame());
        original.forEach(this::fill);
    }

    @Override
    protected void list() {
        if (!loaded) {
            load();
        }
        // Saves, then etherwarps there with the Interactive Map's pathfinder.
        row((x, y, w) -> primary("Go To", null, x, y, w, this::goTo));

        section("Position");
        row(field("X", 12), field("Y", 12), field("Z", 12));
        // Whole-block nudges on the WORLD axes, each landing on a block center like a placed node.
        List<Cell> cells = new ArrayList<>();
        for (String label : new String[]{"X -1", "X +1", "Z -1", "Z +1", "Y -1", "Y +1"}) {
            cells.add(button(label, () -> nudge(label.substring(0, 1), Double.parseDouble(label.substring(2)))));
        }
        grid(6, cells);
        if (aims(type)) {
            section("Aim");
            row(field("Yaw", 26), field("Pitch", 30), button("Look from me", () -> fillFromPlayer(true, false)));
        }
        if (type == RouteNode.Type.USE_ITEM) {
            section("Item");
            row((x, y, w) -> {
                // An empty Item is a node of its own: the use clicks the block it looks at with an empty hand.
                ThemedEditBox box = bareBox("Item", "(empty hand - clicks the block)", RouteStore.MAX_ITEM_ID, x, y, w - 94);
                box.applies(this::save);
                button("Item from hand", () -> fillFromPlayer(false, true)).put(x + w - 90, y, 90);
            });
        }

        section("Node");
        row((x, y, w) -> add(SettingsButtonWidget.cycling(Component.literal("Type: §6" + type.label()), (b, dir) -> {
            type = cycleType(type, dir);
            typeDirty = true;
            say(type == node.type ? null : "The type changes when you finish.", MenuStyle.DIM);
            rebuildWidgets();
        }), null, x, y, w), onOff("Start Node", start, () -> start = !start));
        row(button(awaitLabel(), () -> {
            awaitOpen = !awaitOpen;
            rebuildWidgets();
        }));
        if (awaitOpen) {
            cells.clear();
            for (int i = 0; i <= AWAIT_MAX; i++) {
                int count = i;
                cells.add(choice(i == 0 ? "None" : String.valueOf(i), i == awaitChoice, () -> {
                    awaitChoice = count;
                    awaitOpen = false;
                    save();
                    rebuildWidgets();
                }));
            }
            grid(cells.size(), cells);
        }

        if (type == RouteNode.Type.DUNGEON_BREAKER) {
            section("Breaker - " + node.breakerBlocks.size() + " block(s)");
            row(button("Pick Blocks", this::pickBlocks), onOff("Clear Blocks", clearBlocks, () -> clearBlocks = !clearBlocks));
        }
        if (type == RouteNode.Type.JUMP) {
            section("Jump"); // the count /ar add jump <n> takes
            row(cycle("Jumps: §6" + jumps, dir -> jumps = SettingsButtonWidget.step(jumps - RouteNode.MIN_JUMPS, dir,
                    RouteNode.MAX_JUMPS - RouteNode.MIN_JUMPS + 1) + RouteNode.MIN_JUMPS));
        }
        // The W x L box of /ar add align w2 l2, in blocks; a trap room's boxed node (RouteNode#trapBox) has one too.
        if (type == RouteNode.Type.ALIGN || node.trapBox) {
            section("Align Box (blocks)");
            row(field("Width", 40), field("Length", 44));
        }
        if (type == RouteNode.Type.PATH && node.type == RouteNode.Type.PATH) {
            String[] path = pathState().split(" - ", 2);
            section(path[0]);
            text(path[1]);
            row(button("Re-plan Path", this::replan));
        }
    }

    @Override
    protected void foot(int y) {
        danger(confirmDelete ? "Confirm Delete" : "Delete", null, right - 86, y, 86, this::delete);
    }

    private String awaitLabel() {
        String v;
        if (awaitChoice < 0) {
            v = "§7kept (" + node.modifierTag().replace(" [", "").replace("]", "").replace("start, ", "") + ")";
        } else {
            String what = type == RouteNode.Type.CRYPT || type == RouteNode.Type.BAT ? " kill" : " secret";
            v = awaitChoice == 0 ? "§7none" : "§6" + awaitChoice + what + (awaitChoice == 1 ? "" : "s");
        }
        // A crypt node's await counts crypt / prince kills, never secrets (and every other node's the reverse).
        return (type == RouteNode.Type.CRYPT ? "Await Crypts: " : type == RouteNode.Type.BAT ? "Await Bats: "
                : "Await Secrets: ") + v + arrow(awaitOpen);
    }

    private static RouteNode.Type cycleType(RouteNode.Type current, int dir) {
        for (int i = 0; i < TYPES.length; i++) {
            if (TYPES[i] == current) {
                return TYPES[SettingsButtonWidget.step(i, dir, TYPES.length)];
            }
        }
        return TYPES[0]; // a legacy type (start / await / ...) steps onto the first real one
    }

    /** Moves the position boxes by {@code step} along a world axis, x/z landing on a block center. */
    private void nudge(String axis, double step) {
        Double v = number(axis);
        if (v == null) {
            complain(axis + " is not a number.");
            return;
        }
        double out = axis.equals("Y") ? RouteNode.snapY(v + step) : RouteNode.snapBlockCentre(v + step);
        fill(axis, fmt(out));
        save();
    }

    /** Fills boxes from where he looks or what he holds. */
    private void fillFromPlayer(boolean look, boolean item) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        if (look) {
            fill("Yaw", fmt(player.getYRot()));
            fill("Pitch", fmt(player.getXRot()));
        }
        if (item) {
            String id = ItemIdentity.of(player.getMainHandItem());
            // Nothing in hand clears it: an empty-hand use node clicks the block it looks at.
            fill("Item", id == null ? "" : id);
        }
        save();
    }

    /**
     * Reads every box into a copy of the node, refusing the whole save when anything is wrong, then hands the copy
     * to {@link AutoRoutesFeature#applyNodeEdit}. @return true when saved (or nothing needed saving)
     */
    @Override
    protected boolean save() {
        RouteCoords.Frame frame = AutoRoutesFeature.editableFrame();
        if (!alive() || frame == null) {
            return refuse("That node is gone - the route changed or you left the room.");
        }
        RouteNode edited = node.copy();
        edited.type = type;
        if (type == RouteNode.Type.JUMP) {
            edited.jumpCount = jumps;
        }
        if ((type == RouteNode.Type.ALIGN || edited.trapBox) && (!same("Width") || !same("Length"))) {
            Double nw = number("Width");
            Double nl = number("Length");
            if (nw == null || nl == null || nw < RouteNode.MIN_ALIGN_SIZE || nw > RouteNode.MAX_ALIGN_SIZE
                    || nl < RouteNode.MIN_ALIGN_SIZE || nl > RouteNode.MAX_ALIGN_SIZE) {
                return refuse("Width and length are " + RouteNode.fmtSize(RouteNode.MIN_ALIGN_SIZE) + " to "
                        + RouteNode.fmtSize(RouteNode.MAX_ALIGN_SIZE) + " blocks - nothing was changed.");
            }
            edited.alignWidth = nw;
            edited.alignLength = nl;
        }

        Vec3 rel = node.relativePos();
        boolean moved = false;
        if (!same("X") || !same("Y") || !same("Z")) {
            Double nx = number("X");
            Double ny = number("Y");
            Double nz = number("Z");
            if (nx == null || ny == null || nz == null) {
                return refuse("A coordinate is not a number - nothing was changed.");
            }
            Vec3 r = RouteCoords.toRelative(frame, RouteNode.snapBlockCentre(nx), RouteNode.snapY(ny),
                    RouteNode.snapBlockCentre(nz));
            if (Math.abs(r.x) > RouteStore.MAX_ABS_COORD || Math.abs(r.y) > RouteStore.MAX_ABS_COORD
                    || Math.abs(r.z) > RouteStore.MAX_ABS_COORD) {
                return refuse("That position is outside the room's range - nothing was changed.");
            }
            moved = r.x != rel.x || r.y != rel.y || r.z != rel.z;
            edited.x = r.x;
            edited.y = r.y;
            edited.z = r.z;
        }
        boolean turned = false;
        if (aims(type) && (!same("Yaw") || !same("Pitch"))) {
            Double nyaw = number("Yaw");
            Double npitch = number("Pitch");
            if (nyaw == null || npitch == null) {
                return refuse("Yaw or pitch is not a number - nothing was changed.");
            }
            if (!same("Yaw")) {
                // Stored yaw is DATA (wrapped for the file, as RouteRecorder stores it); never written to the player.
                edited.yaw = RouteCoords.toRelativeYaw(frame, (float) (double) nyaw);
            }
            if (!same("Pitch")) {
                edited.pitch = (float) Math.max(-90.0, Math.min(90.0, npitch));
            }
            turned = edited.yaw != node.yaw || edited.pitch != node.pitch;
        }
        if (type == RouteNode.Type.USE_ITEM) {
            // Blank = an empty-hand node (clicks the block it looks at).
            edited.item = RouteStore.cleanString(textOf("Item"), RouteStore.MAX_ITEM_ID);
        }
        edited.start = start;
        if (awaitChoice == 0) {
            edited.awaitEnabled = false;
        } else if (awaitChoice > 0) {
            edited.awaitEnabled = true;
            edited.awaitCondition = RouteNode.AwaitCondition.SECRET;
            edited.awaitAmount = awaitChoice;
        }
        if (clearBlocks && type == RouteNode.Type.DUNGEON_BREAKER) {
            edited.breakerBlocks.clear();
        }
        if (moved && !route.path().isEmpty()) {
            // Re-anchor to the recorded movement where the node now stands, as /ar add anchors a new node.
            edited.pathIndex = route.path().nearest(0, route.path().size() - 1, edited.x, edited.y, edited.z);
        }
        if (moved || turned || type != node.type) {
            relandIfEtherwarp(edited, frame);
        }
        // What the file will hold, now - an edited node behaves the same before and after a reload.
        edited.roundToSaved();
        boolean ok = AutoRoutesFeature.applyNodeEdit(route, node, edited);
        if (ok) {
            typeDirty = false;
            snapshot(frame);
            say("Saved", MenuStyle.DIM);
        }
        return ok;
    }

    private boolean refuse(String why) {
        complain(why);
        return false;
    }

    /**
     * The landing playback checks an etherwarp against, recomputed from the node's new spot and look with the same
     * prediction {@code RouteRecorder.addNode} uses; any other moved node drops its old landing, which then no longer
     * describes it (playback falls back to "you moved").
     */
    private static void relandIfEtherwarp(RouteNode n, RouteCoords.Frame frame) {
        n.hasLanding = false;
        n.hasPlaceEye = false;
        if (n.type != RouteNode.Type.ETHERWARP) {
            return;
        }
        Vec3 feet = RouteCoords.toReal(frame, n.relativePos());
        Vec3 eye = new Vec3(feet.x, feet.y + TeleportUtils.eyeHeight(true), feet.z);
        double range = Math.max(1.0, TeleportUtils.etherRange());
        TeleportUtils.RaycastResult hit = TeleportUtils.getEtherPos(eye, RouteCoords.toRealYaw(frame, n.yaw), n.pitch, range);
        if (hit.succeeded() && hit.pos() != null) {
            n.setLanding(RouteCoords.toRelative(frame, new Vec3(hit.pos().getX() + 0.5, hit.pos().getY() + 1.05,
                    hit.pos().getZ() + 0.5)));
            n.setPlaceEye(RouteCoords.toRelative(frame, eye));
        }
    }

    /** Go To: saves first (a refused save stays open and says why), then warps the way the Interactive Map does. */
    private void goTo() {
        if (!save()) {
            return;
        }
        onClose();
        AutoRoutesFeature.goToNode(route, node);
    }

    /** "Path to #4 - 3 warp(s) saved" for the first of a pair, what it pairs with otherwise. */
    private String pathState() {
        RouteNode dest = route.pathDestination(node);
        if (dest != null && AutoTrap.isTrapRoom(route.roomName())) {
            return "Path to #" + (route.indexOf(dest) + 1) + " - walked by AP3 (trap room), "
                    + (node.walkSteps.isEmpty() ? "planned on the next run" : node.walkSteps.size() + "-tick walk saved");
        }
        if (dest != null) {
            return "Path to #" + (route.indexOf(dest) + 1) + " - " + (RoutePathPlanner.valid(route, node)
                    ? node.pathHops.size() + " warp(s) saved" : "not planned yet");
        }
        RouteNode src = route.pathSource(node);
        if (src != null) {
            return "Path - arrival of #" + (route.indexOf(src) + 1);
        }
        return route.isPathSource(node) ? "Path - no second path node yet (missing a path)"
                : "Path - missing its first path node (a new path node takes its place)";
    }

    /** Saves, then plans this pair's warps again now (the explicit refresh), replacing the saved ones. */
    private void replan() {
        if (!save()) {
            return;
        }
        RouteNode src = route.isPathSource(node) ? node : route.pathSource(node);
        if (src == null || route.pathDestination(src) == null) {
            complain("This path node has no partner to plan to.");
            return;
        }
        if (AutoTrap.isTrapRoom(route.roomName())) {
            // A trap room's pair walks (AP3), never warps: Replan drops the saved walk and the next run plans it again.
            src.walkSteps.clear();
            src.pathHops.clear();
            RouteStore.getInstance().save();
            say("Trap room: the saved walk is dropped - AP3 plans the walk on the next run (no etherwarps).", ScreenChrome.good());
            rebuildWidgets();
            return;
        }
        src.pathHops.clear();
        say("Planning...", MenuStyle.DIM);
        RoutePathPlanner.plan(route, AutoRoutesFeature.editableFrame(), src, why -> {
            say(why == null ? "Planned: " + src.pathHops.size() + " warp(s) saved" : why,
                    why == null ? ScreenChrome.good() : ScreenChrome.bad());
            if (this.minecraft != null && McCompat.screen(this.minecraft) == this) {
                rebuildWidgets();
            }
        });
    }

    /** Saves, then breaker edit mode on this node - {@code /ar edit db} aimed at it. */
    private void pickBlocks() {
        if (!save()) {
            return;
        }
        onClose();
        AutoRoutesFeature.enterEditModeAt(node);
    }

    /** Two presses: the first arms, the second deletes through the same path as {@code /ar delete <n>}. */
    private void delete() {
        if (!alive()) {
            complain("That node is gone already.");
            return;
        }
        if (!confirmDelete) {
            confirmDelete = true;
            complain("Press Confirm Delete to remove #" + number() + " (/ar undo brings it back).");
            rebuildWidgets();
            return;
        }
        int index = route.indexOf(node);
        onClose();
        AutoRoutesCommands.delete(index);
    }

    private boolean same(String label) {
        return textOf(label).trim().equals(original.getOrDefault(label, "").trim());
    }

    private static String fmt(double v) {
        return fmt(v, 5);
    }

    @Override
    public void onClose() {
        CommitEditBox.finishPending();
        if (typeDirty) {
            save();
        }
        super.onClose();
    }
}
