package com.killer560.hub.terminals;

import com.killer560.hub.util.ActionGate;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;

/**
 * Hold To Click (both builds): while left click is held inside an open terminal, the slot under the cursor is clicked
 * again on a held-key rhythm: nothing for the First Delay after the press (the player's own press is the first click),
 * then at most one click every Repeat. It only repeats when the Terminal Solver says that slot is a correct click now
 * ({@link TerminalSolverFeature#pickAutoClickTarget}), so a wrong slot is never sent (Hypixel resets a terminal on one).
 * Melody clicks the row button once, when its moving pane is in the target column.
 * <p>
 * Every click asks {@link ActionGate}, and a slot with a click awaiting the server ({@link TerminalSolverFeature#isHoverClickBlocked})
 * is not clicked again. The player's own press is entered in that pending set too. Stands down when Auto Terminals is clicking.
 */
public final class HoldToClickFeature {

    private static boolean held;
    private static long nextRepeatAtMs;
    /** Left button down inside the open container screen, from its own events: vanilla's {@code isLeftPressed()} only updates with no screen open. */
    private static volatile boolean leftDown;
    private static Object leftDownScreen;

    private HoldToClickFeature() {
    }

    static void reset() {
        held = false;
        nextRepeatAtMs = 0;
    }

    /** Tracks the left button on every container screen. Fabric fires these before the screen sees the click, so a feature canceling it does not hide the press. */
    public static void register() {
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)) return;
            leftDown = false;
            net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
                if (com.killer560.hub.compat.McInput.button(event) == 0) {
                    leftDown = true;
                    leftDownScreen = s;
                }
                return true;
            });
            net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> {
                if (com.killer560.hub.compat.McInput.button(event) == 0) {
                    leftDown = false;
                }
                return true;
            });
        });
    }

    /** One frame, from {@link TerminalSolverFeature#refreshState} after its content-stability gates. */
    static void tick(ContainerScreen screen, TerminalType type, List<ItemStack> items,
                     Map<Integer, TerminalSolverFeature.SlotHighlight> highlights, boolean autoClickingThisType) {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isHoldToClickEnabled() || autoClickingThisType) {
            reset();
            return;
        }
        if (!leftDown || leftDownScreen != screen) {
            held = false;
            return;
        }
        long now = System.currentTimeMillis();
        if (!held) {
            // The press itself already went out through the normal path; enter it as pending so the first repeat waits for the server.
            held = true;
            nextRepeatAtMs = now + cfg.getHoldToClickFirstDelayMs();
            int pressed = HoverTerminalFeature.resolveHoveredSlot(screen);
            if (pressed >= 0 && type != TerminalType.MELODY && highlights.containsKey(pressed)
                    && !TerminalSolverFeature.isHoverClickBlocked(pressed, now)) {
                TerminalSolverFeature.registerHoverClick(pressed, pressed < items.size() ? items.get(pressed).copy() : ItemStack.EMPTY, now);
            }
            if (pressed >= 0 && type == TerminalType.MELODY) {
                HoverTerminalFeature.noteMelodyClick(pressed, now);
            }
            return;
        }
        if (now < nextRepeatAtMs || TerminalQolFeature.withinProtectionWindow()) return;
        int slot = HoverTerminalFeature.resolveHoveredSlot(screen);
        if (slot < 0) return;
        if (type == TerminalType.MELODY) {
            if (TerminalSolverFeature.melodyMatchedButtonSlot(items) != slot || HoverTerminalFeature.melodyGuardBlocks(slot, now)) {
                return;
            }
            if (TerminalSolverFeature.clickLimited() || !ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
            HoverTerminalFeature.noteMelodyClick(slot, now);
            TerminalSolverFeature.sendTerminalClick(screen, slot, 0, ContainerInput.CLONE);
            nextRepeatAtMs = now + cfg.getHoldToClickRepeatMs();
            return;
        }
        TerminalSolverFeature.SlotHighlight highlight = highlights.get(slot);
        if (highlight == null) return;
        TerminalSolverFeature.AutoClickTarget target = TerminalSolverFeature.pickAutoClickTarget(type, Map.of(slot, highlight));
        if (target == null || TerminalSolverFeature.isHoverClickBlocked(slot, now)) return;
        if (TerminalSolverFeature.clickLimited() || !ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
        ItemStack snapshot = slot < items.size() ? items.get(slot).copy() : ItemStack.EMPTY;
        TerminalSolverFeature.registerHoverClick(slot, snapshot, now);
        if (TerminalSolverFeature.sendTerminalClick(screen, target.slot(), target.button(), target.clickType())) {
            clicks++;
        }
        nextRepeatAtMs = now + cfg.getHoldToClickRepeatMs();
    }

    /** Repeat clicks sent since the game started. Read by the testkit (273/274); nothing in the mod reads it. */
    static int clicks;
}
