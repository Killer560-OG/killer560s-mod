package com.killer560.hub.autopuzzles;

import com.killer560.hub.architect.ArchitectDraftConfig;
import com.killer560.hub.architect.ArchitectDraftFeature;
import com.killer560.hub.autosecret.SellWhenFull;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.MoveHold;
import com.killer560.hub.util.PickupRoom;
import com.killer560.hub.util.SackCommands;
import com.killer560.hub.util.ServerLag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

/**
 * Auto Restart Failed Puzzles (cheat build; killer560, 2026-11-27: "if it fails a puzzle on auto puzzle mode it should
 * auto restart it" - "Yes, use the draft"; 11-29: "it should work with autos off as well", the auto off then only
 * resets). When HE fails a puzzle, this gets an
 * Architect's First Draft into the hotbar (from the sack unless one is there), holds it, right-clicks it, and waits for
 * the server to use it up - the reset. Every puzzle auto starts over at the fail ({@link AutoPuzzlesFeature#rearm}), so
 * the room's auto solves the reset room as a room it has just entered, and other automation holds meanwhile
 * ({@link AutoPuzzleActivity#note}): Auto Secret and the Autopilot stay at the puzzle and never count the fail as done.
 * A hotbar item the draft pushed into the inventory is swapped back however the restart ends. Movement is held
 * ({@link MoveHold}) from the fail to the last click: Hypixel limbos an inventory click made while moving.
 * <p>
 * One interaction a tick through {@code ActionGate} (the use is {@link AutoPuzzleUtil#useItemRotated} with his own
 * look, so nothing turns), the swap on an earlier tick than the use, nothing while a screen is open. It gives up, with
 * one chat line, when no draft arrives, when the draft is not used up after {@link #MAX_USES} tries, or when he leaves
 * the room; the room then stays failed and its auto hands back as not done.
 */
public final class PuzzleRestart {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final String TAG = "Puzzle Restart";
    private static final String DRAFT_ID = "ARCHITECT_FIRST_DRAFT";
    /** Ticks (plus server lag) for the sack's draft to reach the hotbar, and for a used draft to leave it. */
    private static final int FETCH_TICKS = 100;
    private static final int RESET_TICKS = 60;
    private static final int MAX_USES = 3;
    /** Ticks with no screen open to get the moved item back before it is left where it is. */
    private static final int RETURN_TICKS = 100;
    /** Ticks after a second fail that a draft count still unchanged (a new one arrived) is waited for. */
    private static final int AGAIN_TICKS = 5;

    private enum Stage { IDLE, FETCH, USE, RESET }

    private static Stage stage = Stage.IDLE;
    private static String room;
    private static int since;
    private static long lag;
    private static int uses;
    /** The tick the reset room failed again while this restart waited for its draft to be used up, or -1. */
    private static int againAt = -1;
    private static int draftsAtUse;
    private static int swapTick;
    private static boolean asked;
    private static boolean sellTried;
    private static int restarts;
    private static boolean keepView;
    /** The hotbar item a draft pull pushed into inventory slot {@code from}; null once it is back. */
    private record Moved(ItemStack item, int from, int hotbar) {}
    private static Moved moved;
    private static int returnTicks;

    private PuzzleRestart() {
    }

    /** Whether a restart of {@code roomName}'s failed puzzle is under way. */
    public static boolean pending(String roomName) {
        return stage != Stage.IDLE && room.equals(roomName);
    }

    /** The draft for {@code roomName} went on an earlier tick: a fail now is the reset room's, not the first one told twice. */
    static boolean drafted(String roomName) {
        return stage == Stage.RESET && room.equals(roomName) && AutoPuzzleActivity.clock() > since;
    }

    /** For the testkit: restarts completed (a draft used up) since the game started. */
    public static int restartsForTest() {
        return restarts;
    }

    static void cancel() {
        stage = Stage.IDLE;
        keepView = false;
    }

    /**
     * Once after a completed restart: the room's auto takes its camera where he is looking, not at a view of its own.
     * The first solve's camera was given back under his view at the fail; a fresh pick from the spot he stands on now
     * would swing his screen mid-run and leave it there (93-solve-lowerblaze-restart: 92 to -171).
     */
    static boolean takeKeepView() {
        boolean keep = keepView;
        keepView = false;
        return keep;
    }

    /** He failed {@code roomName}'s puzzle (from {@link AutoPuzzleActivity}). */
    static void begin(Minecraft client, String roomName) {
        if (!ArchitectDraftConfig.getInstance().isAutoRestart()) {
            LOGGER.info("[AutoPuzzles] Restart: '{}' failed - not restarted (Auto Restart Failed Puzzles is off, this is not"
                    + " the cheat build, or Skyblock Only holds it)", roomName);
            return;
        }
        if (stage == Stage.RESET && room.equals(roomName)) {
            // A failed room cannot fail: the draft reset it and something already in the air (a volley) failed it again.
            againAt = AutoPuzzleActivity.clock();
            LOGGER.info("[AutoPuzzles] Restart: '{}' failed again after its reset - restarting it once more", roomName);
            return;
        }
        if (stage != Stage.IDLE) {
            LOGGER.info("[AutoPuzzles] Restart: '{}' failed while '{}' is still being restarted - not restarted",
                    roomName, room);
            return;
        }
        room = roomName;
        uses = 0;
        asked = false;
        sellTried = false;
        to(Stage.FETCH);
        MoveHold.hold();
        AutoPuzzlesFeature.rearm();
        AutoPuzzleActivity.note(TAG);
        LOGGER.info("[AutoPuzzles] Restart: '{}' failed (its auto is {}) - restarting it with an Architect's First Draft",
                roomName, AutoPuzzlesFeature.autoOn(roomName) ? "on, it solves the reset room" : "off, the reset is all");
        ModChat.send("Architect", ModChat.text("Puzzle failed - restarting "), ModChat.value(roomName),
                ModChat.text(" with an Architect's First Draft."));
    }

    /** Hypixel said a draft reset {@code roomName}: a restart still fetching or using one has nothing left to do. */
    static void handReset(String roomName) {
        if ((stage == Stage.FETCH || stage == Stage.USE) && room.equals(roomName)) {
            LOGGER.info("[AutoPuzzles] Restart: '{}' was reset by a draft already - nothing left to restart", roomName);
            cancel();
        }
    }

    private static void to(Stage next) {
        stage = next;
        since = AutoPuzzleActivity.clock();
        lag = ServerLag.mark();
        returnTicks = 0;
        againAt = -1;
    }

    private static boolean isDraft(ItemStack stack) {
        return DRAFT_ID.equals(AutoPuzzleUtil.skyblockId(stack));
    }

    private static int hotbarDraft(Inventory inv) {
        for (int i = 0; i < 9; i++) {
            if (isDraft(inv.getItem(i))) {
                return i;
            }
        }
        return -1;
    }

    private static int drafts(Inventory inv) {
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (isDraft(s)) {
                n += s.getCount();
            }
        }
        return n;
    }

    /** Main-inventory slot (9-35) of a draft the sack put outside the hotbar, else -1. */
    private static int inventoryDraft(Inventory inv) {
        for (int i = 9; i < 36; i++) {
            if (isDraft(inv.getItem(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The sack put the draft in the main inventory: swaps it into the selected hotbar slot (no held-slot change) and
     * remembers what it pushed out. The use goes on a later tick.
     */
    private static void pullToHotbar(Minecraft client, LocalPlayer player, int slot) {
        Inventory inv = player.getInventory();
        if (moved != null && !(inv.getItem(moved.hotbar).isEmpty() && sameItem(inv.getItem(moved.from), moved.item))) {
            moved = null;
        }
        int hotbar = moved != null ? moved.hotbar : inv.getSelectedSlot();
        ItemStack out = inv.getItem(hotbar).copy();
        if (!swapSlots(client, player, slot, hotbar)) {
            return;
        }
        swapTick = AutoPuzzleActivity.clock();
        if (moved == null && !out.isEmpty()) {
            moved = new Moved(out, slot, hotbar);
        }
        ModChat.log("Architect", ModChat.text("Restart: moved the draft from inventory slot " + slot + " to the hotbar"));
    }

    /** One SWAP click on his own inventory menu, once the server has seen him stop and the action gate grants the tick. */
    private static boolean swapSlots(Minecraft client, LocalPlayer player, int slot, int hotbar) {
        if (client.gameMode == null || player.containerMenu != player.inventoryMenu
                || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            return false;
        }
        MoveHold.hold();
        if (!MoveHold.stopped(player)
                || !com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.PUZZLE_WORLD)) {
            return false;
        }
        client.gameMode.handleContainerInput(player.inventoryMenu.containerId, slot, hotbar,
                net.minecraft.world.inventory.ContainerInput.SWAP, player);
        return true;
    }

    private static boolean sameItem(ItemStack a, ItemStack b) {
        return !a.isEmpty() && a.getItem() == b.getItem() && a.getHoverName().getString().equals(b.getHoverName().getString());
    }

    /** After a restart, however it ended: swaps the pushed-out item back over the empty slot or the unused draft. */
    private static void giveBack(Minecraft client, LocalPlayer player) {
        if (moved == null || player.containerMenu != player.inventoryMenu
                || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            return;
        }
        Inventory inv = player.getInventory();
        ItemStack there = inv.getItem(moved.hotbar);
        String name = moved.item.getHoverName().getString();
        if (sameItem(there, moved.item)) {
            moved = null;
        } else if (++returnTicks > RETURN_TICKS) {
            LOGGER.info("[AutoPuzzles] Restart: could not put '{}' back from slot {} to hotbar slot {}", name,
                    moved.from, moved.hotbar + 1);
            ModChat.send("Architect", ModChat.bad("Could not put " + name + " back in hotbar slot " + (moved.hotbar + 1) + "."));
            moved = null;
        } else if ((there.isEmpty() || isDraft(there)) && sameItem(inv.getItem(moved.from), moved.item)
                && swapSlots(client, player, moved.from, moved.hotbar)) {
            LOGGER.info("[AutoPuzzles] Restart: put '{}' back in hotbar slot {}", name, moved.hotbar + 1);
            moved = null;
        }
    }

    private static void giveUp(String why) {
        LOGGER.info("[AutoPuzzles] Restart: gave up on '{}' - {}", room, why);
        ModChat.send("Architect", ModChat.bad("Could not restart " + room + ": " + why + "."));
        stage = Stage.IDLE;
    }

    /**
     * Holds the hotbar's draft, or right-clicks it once it is held: the swap and the use never in one tick, the use
     * with his own look through the action gate.
     * @return 1 a swap was sent, 2 the use was sent, 0 nothing this tick
     */
    private static int useStep(Minecraft client, LocalPlayer player) {
        com.killer560.hub.util.HotbarSelect.claimHand();
        Inventory inv = player.getInventory();
        if (inv.getSelectedSlot() != hotbarDraft(inv)) {
            if (AutoPuzzleUtil.swapTo(client, player, PuzzleRestart::isDraft)) {
                swapTick = AutoPuzzleActivity.clock();
                return 1;
            }
            return 0;
        }
        return AutoPuzzleActivity.clock() > swapTick
                && AutoPuzzleUtil.useItemRotated(client, player, player.getYRot(), player.getXRot()) ? 2 : 0;
    }

    /** For the testkit's same-tick Grim cases: one {@link #useStep} with no room around it. */
    public static int useStepForTest(Minecraft client) {
        return client.player == null ? 0 : useStep(client, client.player);
    }

    /** Once a tick from {@link AutoPuzzlesFeature}, before the autos. */
    static void tick(Minecraft client, String roomName) {
        LocalPlayer player = client.player;
        if (stage == Stage.IDLE) {
            giveBack(client, player);
            return;
        }
        // Once the draft is clicked a route may carry him off: the count still says whether it was used up.
        if (stage != Stage.RESET && !room.equals(roomName) || !player.isAlive()) {
            giveUp(player.isAlive() ? "you left the room" : "you died");
            return;
        }
        MoveHold.hold();
        AutoPuzzleActivity.note(TAG);
        Inventory inv = player.getInventory();
        int waited = AutoPuzzleActivity.clock() - since - ServerLag.ticksSince(lag);
        switch (stage) {
            case FETCH -> {
                if (Modules.installed("autoclear") && SellWhenFull.holding()) {
                    to(Stage.FETCH); // the draft's wait counts from the end of the sale
                    return;
                }
                int held = inventoryDraft(inv);
                if (hotbarDraft(inv) >= 0) {
                    to(Stage.USE);
                } else if (held >= 0) {
                    pullToHotbar(client, player, held);
                    if (waited > FETCH_TICKS) {
                        giveUp("the Architect's First Draft could not be moved to your hotbar");
                    }
                } else if (PickupRoom.free(player) <= 0 && !com.killer560.hub.dungeon.SimHooks.canAct(client)) {
                    // Hypixel puts nothing from a sack into a full inventory: a sale makes the slot, or there is no restart.
                    if (!com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
                        if (!sellTried && Modules.installed("autoclear") && SellWhenFull.sellForDraft(client)) {
                            sellTried = true;
                            asked = false;
                        } else {
                            giveUp("your inventory is full");
                        }
                    } else if (waited > FETCH_TICKS) {
                        giveUp("your inventory is full");
                    }
                } else if (!asked && waited <= FETCH_TICKS) {
                    // Auto Get From Sack has just asked for one on this fail (its 1 s cooldown can skip a quick second fail); the sim hands it over (SimArchitect).
                    // After a sale its request was the refused one: ask again.
                    boolean sent = (sellTried || !ArchitectDraftFeature.autoGetJustAsked())
                            && !com.killer560.hub.dungeon.SimHooks.canAct(client)
                            && SackCommands.sendOnce(client, ArchitectDraftFeature.SACK_ARGS);
                    asked = sent || !sellTried;
                    if (!asked) {
                        return;
                    }
                    ModChat.log("Architect", ModChat.text("Restart: no draft in the hotbar - "
                            + (sent ? "asked the sack for one" : "waiting for the one already asked for")));
                } else if (waited > FETCH_TICKS) {
                    giveUp(drafts(inv) > 0 ? "the Architect's First Draft is not in your hotbar"
                            : "no Architect's First Draft arrived from your sack");
                }
            }
            case USE -> {
                int slot = hotbarDraft(inv);
                com.killer560.hub.util.HotbarSelect.claimHand(); // before he stands still: a route would walk him on
                if (slot < 0) {
                    to(Stage.FETCH);
                } else if (waited > FETCH_TICKS) {
                    giveUp(com.killer560.hub.util.ModScreens.blocksAutomation(client) ? "a screen stayed open"
                            : "the Architect's First Draft could not be used");
                } else if (!com.killer560.hub.util.ModScreens.blocksAutomation(client) && MoveHold.stopped(player)
                        && useStep(client, player) == 2) {
                    uses++;
                    draftsAtUse = drafts(inv);
                    to(Stage.RESET);
                    ModChat.log("Architect", ModChat.text("Restart: used the draft in " + room + " (try " + uses + ")"));
                }
            }
            case RESET -> {
                if (drafts(inv) < draftsAtUse
                        || againAt >= 0 && AutoPuzzleActivity.clock() - againAt > AGAIN_TICKS) {
                    restarts++;
                    AutoPuzzleActivity.reset(room); // the next fail of this room is a new one, however soon
                    keepView = AutoPuzzlesFeature.autoOn(room); // an auto that is off never takes the view back
                    LOGGER.info("[AutoPuzzles] Restart: the draft was used up {} tick(s) after the click - '{}' is reset,"
                            + " its auto takes it again", AutoPuzzleActivity.clock() - since, room);
                    stage = Stage.IDLE;
                    if (againAt >= 0) {
                        AutoPuzzleActivity.stillFailed(client, room);
                    } else {
                        AutoPuzzleActivity.resetDone(room);
                        giveBack(client, player); // before the room's auto looks for its items
                    }
                } else if (waited > RESET_TICKS) {
                    if (uses >= MAX_USES) {
                        giveUp("the Architect's First Draft was not used up after " + uses + " tries");
                    } else {
                        to(Stage.USE);
                    }
                }
            }
            default -> {
            }
        }
    }
}
