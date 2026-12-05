package com.killer560.hub.terminals;

import com.killer560.hub.slotbinds.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.util.ActionGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.Random;

/** Hover Terminals (cheat only, default OFF, gated by {@link TerminalSolverConfig#isHoverTerminalsEnabled()}): resting the
 *  mouse over a slot the Terminal Solver says is correct sends its click, at most one per Hover Delay.
 *  <p>
 *  It owns no solving logic: it runs on the solver's highlights through {@link TerminalSolverFeature#pickAutoClickTarget}
 *  (the same rule Auto Terminals uses), so the Terminal Solver has to be ON.
 *  <p>
 *  Stands down for a terminal Auto Terminals is clicking: a second click on a slot cycles Rubix past the target and lands
 *  Numbers out of order. A hover click inside {@link TerminalQolFeature#withinProtectionWindow()} is not sent, so
 *  Protection's one-shot is not spent on a click the player never made. */
public final class HoverTerminalFeature {

    /** Melody only: the same-row guard {@code TerminalSolverFeature}'s Melody auto-click uses; a column match stays true for several frames. */
    private static final long MELODY_SAME_ROW_GUARD_MS = 250;
    /** Melody's least rest on a row button before it may click, whatever the delay (0 included). */
    private static final long MELODY_MIN_REST_MS = 100;
    private static final Random RANDOM = new Random();

    /** The hover pacing and click decision, shared by the real terminal ({@link #REAL}) and each Termism board. The Hover
     *  Delay is the least time between two hover clicks, not a dwell: the first goes at once. Melody's once-per-row guard is
     *  shared with Hold To Click. */
    public static final class Session {
        private int hoveredSlot = -1;
        private long hoverStartedAtMs;
        private long lastClickAtMs;
        private int armedDelayMs;
        private int lastMelodySlot = -1;
        private long lastMelodyAtMs;
        private int lastMelodyLime = -1;

        public void reset() {
            hoveredSlot = -1;
            hoverStartedAtMs = 0;
            lastClickAtMs = 0;
            armedDelayMs = 0;
            lastMelodySlot = -1;
            lastMelodyAtMs = 0;
            lastMelodyLime = -1;
        }

        public boolean melodyBlocks(int slot, long now, int limeSlot) {
            return slot == lastMelodySlot && (now - lastMelodyAtMs < MELODY_SAME_ROW_GUARD_MS || limeSlot == lastMelodyLime);
        }

        public void noteMelody(int slot, long now, int limeSlot) {
            lastMelodySlot = slot;
            lastMelodyAtMs = now;
            lastMelodyLime = limeSlot;
        }

        /** What a hover on {@code slot} should click right now, or null. Moves only the hover tracking; the caller checks
         *  its own gates, sends the click and then calls {@link #clicked}.
         *  @param melodyMatched the row button whose pane lines up with the target (Melody), else -1
         *  @param limeSlot where the moving pane is (Melody's same-row guard) */
        public TerminalSolverFeature.AutoClickTarget pick(TerminalType type, int slot,
                Map<Integer, TerminalSolverFeature.SlotHighlight> highlights, int melodyMatched, int limeSlot, long now) {
            TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
            if (slot != hoveredSlot) {
                hoveredSlot = slot;
                hoverStartedAtMs = now;
            }
            if (slot < 0) return null;
            if (type == TerminalType.MELODY) {
                // The rest on the button arms Melody: a click the instant the pointer arrives reads a board still changing.
                if (now - hoverStartedAtMs < Math.max(MELODY_MIN_REST_MS, cfg.getHoverDelayMs())
                        || !cfg.isHoverMelodyEnabled() || melodyMatched != slot || melodyBlocks(slot, now, limeSlot)) return null;
                return new TerminalSolverFeature.AutoClickTarget(slot, 0, ContainerInput.CLONE);
            }
            if (lastClickAtMs != 0 && now - lastClickAtMs < armedDelayMs) return null;
            TerminalSolverFeature.SlotHighlight highlight = highlights.get(slot);
            if (highlight == null) return null;
            // Single-entry map: asks whether THIS slot is clickable now (Numbers: null unless next in order).
            return TerminalSolverFeature.pickAutoClickTarget(type, Map.of(slot, highlight));
        }

        /** The click {@link #pick} returned went out. */
        public void clicked(TerminalType type, int slot, int limeSlot, long now) {
            if (type == TerminalType.MELODY) noteMelody(slot, now, limeSlot);
            lastClickAtMs = now;
            armedDelayMs = rollDelayMs(TerminalSolverConfig.getInstance());
        }
    }

    private static final Session REAL = new Session();

    private HoverTerminalFeature() {
    }

    /** Called from {@code TerminalSolverFeature#resetAutoClickState()}: every new terminal, quick reopen and screen close. */
    static void reset() {
        REAL.reset();
    }

    /** @return whether a Melody click on {@code slot} now would be a second click for the same pass of the pane. */
    static boolean melodyGuardBlocks(int slot, long now) {
        return REAL.melodyBlocks(slot, now, TerminalSolverFeature.melodyLastLimeSlot);
    }

    /** Records a Melody click on {@code slot} (hover, hold, or his own press under Hold To Click). */
    static void noteMelodyClick(int slot, long now) {
        REAL.noteMelody(slot, now, TerminalSolverFeature.melodyLastLimeSlot);
    }

    /** One frame of hover handling, called from {@link TerminalSolverFeature#refreshState()} after its content-stability and
     *  settle gates, so it never clicks into a terminal whose items are still arriving.
     *
     *  @param highlights            the solver's live highlights, the only source of "this slot needs pressing"
     *  @param autoClickingThisType  true when Auto Terminals is running for this terminal (see the class doc) */
    static void tick(ContainerScreen screen, TerminalType type, List<ItemStack> items,
                     Map<Integer, TerminalSolverFeature.SlotHighlight> highlights, boolean autoClickingThisType) {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isHoverTerminalsEnabled() || autoClickingThisType) {
            reset();
            return;
        }
        if (TerminalQolFeature.withinProtectionWindow()) {
            reset();
            return;
        }

        long now = System.currentTimeMillis();
        int slot = resolveHoveredSlot(screen);
        int matched = type == TerminalType.MELODY && slot >= 0 ? TerminalSolverFeature.melodyMatchedButtonSlot(items) : -1;
        TerminalSolverFeature.AutoClickTarget target = REAL.pick(type, slot, highlights, matched,
                TerminalSolverFeature.melodyLastLimeSlot, now);
        if (target == null) return;
        // One click per slot in flight (Panes would toggle back); Rubix needs several, spaced by the delay.
        if (type != TerminalType.MELODY && TerminalSolverFeature.isHoverClickBlocked(slot, now)) return;
        // Runs per render frame, so a click can come due on several frames of one tick; a denied frame changes nothing.
        if (TerminalSolverFeature.clickLimited() || !ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
        if (type != TerminalType.MELODY) {
            ItemStack snapshot = slot < items.size() ? items.get(slot).copy() : ItemStack.EMPTY;
            TerminalSolverFeature.registerHoverClick(slot, snapshot, now);
        }
        REAL.clicked(type, slot, TerminalSolverFeature.melodyLastLimeSlot, now);
        TerminalSolverFeature.sendTerminalClick(screen, target.slot(), target.button(), target.clickType());
        hoverClicks++;
    }

    /** Hover clicks sent since launch (testkit 1101-menu-term-hover-gap). */
    static int hoverClicks;

    /** @return the terminal-grid slot index under the mouse, or -1.
     *  <p>
     *  With Custom GUI off it reads {@code hoveredSlot} through {@link AbstractContainerScreenAccessor}; with it on the real
     *  slots are redrawn as a scaled panel, so only that panel's hit-test ({@link TerminalSolverFeature#customGuiSlotAt}) is right.
     *  Player-inventory slots are excluded: the terminal grid is exactly indices {@code [0, terminalSlotCount)}. */
    static int resolveHoveredSlot(AbstractContainerScreen<?> screen) {
        int terminalSlots = TerminalSolverFeature.getCurrentTerminalSlotCount();
        if (terminalSlots <= 0) return -1;
        int index;
        if (TerminalSolverFeature.isCustomGuiActive()) {
            Minecraft client = Minecraft.getInstance();
            if (client.getWindow() == null) return -1;
            index = TerminalSolverFeature.customGuiSlotAt(screen,
                    client.mouseHandler.getScaledXPos(client.getWindow()),
                    client.mouseHandler.getScaledYPos(client.getWindow()));
        } else {
            Slot hovered = ((AbstractContainerScreenAccessor) screen).killer560smod$getHoveredSlot();
            index = hovered == null ? -1 : hovered.index;
        }
        return index >= 0 && index < terminalSlots ? index : -1;
    }

    /** @return the gap before the next hover click: the configured delay plus a random 0..jitter ms (default 0). */
    static int rollDelayMs(TerminalSolverConfig cfg) {
        int jitter = cfg.getHoverJitterMs();
        return cfg.getHoverDelayMs() + (jitter <= 0 ? 0 : RANDOM.nextInt(jitter + 1));
    }
}
