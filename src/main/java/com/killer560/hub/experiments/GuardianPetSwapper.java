package com.killer560.hub.experiments;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Before an autonomous run (re)starts, backs out to {@code /pets}, equips the first Guardian pet found (Hypixel sorts the menu by rarity then level, so no rarity parsing), then reopens the table. A state machine apart from {@link ExperimentNavigator} since it leaves the table; the Pets title can be "(1/2) Pets", which {@link #PETS_TITLE_PATTERN} matches and reads the page numbers from, so "Next Page" is clicked until a Guardian is found or the last page is reached.
 */
final class GuardianPetSwapper {

    private static final Logger LOGGER = ModLog.get("killer560smod-guardian-swap");
    private static final String MAIN_MENU_TITLE = "Experimentation Table";
    private static final Pattern PETS_TITLE_PATTERN = Pattern.compile("^(?:\\((\\d+)/(\\d+)\\)\\s*)?Pets$");
    private static final int PLAYER_INVENTORY_SLOTS = 36;
    private static final long STEP_DELAY_MS = 1000;
    /** How long after /pets the Pets menu may take to open before the swap is given up for this run. */
    private static final long PETS_SCREEN_TIMEOUT_MS = 10_000;

    enum Action { NONE, CLOSE_TABLE, RUN_PETS_COMMAND, CLICK_SLOT, NEXT_PAGE, CLOSE_NOT_FOUND, CLOSE_AND_REOPEN, PETS_NEVER_OPENED }

    record Result(Action action, int slot) {
        private static final Result NONE_RESULT = new Result(Action.NONE, -1);
    }

    /** Closing the table and sending {@code /pets} are two 1 s-paced steps; this is the gap between them. */
    private enum State { IDLE, WAITING_TO_SEND_PETS, AWAITING_PETS_SCREEN, CLICKED_PET }

    private State state = State.IDLE;
    private boolean doneThisRun = false;
    /** -1 = pacing clock not started yet - see {@link #tick}'s use of it. */
    private long lastActionAtMs = -1;

    void reset() {
        state = State.IDLE;
        doneThisRun = false;
        lastActionAtMs = -1;
    }

    /** Whether this run still needs the Guardian swap; {@link ExperimentsFeature} holds back "Start ETable" until it is done. */
    boolean isPending() {
        return !doneThisRun;
    }

    /** Called every tick with the open screen's title ("" if none; the gap between closing the table and the Pets screen must keep ticking). Returns the action to take this tick, or {@code NONE}. */
    Result tick(String title, ChestMenu menu, long now) {
        if (doneThisRun) {
            return Result.NONE_RESULT;
        }
        if (lastActionAtMs < 0) {
            lastActionAtMs = now;
            return Result.NONE_RESULT;
        }
        long elapsed = now - lastActionAtMs;
        if (elapsed < STEP_DELAY_MS) {
            return Result.NONE_RESULT;
        }

        switch (state) {
            case IDLE -> {
                if (!title.equals(MAIN_MENU_TITLE)) {
                    return Result.NONE_RESULT;
                }
                state = State.WAITING_TO_SEND_PETS;
                lastActionAtMs = now;
                return new Result(Action.CLOSE_TABLE, -1);
            }
            case WAITING_TO_SEND_PETS -> {
                // Wait the same full 1 s gap before sending /pets, whatever is open.
                state = State.AWAITING_PETS_SCREEN;
                lastActionAtMs = now;
                return new Result(Action.RUN_PETS_COMMAND, -1);
            }
            case AWAITING_PETS_SCREEN -> {
                Matcher pageMatch = PETS_TITLE_PATTERN.matcher(title);
                if (!pageMatch.matches() || menu == null) {
                    // A /pets that opened nothing (dropped, rate limited, refused) would leave the run waiting forever with the table already closed.
                    if (elapsed >= PETS_SCREEN_TIMEOUT_MS) {
                        LOGGER.warn("[t={}] Pets menu did not open {} ms after /pets - running without the Guardian swap",
                                now, elapsed);
                        doneThisRun = true;
                        state = State.IDLE;
                        lastActionAtMs = now;
                        return new Result(Action.PETS_NEVER_OPENED, -1);
                    }
                    return Result.NONE_RESULT;
                }
                int currentPage = pageMatch.group(1) != null ? Integer.parseInt(pageMatch.group(1)) : 1;
                int totalPages = pageMatch.group(2) != null ? Integer.parseInt(pageMatch.group(2)) : 1;
                GuardianScan scan = findBestGuardianSlot(menu);
                lastActionAtMs = now;
                if (scan.alreadyActive()) {
                    // Clicking a pet in /pets toggles it: a Guardian already out shows "Click to despawn!", so click nothing.
                    doneThisRun = true;
                    state = State.IDLE;
                    return new Result(Action.CLOSE_AND_REOPEN, -1);
                }
                if (scan.slotToSummon() >= 0) {
                    state = State.CLICKED_PET;
                    return new Result(Action.CLICK_SLOT, scan.slotToSummon());
                }
                if (currentPage < totalPages) {
                    int nextPageSlot = findNextPageSlot(menu);
                    if (nextPageSlot >= 0) {
                        return new Result(Action.NEXT_PAGE, nextPageSlot);
                    }
                    LOGGER.warn("[t={}] On page {}/{} but couldn't find a \"Next Page\" item to click", now, currentPage, totalPages);
                }
                // Either the last page, or no "Next Page" item could be found - nothing left to try.
                LOGGER.warn("[t={}] No Guardian pet found after checking page {}/{}",
                        now, currentPage, totalPages);
                doneThisRun = true;
                state = State.IDLE;
                return new Result(Action.CLOSE_NOT_FOUND, -1);
            }
            case CLICKED_PET -> {
                doneThisRun = true;
                state = State.IDLE;
                lastActionAtMs = now;
                return new Result(Action.CLOSE_AND_REOPEN, -1);
            }
        }
        return Result.NONE_RESULT;
    }

    /** @param slotToSummon the best inactive Guardian's slot (-1 if none); {@code alreadyActive} is true when a Guardian is already summoned, and then nothing is clicked. */
    private record GuardianScan(int slotToSummon, boolean alreadyActive) {
    }

    /** Picks the FIRST Guardian in slot order (the menu is sorted by rarity then level). A pet's lore ends in "Click to despawn!" (active; clicking would toggle it off, so it is never clicked) or "Left-click to summon!". */
    private GuardianScan findBestGuardianSlot(ChestMenu menu) {
        int containerSlotCount = menu.slots.size() - PLAYER_INVENTORY_SLOTS;
        for (Slot slot : menu.slots) {
            if (slot.index >= containerSlotCount) continue;
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) continue;
            String name = stack.getHoverName().getString();
            ItemLore lore = stack.get(DataComponents.LORE);
            String loreJoined = lore == null ? "" : String.join(" | ", lore.lines().stream()
                    .map(Component::getString).toList());
            if (!name.contains("Guardian")) continue;
            if (loreJoined.contains("Click to despawn!")) {
                return new GuardianScan(-1, true);
            }
            return new GuardianScan(slot.index, false);
        }
        return new GuardianScan(-1, false);
    }

    /** The slot of the "Next Page" item, or -1. */
    private int findNextPageSlot(ChestMenu menu) {
        int containerSlotCount = menu.slots.size() - PLAYER_INVENTORY_SLOTS;
        for (Slot slot : menu.slots) {
            if (slot.index >= containerSlotCount) continue;
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) continue;
            if (stack.getHoverName().getString().contains("Next Page")) {
                return slot.index;
            }
        }
        return -1;
    }
}
