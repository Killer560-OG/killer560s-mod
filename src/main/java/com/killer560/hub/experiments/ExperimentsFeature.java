package com.killer560.hub.experiments;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.phys.EntityHitResult;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ThreadLocalRandom;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;

/**
 * Runs off the client tick on open container screens. Solver ({@link ExperimentsConfig#isEnabled()}) only highlights and never clicks; Autonomous ({@link ExperimentsConfig#isAutonomousMode()}) auto-clicks via CLONE clicks and navigates menus (see {@link ExperimentNavigator}). Independent settings.
 */
public final class ExperimentsFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-experiments");
    // Hypixel pays the max Enchanting Exp once you pass these round counts; more rounds give nothing, whatever the tier.
    private static final int CHRONOMATRON_REWARD_CAP = 15;
    private static final int ULTRASEQUENCER_REWARD_CAP = 20;

    private static final ExperimentSolver SOLVER = new ExperimentSolver();
    private static final ExperimentNavigator NAVIGATOR = new ExperimentNavigator();
    private static final GuardianPetSwapper GUARDIAN_SWAPPER = new GuardianPetSwapper();
    private static String lastTitle = "";
    /** When the last PUZZLE click actually went out (not when it was decided); the solver paces its next click from here. */
    private static long lastClickAtMs = 0L;
    /** When the last automated click of any kind actually went out; see {@link #gateGatedClick}'s spacing. */
    private static long lastClickSentAtMs = 0L;
    /** A puzzle click is decided and still waiting to be sent (jitter, spacing or ActionGate). The solver decides
     *  nothing else until it goes, so two puzzle clicks can never be queued at once. */
    private static boolean puzzleClickInFlight = false;
    private static long puzzleClickDecidedAtMs = 0L;
    /** A click in flight longer than this was lost; stop waiting rather than stall the round. */
    private static final long PUZZLE_CLICK_STALE_MS = 5_000L;
    private static long lastExitAttemptAtMs = 0L;
    /** Rounds for max bonus on the current game, read from "Chain of N:"/"Series of N:" lore; -1 = use the configured default. */
    private static int activeRoundsNeeded = -1;
    /** Solver Only's max-clicks chat notice fires once per round; reset with {@link #activeRoundsNeeded}. */
    private static boolean maxClicksNotifiedThisRound = false;
    /**
     * The table entity the player last right-clicked (passively via {@link UseEntityCallback}), kept to reopen the table; cleared on world change since an Entity pins its whole ClientLevel.
     */
    private static Entity lastInteractedEntity = null;

    /** The world {@link #lastInteractedEntity} belongs to, so a change can drop it. */
    private static net.minecraft.world.level.Level lastEntityLevel = null;

    /** Drops the remembered entity when the world it came from is gone. */
    private static void forgetEntityOnWorldChange(net.minecraft.client.Minecraft client) {
        net.minecraft.world.level.Level now = client == null ? null : client.level;
        if (now != lastEntityLevel) {
            lastEntityLevel = now;
            lastInteractedEntity = null;
        }
    }
    /** 0 = none pending; else when {@link #maybeReopenTable} fires (1 s after a claim closes the table). */
    private static long pendingReopenAtMs = 0L;
    /** Actions awaiting their (jittered) fire time; a list so a same-tick claim and nav click do not clobber each other. */
    private static final List<PendingAction> pendingActions = new ArrayList<>();
    /** Latest cell snapshot while a puzzle mode is active, reused by the highlight renderer; empty otherwise. */
    private static List<ExperimentSolver.Cell> lastCells = List.of();
    /** Carried item was non-empty last tick; makes the accidental-pickup clear fire once per pickup. */
    private static boolean wasHoldingCarriedItem = false;
    /** Real item of every visible Superpairs slot (keys 9-44, bounded), so a re-covered known tile can still render. */
    private static final Map<Integer, ItemStack> superpairsIconCache = new HashMap<>();
    private static final int HIGHLIGHT_SEQUENCE_COLOR = 0xFF00FF00;
    /** The click after the next (Chronomatron/Ultrasequencer), shown one step ahead in orange. */
    private static final int HIGHLIGHT_FOLLOWING_CLICK_COLOR = 0xFFFFA500;
    /** A Superpairs pair known to match but not yet linked; see {@link #HIGHLIGHT_CONFIRMED_MATCH_COLOR}. */
    private static final int HIGHLIGHT_MATCH_COLOR = 0xFFFFD700;
    /** A known Superpairs single whose partner has not turned up. */
    private static final int HIGHLIGHT_KNOWN_SINGLE_COLOR = 0xFF00BFFF;
    /** A Superpairs pair actually linked (both tiles revealed, see {@link ExperimentSolver#superpairsConfirmedMatches}). */
    private static final int HIGHLIGHT_CONFIRMED_MATCH_COLOR = 0xFF00FF00;
    private static final int SLOT_SIZE = 16;
    /** Autonomous mode waits for a real click on "Start ETable" so the Guardian-pet swap runs first; reset only on world change. */
    private static boolean armed = false;

    private record PendingAction(Runnable action, long fireAtMs) {
    }

    // Only so log lines fire on a change, not every tick.
    private static ExperimentSolver.Mode lastLoggedMode = ExperimentSolver.Mode.NONE;

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("ExperimentsFeature", client -> tick()));
        com.killer560.hub.rngmeter.HypixelMarketPrices.FEED.neededBy("Experiments", () -> {
            ExperimentsConfig cfg = ExperimentsConfig.getInstance();
            return cfg.isProfitTrackerEnabled()
                    || cfg.isSuperpairsExploreFirst() && (cfg.isEnabled() || cfg.isAutonomousMode()); // weighs rewards by coins
        });
        // Escape and the Emergency Cancel Key stop a run; the press is swallowed so the board stays open.
        com.killer560.hub.macrostop.MacroStop.register("Auto E-Table", com.killer560.hub.macrostop.MacroStop.Kind.CLICK,
                () -> armed, ExperimentsFeature::stopRun, com.killer560.hub.macrostop.MacroStop.SWALLOW_STOP);
        // Superpairs' Adaptive Timeout extends its confirm wait by however long the server stalls.
        com.killer560.hub.util.ServerLag.register();
        // Profit tracker: own hooks, gated on its own toggle (logging rewards needs no solver).
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ExperimentsProfitTracker.tick", com.killer560.hub.util.FeatureBits.register("Experiments Profit Tracker tick", () -> ExperimentsConfig.getInstance().isProfitTrackerEnabledRaw()), ExperimentsProfitTracker::tick));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                ExperimentsProfitTracker.onGameMessage(message);
            }
        });
        // Done flags reset only on a world change, not on every screen close (that made the navigator redo finished games).
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            NAVIGATOR.reset();
            GUARDIAN_SWAPPER.reset();
            armed = false;
        });
        // Never cancels; remembers the entity the player right-clicked so autonomous mode can reopen the table.
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            lastInteractedEntity = entity;
            lastEntityLevel = entity.level();
            return InteractionResult.PASS;
        });

        // Start button (the Guardian Swap countdown once armed) is a HUD-editable element, drawn from renderStartButtonOverContainer in the container's own render pass.
        SuperpairsHud.register();
        HudElementRegistry.markContainerOnly(START_BUTTON_ELEMENT_ID);
        HudElementRegistry.register(new HudElement() {
            @Override
            public String id() {
                return START_BUTTON_ELEMENT_ID;
            }

            @Override
            public String displayName() {
                return "Start ETable Button";
            }

            @Override
            public int defaultX() {
                return com.killer560.hub.hud.ContainerButtonSpot.spot(START_BUTTON_ELEMENT_ID, 0, 1)[0];
            }

            @Override
            public int defaultY() {
                return com.killer560.hub.hud.ContainerButtonSpot.spot(START_BUTTON_ELEMENT_ID, 0, 1)[1];
            }

            @Override
            public float defaultScale() {
                return com.killer560.hub.hud.ContainerButtonSpot.fitScale(1);
            }

            @Override
            public int width() {
                return START_BUTTON_WIDTH;
            }

            @Override
            public int height() {
                return START_BUTTON_HEIGHT;
            }

            @Override
            public boolean isEnabledInSettings() {
                // Only drawn inside the table menu: open the table, then the HUD editor within HudSeen.GRACE_MS, to edit it. Follows the automation toggle.
                return ExperimentsConfig.getInstance().isAutonomousMode();
            }

            @Override
            public void render(GuiGraphicsExtractor graphics, int x, int y) {
                drawButtonBox(graphics, x, y, "Start ETable");
            }
        });
    }

    /** Now a no-op: highlights moved to {@link #renderStartButtonOverContainer}, because this early Gui pass is covered by the container's dark background. Still called by GuiOverlays. */
    public static void renderOverlay(GuiGraphicsExtractor graphics) {
    }

    private static final String START_BUTTON_ELEMENT_ID = "experiments_start_button";
    // Size comes from Croesus's start button; only the scale is stored per element.
    private static final int START_BUTTON_WIDTH = com.killer560.hub.croesus.AutoCroesusFeature.sharedStartButtonWidth();
    private static final int START_BUTTON_HEIGHT = com.killer560.hub.croesus.AutoCroesusFeature.sharedStartButtonHeight();

    /**
     * Called from ExperimentsContainerRenderMixin after the container draws its background (the earlier Gui pass gets dimmed). Position and scale are HUD-editable; the Guardian-swap countdown takes the same spot once armed.
     */
    public static void renderStartButtonOverContainer(GuiGraphicsExtractor graphics) {
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        // Highlights follow the solver toggle, the Start button the automation toggle.
        if (cfg.isEnabled()) {
            renderHighlights(graphics, cfg);
        }
        if (lastLoggedMode == ExperimentSolver.Mode.SUPERPAIRS) {
            SuperpairsHud.renderOverContainer(graphics, SOLVER.superpairsSummary(lastCells));
        }
        if (shouldShowStartButton()) {
            int[] pos = resolveStartButtonPosition().clone();
            float scale = resolveStartButtonScale();
            pos[1] = (int) com.killer560.hub.gui.UiHooks.keepAbove.y(
                    com.killer560.hub.compat.McCompat.screen(net.minecraft.client.Minecraft.getInstance()), pos[0], pos[1],
                    START_BUTTON_WIDTH * scale, START_BUTTON_HEIGHT * scale); // clear of the search bar
            // Where the button really appears; the element's render() is only the HUD editor's preview.
            HudSeen.markDrawn(START_BUTTON_ELEMENT_ID);
            com.killer560.hub.containercover.ContainerCover.coverRectOnCurrentScreen("experiments.start",
                    pos[0], pos[1], pos[0] + START_BUTTON_WIDTH * scale, pos[1] + START_BUTTON_HEIGHT * scale);
            graphics.pose().pushMatrix();
            graphics.pose().translate(pos[0], pos[1]);
            graphics.pose().scale(scale, scale);
            if (!com.killer560.hub.hud.HudEditorScreen.drawingParent) {
                drawButtonBox(graphics, 0, 0, "Start ETable");
            }
            graphics.pose().popMatrix();
        }
    }

    // Same dark background and amber border as SettingsButtonWidget.
    private static final int START_BUTTON_BG = 0xFF1A1A1A;
    private static final int START_BUTTON_BORDER = 0xFFCC6600;

    public static void drawButtonBox(GuiGraphicsExtractor graphics, int x, int y, String label) {
        com.killer560.hub.gui.OverlayPalette menu = com.killer560.hub.gui.OverlayThemes.of(com.killer560.hub.gui.OverlayThemes.EXPERIMENTS_START_BUTTONS);
        graphics.fill(x, y, x + START_BUTTON_WIDTH, y + START_BUTTON_HEIGHT, menu == null ? START_BUTTON_BG : menu.control());
        graphics.outline(x, y, START_BUTTON_WIDTH, START_BUTTON_HEIGHT, menu == null ? ThemeAccent.accent(START_BUTTON_BORDER) : menu.accent());
        graphics.centeredText(Minecraft.getInstance().font, label, x + START_BUTTON_WIDTH / 2, y + 6, menu == null ? 0xFFFFFFFF : menu.text());
    }

    private static HudElement startButtonElement() {
        return HudElementRegistry.byId(START_BUTTON_ELEMENT_ID);
    }

    private static int[] resolveStartButtonPosition() {
        HudElement element = startButtonElement();
        return element == null ? new int[]{0, 0} : HudElementRegistry.resolvePosition(element);
    }

    private static float resolveStartButtonScale() {
        HudElement element = startButtonElement();
        return element == null ? 1.0f : HudElementRegistry.resolveScale(element);
    }

    /** Start ETable shows when Auto E-Table is on, the run is not armed yet and the table's main menu is open. Independent of the solver toggle; does not wait on the Guardian swap (that starts after the press). */
    static boolean shouldShowStartButton() {
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        if (!cfg.isAutonomousMode() || armed) {
            return false;
        }
        return McCompat.screen(Minecraft.getInstance()) instanceof ContainerScreen screen
                && screen.getTitle().getString().equals("Experimentation Table");
    }

    /** The Start ETable button's box {x, y, w, h} in the screen coordinates {@link #tryClickStartButton} tests (testkit). */
    public static int[] startButtonBounds() {
        int[] pos = resolveStartButtonPosition();
        float scale = resolveStartButtonScale();
        return new int[]{pos[0], pos[1], Math.round(START_BUTTON_WIDTH * scale), Math.round(START_BUTTON_HEIGHT * scale)};
    }

    public static boolean tryClickStartButton(double mouseX, double mouseY) {
        if (!shouldShowStartButton()) {
            return false;
        }
        int[] b = startButtonBounds();
        if (mouseX < b[0] || mouseX >= b[0] + b[2] || mouseY < b[1] || mouseY >= b[1] + b[3]) {
            return false;
        }
        armed = true;
        return true;
    }

    /** Frames a Superpairs board drew its highlights / skipped them for the click switch - testkit evidence of which path ran. */
    public static volatile long superpairsHighlightFrames;
    public static volatile long superpairsHighlightsHiddenFrames;

    /** Solver-Only's visible effect: tints over the correct slot(s), never a click. */
    private static void renderHighlights(GuiGraphicsExtractor graphics, ExperimentsConfig cfg) {
        if (!(McCompat.screen(Minecraft.getInstance()) instanceof ContainerScreen screen)) {
            return;
        }
        ExperimentSolver.Mode mode = lastLoggedMode;
        if (mode == ExperimentSolver.Mode.NONE) {
            return;
        }
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int left = accessor.killer560smod$getLeftPos();
        int top = accessor.killer560smod$getTopPos();
        ChestMenu menu = screen.getMenu();

        // Start a fresh stratum: item icons render with depth and would lose to the vanilla item drawn at the same spot.
        graphics.nextStratum();

        switch (mode) {
            // Show only the next click (green) and the one after (orange).
            case CHRONOMATRON -> {
                int next = SOLVER.chronomatronNextClickSlot();
                int following = SOLVER.chronomatronFollowingClickSlot();
                // A repeated note makes next and following share slots; draw following first so next (green) wins.
                for (int[] step : new int[][]{{following, HIGHLIGHT_FOLLOWING_CLICK_COLOR}, {next, HIGHLIGHT_SEQUENCE_COLOR}}) {
                    if (step[0] >= 0) {
                        highlightSlot(graphics, menu, step[0], left, top, step[1], null);
                        highlightMatchingChronomatronSlots(graphics, menu, step[0], left, top, step[1]);
                    }
                }
            }
            case ULTRASEQUENCER -> {
                int next = SOLVER.ultrasequencerNextClickSlot();
                int following = SOLVER.ultrasequencerFollowingClickSlot();
                if (next >= 0) highlightSlot(graphics, menu, next, left, top, HIGHLIGHT_SEQUENCE_COLOR, null);
                if (following >= 0) highlightSlot(graphics, menu, following, left, top, HIGHLIGHT_FOLLOWING_CLICK_COLOR, null);
            }
            case SUPERPAIRS -> {
                // Follows Auto E-Table's "Auto-Solve Superpairs" switch, but only while Auto E-Table is on: with it off that
                // row is not shown, so it must not act. A legit build has neither and always shows them.
                if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && cfg.isAutonomousMode() && !cfg.isSuperpairsEnabled()) {
                    superpairsHighlightsHiddenFrames++;
                    return;
                }
                superpairsHighlightFrames++;
                // Label every known tile with what is under it; known singles get their own color.
                // Read from the per-tick view: matches and labels change only when the board is re-read.
                SuperpairsView view = superpairsView();
                List<int[]> matches = view.matches;
                Set<Integer> confirmedSlots = view.confirmedSlots;
                Set<Integer> matchedSlots = view.matchedSlots;
                Map<Integer, String> knownNames = view.labels;
                for (int[] match : matches) {
                    // Green once linked (both tiles revealed), gold while only known.
                    int color = confirmedSlots.contains(match[0]) && confirmedSlots.contains(match[1])
                            ? HIGHLIGHT_CONFIRMED_MATCH_COLOR : HIGHLIGHT_MATCH_COLOR;
                    highlightSlot(graphics, menu, match[0], left, top, color, knownNames.get(match[0]));
                    highlightSlot(graphics, menu, match[1], left, top, color, knownNames.get(match[1]));
                }
                for (Map.Entry<Integer, String> entry : knownNames.entrySet()) {
                    if (matchedSlots.contains(entry.getKey())) continue;
                    highlightSlot(graphics, menu, entry.getKey(), left, top, HIGHLIGHT_KNOWN_SINGLE_COLOR, entry.getValue());
                }
                // With nothing known yet, Autonomous mode suggests the next exploration click; Solver Only shows none.
                if (cfg.isAutonomousMode() && matches.isEmpty() && knownNames.isEmpty()) {
                    int suggested = view.suggested;
                    if (suggested >= 0) {
                        highlightSlot(graphics, menu, suggested, left, top, HIGHLIGHT_SEQUENCE_COLOR, null);
                    }
                }
            }
            case NONE -> {
            }
        }
    }

    // The plain XP reward ("46k Enchanting Exp") shows as just its amount; truncation left a stray "46k E".
    private static final Pattern XP_AMOUNT_LABEL = Pattern.compile("^([\\d,.]+[kKmM]?)\\s+Enchanting Exp$");

    private static String shortLabel(String name) {
        if (name == null) {
            return null;
        }
        String stripped = ExperimentSolver.SECTION_CODE.matcher(name).replaceAll("").trim();
        if (stripped.isEmpty()) {
            return null;
        }
        Matcher xpMatch = XP_AMOUNT_LABEL.matcher(stripped);
        return xpMatch.matches() ? xpMatch.group(1) : stripped;
    }

    private record LabelLayout(List<String> lines, float scale) {
    }

    private static final Map<String, LabelLayout> LABEL_LAYOUTS = new HashMap<>();

    /** Largest label scale - the size every label was drawn at before it could shrink. */
    private static final float LABEL_MAX_SCALE = 0.5f;

    /** Draws {@code label} in the 16px slot at (x0, y0), bottom-aligned, in whichever one-to-three-line wrap allows the biggest text (max {@link #LABEL_MAX_SCALE}). */
    private static void drawSlotLabel(GuiGraphicsExtractor graphics, String label, int x0, int y0) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        // The layout depends only on the text, and a board shows the same few labels every frame.
        LabelLayout layout = LABEL_LAYOUTS.get(label);
        if (layout == null) {
            String[] words = label.split(" ");
            List<String> best = List.of(label);
            float bestScale = fitScale(font, best);
            for (int lines = 2; lines <= Math.min(3, words.length); lines++) {
                List<String> wrapped = wrapWords(font, words, lines);
                float scale = fitScale(font, wrapped);
                if (scale > bestScale) {
                    best = wrapped;
                    bestScale = scale;
                }
            }
            if (LABEL_LAYOUTS.size() >= 256) {
                LABEL_LAYOUTS.clear();
            }
            layout = new LabelLayout(best, bestScale);
            LABEL_LAYOUTS.put(label, layout);
        }
        List<String> best = layout.lines();
        float bestScale = layout.scale();
        float lineHeight = font.lineHeight * bestScale;
        float top = y0 + SLOT_SIZE - lineHeight * best.size();
        graphics.pose().pushMatrix();
        graphics.pose().translate(x0, top);
        graphics.pose().scale(bestScale, bestScale);
        for (int i = 0; i < best.size(); i++) {
            graphics.text(font, best.get(i), 1, i * font.lineHeight, 0xFFFFFFFF, true);
        }
        graphics.pose().popMatrix();
    }

    /** Scale at which every line fits the slot's width and all of them its height. */
    private static float fitScale(net.minecraft.client.gui.Font font, List<String> lines) {
        int widest = 1;
        for (String line : lines) {
            widest = Math.max(widest, font.width(line) + 1);
        }
        float byWidth = SLOT_SIZE / (float) widest;
        float byHeight = SLOT_SIZE / (float) (font.lineHeight * lines.size());
        return Math.min(LABEL_MAX_SCALE, Math.min(byWidth, byHeight));
    }

    /** Splits {@code words} into exactly {@code lines} lines, greedily keeping each line under an even
     *  share of the total width so the widest line - which sets the scale - stays as narrow as it can. */
    private static List<String> wrapWords(net.minecraft.client.gui.Font font, String[] words, int lines) {
        int target = font.width(String.join(" ", words)) / lines;
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            int wordsLeft = words.length - i;
            int linesLeft = lines - out.size();
            boolean mustBreak = line.length() > 0 && wordsLeft < linesLeft;
            boolean wouldOverflow = line.length() > 0
                    && font.width(line + " " + words[i]) > target && linesLeft > 1;
            if (mustBreak || wouldOverflow) {
                out.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(words[i]);
        }
        out.add(line.toString());
        return out;
    }

    /** Lights the rest of a multi-block Chronomatron note: every other slot in the SAME column as {@code primarySlot} showing the same item (the solver records one slot per run; other columns may reuse the color for another note). */
    private static void highlightMatchingChronomatronSlots(GuiGraphicsExtractor graphics, ChestMenu menu, int primarySlot, int left, int top, int color) {
        String itemId = lastCells.stream().filter(c -> c.slot() == primarySlot).findFirst().map(ExperimentSolver.Cell::itemId).orElse(null);
        if (itemId == null || itemId.isEmpty()) {
            return;
        }
        int column = primarySlot % 9;
        for (ExperimentSolver.Cell cell : lastCells) {
            if (cell.slot() == primarySlot || cell.slot() < 10 || cell.slot() > 43) continue;
            if (cell.slot() % 9 != column) continue;
            if (itemId.equals(cell.itemId())) {
                highlightSlot(graphics, menu, cell.slot(), left, top, color, null);
            }
        }
    }

    /** The cached item for a known Superpairs slot that is covered again, else null. Used by ExperimentsSlotItemMixin, which substitutes it at the source (Slot.getItem) because a second item drawn on top lost the depth test. */
    public static ItemStack superpairsGhostIcon(int slot) {
        // Mode gate: a blank covered Chronomatron slot would otherwise show a stale Superpairs icon.
        if (lastLoggedMode != ExperimentSolver.Mode.SUPERPAIRS || !com.killer560.hub.util.SkyblockGate.allows()) {
            return null;
        }
        return superpairsView().ghosts.get(slot);
    }

    /** One board read's Superpairs overlay data (matches, labels, ghost icons), built once per read instead of per frame. */
    private static final class SuperpairsView {
        List<int[]> matches = List.of();
        final Set<Integer> confirmedSlots = new HashSet<>();
        final Set<Integer> matchedSlots = new HashSet<>();
        final Map<Integer, String> labels = new HashMap<>();
        final Map<Integer, ItemStack> ghosts = new HashMap<>();
        int suggested = -1;
    }

    private static SuperpairsView superpairsView;
    /** The {@link #lastCells} list {@link #superpairsView} was built from; a new tick brings a new list. */
    private static List<ExperimentSolver.Cell> superpairsViewFor;

    private static SuperpairsView superpairsView() {
        List<ExperimentSolver.Cell> cells = lastCells;
        if (superpairsView != null && superpairsViewFor == cells) {
            return superpairsView;
        }
        SuperpairsView view = new SuperpairsView();
        view.matches = SOLVER.superpairsKnownMatches(cells);
        for (int[] confirmed : SOLVER.superpairsConfirmedMatches(cells)) {
            view.confirmedSlots.addAll(List.of(confirmed[0], confirmed[1]));
        }
        for (int[] match : view.matches) {
            view.matchedSlots.addAll(List.of(match[0], match[1]));
        }
        SOLVER.superpairsKnownItemNames(cells).forEach((slot, name) -> view.labels.put(slot, shortLabel(name)));
        if (view.matches.isEmpty() && view.labels.isEmpty()) {
            view.suggested = SOLVER.superpairsSuggestedExploreSlot(cells);
        }
        for (ExperimentSolver.Cell cell : cells) {
            if (!ExperimentSolver.isRevealedPair(cell)) {
                ItemStack icon = superpairsIconCache.get(cell.slot());
                if (icon != null) {
                    view.ghosts.put(cell.slot(), icon);
                }
            }
        }
        superpairsView = view;
        superpairsViewFor = cells;
        return view;
    }

    /** Draws the colored border and label only; the ghost icon comes from ExperimentsSlotItemMixin (drawing it here doubled it). */
    private static void highlightSlot(GuiGraphicsExtractor graphics, ChestMenu menu, int slotIndex, int left, int top, int color, String label) {
        if (slotIndex < 0 || slotIndex >= menu.slots.size()) {
            return;
        }
        Slot slot = menu.slots.get(slotIndex);
        int x0 = left + slot.x;
        int y0 = top + slot.y;
        if (SlotHighlights.claim(SlotHighlights.Layer.EXPERIMENT, slotIndex)) {
            if (SlotStyles.outlines(SlotHighlights.Layer.EXPERIMENT)) {
                graphics.outline(x0 - 1, y0 - 1, SLOT_SIZE + 2, SLOT_SIZE + 2, color);
            }
            if (SlotStyles.fills(SlotHighlights.Layer.EXPERIMENT)) {
                SlotStyles.wash(graphics, x0, y0, color);
            }
        }
        if (label != null) {
            drawSlotLabel(graphics, label, x0, y0);
        }
    }

    /** The body turn for the table re-open when the reported look misses it (util/TurnFirst); camera never moves. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst();

    private static void tick() {
        TURN.tick(Minecraft.getInstance().player); // first, always: a turned body is given back the tick after
        ExperimentsConfig gate = ExperimentsConfig.getInstance();
        if (!gate.isEnabled() && !gate.isAutonomousMode()) {
            // Switched off with a board open: the closing tick never runs, so clear the mode, board and ghost icons.
            if (lastLoggedMode != ExperimentSolver.Mode.NONE) {
                SOLVER.select("");
                logModeChangeIfAny(ExperimentSolver.Mode.NONE, "");
                lastCells = List.of();
            }
            return;
        }
        try {
            tickUnsafe();
        } catch (Exception e) {
            LOGGER.error("Experiment solver tick failed", e);
        }
    }

    private static void tickUnsafe() {
        Minecraft client = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        firePendingActions(now);
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        if (!(McCompat.screen(client) instanceof ContainerScreen screen)) {
            SOLVER.select("");
            logModeChangeIfAny(ExperimentSolver.Mode.NONE, "");
            lastCells = List.of();
            if (cfg.isAutonomousMode()) {
                // The Guardian swapper must keep ticking in the gap (no screen open) between closing the table and sending /pets.
                if (McCompat.screen(client) != null) {
                    // A chat or menu opened mid-run does not stop it (only Escape / Emergency Cancel Key do); it waits.
                } else if (armed && cfg.isAutoSwapGuardianPet() && GUARDIAN_SWAPPER.isPending()) {
                    GuardianPetSwapper.Result swap = GUARDIAN_SWAPPER.tick("", null, now);
                    if (swap.action() != GuardianPetSwapper.Action.NONE) {
                        applyGuardianSwapAction(swap, null, now, cfg);
                    }
                } else {
                    maybeReopenTable(client, now);
                }
            }
            return;
        }

        String title = screen.getTitle().getString();
        ExperimentSolver.Mode mode = SOLVER.select(title);
        logModeChangeIfAny(mode, title);
        if (!title.equals(lastTitle)) {
            // lastClickAtMs is not reset on a title change: 0 would let the next click go out at once.
            lastTitle = title;
        }

        ChestMenu menu = screen.getMenu();

        if (mode != ExperimentSolver.Mode.NONE) {
            List<ExperimentSolver.Cell> cells = snapshot(menu);
            lastCells = cells;
            if (mode == ExperimentSolver.Mode.SUPERPAIRS) {
                updateSuperpairsIconCache(menu, cells);
            }
            // Hypixel may echo the note item into the cursor despite blocked drags and CLONE clicks; clear it once on pickup (PICKUP at slot -999, like clicking outside the inventory).
            // Same gate as shouldBlockManualMisclick: this only cleans up after that block.
            if ((mode == ExperimentSolver.Mode.CHRONOMATRON || mode == ExperimentSolver.Mode.ULTRASEQUENCER)
                    && cfg.isEnabled() && cfg.isClickProtectionEnabled() && !runDriving(cfg)) {
                ItemStack carried = menu.getCarried();
                boolean holdingNow = carried != null && !carried.isEmpty();
                // Only the echoed note (no SkyBlock id): an item of his own picked up from his inventory would be thrown out.
                if (holdingNow && !wasHoldingCarriedItem
                        && com.killer560.hub.profileviewer.item.LegacyItems.skyblockId(carried).isEmpty()) {
                    client.gameMode.handleContainerInput(menu.containerId, -999, 0, ContainerInput.PICKUP, client.player);
                }
                wasHoldingCarriedItem = holdingNow;
            }

            // Requires armed so the emergency-cancel key also stops puzzle clicking (it falls through to the observe-only path).
            ExperimentsProfitTracker.noteRounds(mode, SOLVER.currentChainLength(), activeRoundsNeeded);
            if (cfg.isAutonomousMode() && armed) {
                // Checked before the max-chain exit below, which returns early every tick once the threshold is hit.
                maybeNotifyMaxClicksReached(mode, cfg);
                if (superpairsBoardFinished(mode)) {
                    escapeFinishedSuperpairs(screen, now, cfg);
                    return;
                }
                if (chainLengthAtOrOverMax(mode, cfg)) {
                    tryExitFinishedRound(screen, menu, now);
                    return;
                }
                if (puzzleClickInFlight && now - puzzleClickDecidedAtMs > PUZZLE_CLICK_STALE_MS) {
                    LOGGER.warn("Experiments: a puzzle click decided {} ms ago never went out - no longer waiting on it",
                            now - puzzleClickDecidedAtMs);
                    puzzleClickInFlight = false;
                }
                if (puzzleClickInFlight) {
                    // The last decided click has not gone out yet: learn from the board, decide nothing.
                    SOLVER.observe(cells, cfg.isSuperpairsValuableOnly(), now);
                } else {
                    OptionalInt click = SOLVER.nextClick(cells, cfg.isSuperpairsEnabled(), cfg.isSuperpairsValuableOnly(),
                            now, lastClickAtMs, cfg.getDelayMs(), cfg.getFirstClickDelayMs());
                    if (click.isPresent()) {
                        puzzleClickInFlight = true;
                        puzzleClickDecidedAtMs = now;
                        Screen ownScreen = McCompat.screen(Minecraft.getInstance());
                        scheduleAction(gateGatedClick(menu.containerId, click.getAsInt(), ownScreen,
                                now + GATE_RETRY_BUDGET_MS, true), now, cfg);
                    }
                }
            } else {
                // Not clicking (automation off or not yet armed): observe so the highlights are accurate, never click.
                SOLVER.observe(cells, cfg.isSuperpairsValuableOnly(), now);
                maybeNotifyMaxClicksReached(mode, cfg);
            }
        } else {
            lastCells = List.of();
            // Solver Only has no navigator, so passively scan tier-pick screens for the rounds-needed lore.
            if (!runDriving(cfg)) {
                NAVIGATOR.peekTierScreenForRoundsNeeded(menu, title);
            }
        }

        if (cfg.isAutonomousMode() && armed) {
            // The Guardian swap starts only after Start ETable is pressed; navigation is held off until it finishes.
            boolean guardianPending = cfg.isAutoSwapGuardianPet() && GUARDIAN_SWAPPER.isPending();
            if (guardianPending) {
                GuardianPetSwapper.Result swap = GUARDIAN_SWAPPER.tick(title, menu, now);
                if (swap.action() != GuardianPetSwapper.Action.NONE) {
                    applyGuardianSwapAction(swap, menu, now, cfg);
                }
            } else if (looksLikeExperimentationTableScreen(title)) {
                // Only touch Experimentation Table screens; any other container (Pets, Auction House...) would get tier-pick or claim clicks.
                tryClaimIfAvailable(menu, now);
                int navSlot = NAVIGATOR.nextNavigationClick(screen, mode, now, cfg.getAutoRenewCount(), cfg.getTitanicMaxPriceCoins());
                if (navSlot >= 0) {
                    scheduleClick(menu.containerId, navSlot, now, cfg);
                } else if (navSlot == ExperimentNavigator.CLOSED_SIGNAL) {
                    // Click Hypixel's "Go Back" item instead of closing and reopening; fall back to close+reopen if none is found.
                    int goBackSlot = findGoBackSlot(menu);
                    if (goBackSlot >= 0) {
                        scheduleClick(menu.containerId, goBackSlot, now, cfg);
                    } else {
                        scheduleAction(ExperimentsFeature::closeAndReopen, now, cfg);
                    }
                } else if (navSlot == ExperimentNavigator.DONE_SIGNAL) {
                    // Done: instant (no jitter, like emergencyCancel) and leaves the open screen alone.
                    String doneReason = NAVIGATOR.takeDoneReason();
                    resetRunState();
                    // Chat message only, no overlay popup.
                    var player = Minecraft.getInstance().player;
                    if (player != null) {
                        player.sendSystemMessage(ModChat.line("Killer560's Mod",
                                ModChat.text("Experiment Table automation "), ModChat.good("finished"),
                                ModChat.text(": "), ModChat.value(String.valueOf(doneReason))));
                    }
                }
            }
        }
    }

    /** Turns a {@link GuardianPetSwapper} step into client actions, all through {@link #scheduleAction}/{@link #scheduleClick} so Random Delay applies. */
    private static void applyGuardianSwapAction(GuardianPetSwapper.Result swap, ChestMenu menu, long now, ExperimentsConfig cfg) {
        Minecraft client = Minecraft.getInstance();
        switch (swap.action()) {
            case CLOSE_TABLE -> scheduleAction(ExperimentsFeature::closeScreen, now, cfg);
            case RUN_PETS_COMMAND -> scheduleAction(() -> {
                if (client.player != null) {
                    client.player.connection.sendCommand("pets");
                }
            }, now, cfg);
            case CLICK_SLOT, NEXT_PAGE -> scheduleClick(menu.containerId, swap.slot(), now, cfg);
            case CLOSE_NOT_FOUND -> scheduleAction(() -> {
                closeScreen();
                ModOverlayMessage.show("§c[Killer560's Mod] No Guardian pet found!", 4000);
            }, now, cfg);
            case PETS_NEVER_OPENED -> scheduleAction(() -> {
                // Nothing to close: whatever is open now is not the Pets menu, and may be his.
                ModOverlayMessage.show("§c[Killer560's Mod] Pets menu never opened - continuing without the Guardian swap", 4000);
                armReopenAfterClaim(System.currentTimeMillis());
            }, now, cfg);
            case CLOSE_AND_REOPEN -> scheduleAction(ExperimentsFeature::closeAndReopen, now, cfg);
            case NONE -> {
            }
        }
    }

    private static void closeScreen() {
        Screen open = McCompat.screen(Minecraft.getInstance());
        if (open != null) {
            open.onClose();
        }
    }

    private static void closeAndReopen() {
        closeScreen();
        armReopenAfterClaim(System.currentTimeMillis());
    }

    /** Whether {@code title} is any screen of the table flow; anything else (Pets, Auction House...) is left alone. */
    private static boolean looksLikeExperimentationTableScreen(String title) {
        return title.equals("Experimentation Table")
                || title.equals("Bottles of Enchanting")
                || title.equals("Experiment Over")
                || title.contains("Chronomatron")
                || title.contains("Ultrasequencer")
                || title.startsWith("Superpairs");
    }

    /**
     * Claims a finished reward screen (mode NONE, so {@link #tryExitFinishedRound} never runs, and the navigator refuses once the run looks complete); checked every tick regardless of run state.
     */
    private static void tryClaimIfAvailable(ChestMenu menu, long now) {
        if (now - lastExitAttemptAtMs < 1000) {
            return;
        }
        int claimSlot = findClaimSlot(menu);
        if (claimSlot < 0) {
            return;
        }
        lastExitAttemptAtMs = now;
        scheduleClick(menu.containerId, claimSlot, now, ExperimentsConfig.getInstance());
        armReopenAfterClaim(now);
    }

    /**
     * Claiming Chronomatron/Ultrasequencer rewards closes the whole menu; schedule a right-click on the table about 1 s later.
     */
    private static void armReopenAfterClaim(long now) {
        pendingReopenAtMs = now + 1000;
    }

    /** Right-clicks the remembered table entity (a real interact packet). */
    private static void maybeReopenTable(Minecraft client, long now) {
        if (pendingReopenAtMs == 0 || now < pendingReopenAtMs) {
            return;
        }
        pendingReopenAtMs = 0;
        forgetEntityOnWorldChange(client);
        Entity entity = lastInteractedEntity;
        if (entity == null || !entity.isAlive() || client.player == null || client.gameMode == null) {
            LOGGER.warn("Wanted to reopen the table but no valid remembered entity to right-click");
            return;
        }
        // Range-check and aim at a point on the box: EntityHitResult(entity) puts the hit at the feet, which no eye ray produces, and a second is long enough to walk away.
        net.minecraft.world.phys.Vec3 eye = client.player.getEyePosition();
        net.minecraft.world.phys.AABB box = entity.getBoundingBox();
        if (com.killer560.hub.util.BlockHits.boxDistanceSq(eye, box) > com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH * com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH) {
            LOGGER.warn("Wanted to reopen the table but the remembered entity is out of reach now");
            return;
        }
        net.minecraft.world.phys.Vec3 centre = box.getCenter();
        net.minecraft.world.phys.Vec3 aim = box.clip(eye, eye.add(centre.subtract(eye).normalize().scale(
                eye.distanceTo(centre) + 1.0))).orElse(null);
        if (aim == null) {
            LOGGER.warn("Wanted to reopen the table but no ray from the eye reaches the entity's box");
            return;
        }
        // Behind him by now: turn the body first and click next tick (util/TurnFirst); a look-missing interact is GrimAC Hitboxes.
        if (!TURN.readyBox(client.player, box, aim, eye.distanceTo(aim) + 1.0)) {
            pendingReopenAtMs = now; // retried next tick
            return;
        }
        client.gameMode.interact(client.player, entity, new EntityHitResult(entity, aim),
                InteractionHand.MAIN_HAND);
    }

    private static boolean chainLengthAtOrOverMax(ExperimentSolver.Mode mode, ExperimentsConfig cfg) {
        if (cfg.getStopStrategy() == ExperimentStopStrategy.MAX_XP) {
            // MAX_XP: stop at Hypixel's real reward cap (20 numbers, 15 notes); more pays nothing.
            int cap = mode == ExperimentSolver.Mode.CHRONOMATRON ? CHRONOMATRON_REWARD_CAP
                    : mode == ExperimentSolver.Mode.ULTRASEQUENCER ? ULTRASEQUENCER_REWARD_CAP : Integer.MAX_VALUE;
            return SOLVER.currentChainLength() >= cap;
        }
        // MAX_CLICKS: only with real "Chain of N:"/"Series of N:" lore found; if never found this never backs out.
        return roundsAtOrOverMaxClicksThreshold(mode);
    }

    /** The lore-based max-clicks threshold, independent of the stop strategy (Solver Only's notice always uses it). Ultrasequencer needs one fewer round (Hypixel quirk); both compare as >= currentChainLength(). */
    private static boolean roundsAtOrOverMaxClicksThreshold(ExperimentSolver.Mode mode) {
        if (activeRoundsNeeded <= 0) {
            return false;
        }
        if (mode == ExperimentSolver.Mode.CHRONOMATRON) {
            // Stop when the server accepts round roundsNeeded's last click; the chain only reaches roundsNeeded + 1 a whole playback later (kept as the fallback).
            return SOLVER.chronomatronRoundsCompleted() >= activeRoundsNeeded
                    || SOLVER.currentChainLength() >= activeRoundsNeeded + 1;
        }
        return SOLVER.currentChainLength() >= activeRoundsNeeded;
    }

    /** Sends the once-per-round chat notice and ding when the max-clicks threshold is reached (Solver Only and armed Autonomous; Superpairs at 0 Remaining Clicks). Optional via {@link ExperimentsConfig#isNotifyMaxClicksReached()}. */
    private static void maybeNotifyMaxClicksReached(ExperimentSolver.Mode mode, ExperimentsConfig cfg) {
        if (mode == ExperimentSolver.Mode.SUPERPAIRS) {
            trackSuperpairsRemainingClicks();
        }
        if (!cfg.isNotifyMaxClicksReached() || maxClicksNotifiedThisRound) {
            return;
        }
        if (mode == ExperimentSolver.Mode.SUPERPAIRS) {
            // Superpairs' own click budget is the slot-4 "Remaining Clicks: N" item; fires only after a positive count was seen on this board.
            if (superpairsMaxRemainingClicksSeen > 0 && superpairsLastRemainingClicks == 0) {
                notifySuperpairsClicksUsedUp();
            }
            return;
        }
        if (mode != ExperimentSolver.Mode.CHRONOMATRON && mode != ExperimentSolver.Mode.ULTRASEQUENCER) {
            return;
        }
        if (!roundsAtOrOverMaxClicksThreshold(mode)) {
            return;
        }
        maxClicksNotifiedThisRound = true;
        var player = Minecraft.getInstance().player;
        if (player != null) {
            // Gold line (closest vanilla color to orange) plus a sound.
            player.sendSystemMessage(ModChat.line("Killer560's Mod",
                    ModChat.text("You've reached the max rounds needed for max clicks (round "),
                    ModChat.value(String.valueOf(activeRoundsNeeded)), ModChat.text(").")));
            // Three dings 220 ms apart through pendingActions are hard to miss.
            queueTripleDing();
        }
    }

    /** Three orb pings 220 ms apart, through the same pendingActions timer as the jittered clicks. */
    private static void queueTripleDing() {
        long now = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) {
            pendingActions.add(new PendingAction(
                    () -> Minecraft.getInstance().getSoundManager()
                            .play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f)),
                    now + i * 220L));
        }
    }

    /** Set once the finished Superpairs board has been sent its one Escape; cleared on leaving the board. */
    private static boolean superpairsEscapeSent = false;

    /** The board's clicks are used up: a positive "Remaining Clicks" was seen on it and it now reads 0. */
    private static boolean superpairsBoardFinished(ExperimentSolver.Mode mode) {
        return mode == ExperimentSolver.Mode.SUPERPAIRS && superpairsMaxRemainingClicksSeen > 0
                && superpairsLastRemainingClicks == 0;
    }

    /**
     * One Escape per finished Superpairs board (after the jittered delay so the last reveal lands); Hypixel then opens Superpairs Rewards and {@link #tryClaimIfAvailable} claims it. No clicks on a finished board.
     */
    private static void escapeFinishedSuperpairs(ContainerScreen screen, long now, ExperimentsConfig cfg) {
        if (superpairsEscapeSent) {
            return;
        }
        superpairsEscapeSent = true;
        LOGGER.info("Superpairs: clicks used up - pressing Escape once to reach the rewards");
        scheduleAction(() -> {
            if (McCompat.screen(Minecraft.getInstance()) == screen) {
                screen.onClose();
            }
        }, now, cfg);
    }

    /** Last "Remaining Clicks: N" read off the current Superpairs board, or -1 if none seen yet. */
    private static int superpairsLastRemainingClicks = -1;
    /** Highest remaining-clicks count seen on the current board (the budget, incl. "+N Clicks" powerups). */
    private static int superpairsMaxRemainingClicksSeen = -1;

    private static void trackSuperpairsRemainingClicks() {
        for (ExperimentSolver.Cell cell : lastCells) {
            if (cell.slot() != 4) continue;
            int remaining = ExperimentsProfitTracker.parseRemainingClicks(cell.name());
            if (remaining >= 0) {
                if (superpairsLastRemainingClicks >= 0 && remaining > superpairsLastRemainingClicks) {
                    superpairsMaxRemainingClicksSeen += remaining - superpairsLastRemainingClicks;
                }
                superpairsMaxRemainingClicksSeen = Math.max(superpairsMaxRemainingClicksSeen, remaining);
                superpairsLastRemainingClicks = remaining;
            }
            return;
        }
    }

    /** Superpairs counterpart of the max-clicks message: same toggle, latch, chat line and sound. */
    private static void notifySuperpairsClicksUsedUp() {
        maxClicksNotifiedThisRound = true;
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        player.sendSystemMessage(ModChat.line("Killer560's Mod",
                ModChat.text("You've used all your Superpairs clicks ("),
                ModChat.value(superpairsMaxRemainingClicksSeen + "/" + superpairsMaxRemainingClicksSeen),
                ModChat.text(").")));
        queueTripleDing();
    }

    /** Whether the player's own container input is swallowed: only with Autonomous on, Block Input on and the run armed (the Start button must stay clickable before). Used by ExperimentsInputBlockMixin, which targets only AbstractContainerScreen. */
    public static boolean shouldBlockInput() {
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        // Protects the automation's clicks, so armed is the whole condition.
        return cfg.isAutonomousMode() && cfg.isBlockInputEnabled() && armed;
    }

    /** Solver Only: swallows clicks except on the slot the solver says is correct (Shift overrides). A correct click is redirected through clickSlot (CLONE) so it never picks the pane up, and is always confirmed first so the tracker advances even with Shift. No timing lockout (a duplicate fails to match once the index advanced). Never applies to Superpairs (exploring covered tiles is its mechanic).
     *  @return true if the click should be BLOCKED (canceled). */
    public static boolean shouldBlockManualMisclick(MouseButtonEvent event) {
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        // His own clicks are followed whenever a run is not driving the board; protection only decides whether a wrong click is swallowed, a right one is always counted.
        if ((!cfg.isEnabled() && !cfg.isAutonomousMode()) || runDriving(cfg)) {
            return false;
        }
        boolean protect = cfg.isEnabled() && cfg.isClickProtectionEnabled();
        if (lastLoggedMode != ExperimentSolver.Mode.CHRONOMATRON && lastLoggedMode != ExperimentSolver.Mode.ULTRASEQUENCER) {
            return false;
        }
        if (!(McCompat.screen(Minecraft.getInstance()) instanceof ContainerScreen screen)) {
            return false;
        }
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        ChestMenu menu = screen.getMenu();
        int left = accessor.killer560smod$getLeftPos();
        int top = accessor.killer560smod$getTopPos();
        int slot = hitTestSlot(menu, left, top, event.x(), event.y());
        int containerSlotCount = menu.slots.size() - 36;
        if (slot < 0 || slot >= containerSlotCount) {
            return false;
        }
        // Re-snapshot at click time; lastCells can be up to 50 ms stale.
        boolean correct = lastLoggedMode == ExperimentSolver.Mode.CHRONOMATRON
                ? SOLVER.confirmManualChronomatronClick(slot, snapshot(menu))
                : SOLVER.confirmManualUltrasequencerClick(slot, snapshot(menu));
        if (correct) {
            manualClicksFollowed++;
        }
        if (!protect) {
            return false;
        }
        if (correct || event.hasShiftDown()) {
            // Cancel vanilla's handling and send the click ourselves: vanilla sends QUICK_MOVE when Shift is held, which Hypixel's menu ignores.
            clickSlot(menu.containerId, slot);
        }
        return true;
    }

    /** Blocks drag and release on Chronomatron/Ultrasequencer while click protection is active (a fast click can register as a drag and pick the pane up). Used by ExperimentsInputBlockMixin. */
    public static boolean shouldBlockManualDragOrRelease() {
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isClickProtectionEnabled() || runDriving(cfg)) {
            return false;
        }
        return lastLoggedMode == ExperimentSolver.Mode.CHRONOMATRON || lastLoggedMode == ExperimentSolver.Mode.ULTRASEQUENCER;
    }

    /** The slot index whose screen rectangle contains the point, or -1. */
    private static int hitTestSlot(ChestMenu menu, int left, int top, double mouseX, double mouseY) {
        for (Slot slot : menu.slots) {
            int x0 = left + slot.x;
            int y0 = top + slot.y;
            if (mouseX >= x0 && mouseX < x0 + SLOT_SIZE && mouseY >= y0 && mouseY < y0 + SLOT_SIZE) {
                return slot.index;
            }
        }
        return -1;
    }

    /** A run is clicking the board: Auto E-Table on and started. Otherwise the board is his and his clicks move the solver on (shouldBlockManualMisclick). */
    private static boolean runDriving(ExperimentsConfig cfg) {
        return cfg.isAutonomousMode() && armed;
    }

    /** Correct clicks of his own the solver followed (testkit: the resume path). */
    private static volatile int manualClicksFollowed = 0;

    public static int manualClicksFollowed() {
        return manualClicksFollowed;
    }

    /** The Chronomatron / Ultrasequencer step the solver expects next, -1 elsewhere (testkit). */
    public static int solverSequenceIndex() {
        return SOLVER.sequenceClickIndex();
    }

    private static void stopRun(String what) {
        resetRunState();
        lastStopReason = what;
        LOGGER.info("[Experiments] Auto E-Table stopped by {}", what);
        ModChat.send("Auto E-Table", ModChat.text("Stopped by "), ModChat.value(what));
    }

    /** What stopped the last run ("Escape", "the Emergency Cancel Key (K)"; testkit). */
    private static volatile String lastStopReason = "";

    public static String lastStopReason() {
        return lastStopReason;
    }

    /** Whether a run is armed (Start ETable pressed, not stopped or finished; testkit). */
    public static boolean isArmed() {
        return armed;
    }

    /** Shared by {@link #stopRun} and the natural DONE_SIGNAL stop: un-arms and resets to idle without touching the open screen. */
    private static void resetRunState() {
        if (puzzleClickInFlight) {
            // A click the solver had decided (and counted) but that never went out: give it back, so his own next click
            // - or the next run - is matched against the step that is really next on the board.
            SOLVER.rewindUnsentClick();
        }
        armed = false;
        NAVIGATOR.reset();
        GUARDIAN_SWAPPER.reset();
        pendingActions.clear();
        puzzleClickInFlight = false;
        pendingReopenAtMs = 0L;
    }

    /**
     * At the max chain length, back out: click the "Click to claim rewards!" item if present, else press Escape via onClose() (what notifies the server). Paced like navigation (1 s).
     */
    private static void tryExitFinishedRound(ContainerScreen screen, ChestMenu menu, long now) {
        if (now - lastExitAttemptAtMs < 1000) {
            return;
        }
        lastExitAttemptAtMs = now;
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        int claimSlot = findClaimSlot(menu);
        if (claimSlot >= 0) {
            scheduleClick(menu.containerId, claimSlot, now, cfg);
            armReopenAfterClaim(now);
            return;
        }
        scheduleAction(() -> {
            screen.onClose();
            armReopenAfterClaim(System.currentTimeMillis());
        }, now, cfg);
    }

    private static int findClaimSlot(ChestMenu menu) {
        // Same lesson as ExperimentNavigator's tier/stakes search: ChestMenu always appends the full
        // 36-slot player inventory after the container's own grid, so this must stay out of scope too.
        return findContainerSlot(menu, stack -> {
            ItemLore lore = stack.get(DataComponents.LORE);
            return lore != null && lore.lines().stream().anyMatch(line -> line.getString().toLowerCase(Locale.US).contains("claim"));
        });
    }

    /** The first non-empty container slot (player inventory excluded) whose stack passes {@code test}, or -1. */
    private static int findContainerSlot(ChestMenu menu, java.util.function.Predicate<ItemStack> test) {
        int containerSlotCount = menu.slots.size() - 36;
        for (Slot slot : menu.slots) {
            if (slot.index >= containerSlotCount) continue;
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) continue;
            if (test.test(stack)) {
                return slot.index;
            }
        }
        return -1;
    }

    /** The slot of Hypixel's "Go Back" item (lore "To Experimentation Table") in sub-menus, or -1. */
    private static int findGoBackSlot(ChestMenu menu) {
        return findContainerSlot(menu, stack -> stack.getHoverName().getString().toLowerCase(Locale.US).contains("go back"));
    }

    private static void logModeChangeIfAny(ExperimentSolver.Mode mode, String title) {
        if (mode != lastLoggedMode) {
            // Defense in depth with the mode gate in superpairsGhostIcon: clear stale icons on leaving Superpairs.
            if (lastLoggedMode == ExperimentSolver.Mode.SUPERPAIRS && mode != ExperimentSolver.Mode.SUPERPAIRS) {
                superpairsIconCache.clear();
                superpairsView = null;
                superpairsViewFor = null;
                // The board may jump to its reward screen with the 0 never rendered: last seen <= 1 then the reward screen counts as clicks used up.
                ExperimentsConfig cfg = ExperimentsConfig.getInstance();
                // Its own setting; it fires in both halves.
                if ((cfg.isEnabled() || cfg.isAutonomousMode()) && cfg.isNotifyMaxClicksReached()
                        && !maxClicksNotifiedThisRound
                        && superpairsMaxRemainingClicksSeen > 0
                        && superpairsLastRemainingClicks >= 0 && superpairsLastRemainingClicks <= 1
                        && (title.contains("Superpairs Rewards") || title.contains("Experiment Over")
                            || title.contains("Experiment over"))) {
                    superpairsLastRemainingClicks = 0;
                    notifySuperpairsClicksUsedUp();
                }
            }
            superpairsLastRemainingClicks = -1;
            superpairsMaxRemainingClicksSeen = -1;
            superpairsEscapeSent = false;
            lastLoggedMode = mode;
            maxClicksNotifiedThisRound = false;
            if (mode == ExperimentSolver.Mode.CHRONOMATRON || mode == ExperimentSolver.Mode.ULTRASEQUENCER) {
                // Prefer the per-tier-name lookup (the puzzle title's tier) over the single best-tier value; fall back only if nothing was scanned for it.
                int discovered = NAVIGATOR.getRoundsNeededForTitle(title);
                if (discovered <= 0) {
                    discovered = NAVIGATOR.takePendingRoundsNeeded();
                }
                activeRoundsNeeded = discovered;
            } else {
                activeRoundsNeeded = -1;
            }
        }
    }

    /**
     * Queues {@code action} after an optional random jitter (0..randomDelayMaxMs) on top of the fixed delay, for every client-visible action (clicks, closing, /pets). Bookkeeping like lastClickAtMs is updated at the call site; only the action is deferred.
     */
    private static void scheduleAction(Runnable action, long now, ExperimentsConfig cfg) {
        int maxJitter = cfg.getRandomDelayMaxMs();
        if (maxJitter <= 0) {
            action.run();
            return;
        }
        long fireAtMs = now + ThreadLocalRandom.current().nextInt(maxJitter + 1);
        pendingActions.add(new PendingAction(action, fireAtMs));
    }

    /** How long a decided click keeps retrying against {@link ActionGate} before giving up (see {@link #gateGatedClick}); covers the gate's worst settle window (1000 ms). */
    private static final long GATE_RETRY_BUDGET_MS = 1_200L;
    /** Retry cadence while waiting on the gate - one tick, the same floor the gate itself enforces. */
    private static final long GATE_RETRY_STEP_MS = 50L;

    private static void scheduleClick(int containerId, int slot, long now, ExperimentsConfig cfg) {
        // Captured at decide time to catch the screen changing before the click fires.
        Screen ownScreen = McCompat.screen(Minecraft.getInstance());
        scheduleAction(gateGatedClick(containerId, slot, ownScreen, now + GATE_RETRY_BUDGET_MS, false), now, cfg);
    }

    /** Sends a decided click through {@link ActionGate}, retrying the SAME click every tick up to {@link #GATE_RETRY_BUDGET_MS} while its screen is still focused. The solver counted the click when it decided it, so dropping it would skip a Chronomatron step or leave Superpairs' superpairsAwaitingConfirmSlot stuck; past the budget it still calls {@link ExperimentSolver#superpairsClickSent} so the confirm-timeout recovery frees the slot. */
    private static Runnable gateGatedClick(int containerId, int slot, Screen ownScreen, long giveUpAtMs, boolean puzzle) {
        return () -> {
            long sentAtMs = System.currentTimeMillis();
            // Never two automated clicks closer than Click Delay: every click passes here, so this backstops all pacing. The wait is added to the give-up budget.
            long earliest = lastClickSentAtMs + ExperimentsConfig.getInstance().getDelayMs();
            if (sentAtMs < earliest && McCompat.screen(Minecraft.getInstance()) == ownScreen) {
                pendingActions.add(new PendingAction(gateGatedClick(containerId, slot, ownScreen,
                        giveUpAtMs + (earliest - sentAtMs), puzzle), earliest));
                return;
            }
            // Superpairs' confirm-timeout clock must start at the real send time, not the decide time (no-op for other clicks).
            boolean denied = sentAtMs < earliest || !ActionGate.tryAct(ActionGate.Actor.EXPERIMENTS, ownScreen);
            if (denied) {
                if (McCompat.screen(Minecraft.getInstance()) == ownScreen && sentAtMs < giveUpAtMs) {
                    // Transient denial (spacing, settle window) on the right menu: the gate only delays, so retry the same click.
                    pendingActions.add(new PendingAction(
                            gateGatedClick(containerId, slot, ownScreen, giveUpAtMs, puzzle), sentAtMs + GATE_RETRY_STEP_MS));
                    return;
                }
                // The screen was replaced (clickSlot's containerId would be stale and the server drops it) or the gate stayed saturated: this click never fires; see this method's doc for superpairsClickSent.
                LOGGER.warn("Experiments click on slot {} abandoned - ActionGate never freed up within {}ms "
                        + "of it being decided (or its screen closed first)", slot, GATE_RETRY_BUDGET_MS);
            } else {
                clickSlot(containerId, slot);
                lastClickSentAtMs = sentAtMs;
            }
            if (puzzle) {
                puzzleClickInFlight = false;
                lastClickAtMs = sentAtMs;
            }
            SOLVER.superpairsClickSent(slot, sentAtMs);
        };
    }

    /** Fires scheduled actions whose time has come, on any screen. Collects them first and runs them after iterating: a retry re-adds itself and would throw ConcurrentModificationException mid-iteration. */
    private static void firePendingActions(long now) {
        if (pendingActions.isEmpty()) {
            return;
        }
        List<PendingAction> due = pendingActions.stream().filter(pending -> now >= pending.fireAtMs()).toList();
        pendingActions.removeIf(pending -> now >= pending.fireAtMs());
        due.forEach(pending -> pending.action().run());
    }

    private static boolean clickSlot(int containerId, int slot) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.gameMode == null) {
            LOGGER.warn("Wanted to click slot {} but player/gameMode was null", slot);
            return false;
        }
        client.gameMode.handleContainerInput(containerId, slot, 0, ContainerInput.CLONE, client.player);
        return true;
    }

    private static List<ExperimentSolver.Cell> snapshot(ChestMenu menu) {
        // The table's own slots only. ChestMenu appends the player's 36 inventory slots after them, and nothing the
        // solver reads lives there; reading each one's name and whole lore every tick was most of this method's cost.
        int containerSlotCount = menu.slots.size() - 36;
        List<ExperimentSolver.Cell> cells = new ArrayList<>(containerSlotCount);
        for (Slot slot : menu.slots) {
            if (slot.index >= containerSlotCount) continue;
            ItemStack stack = slot.getItem();
            boolean empty = stack == null || stack.isEmpty();
            cells.add(new ExperimentSolver.Cell(
                    slot.index,
                    empty ? "" : BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                    empty ? 0 : stack.getCount(),
                    !empty && stack.hasFoil(),
                    empty ? "" : stack.getHoverName().getString(),
                    empty,
                    empty ? "" : loreText(stack)));
        }
        return cells;
    }

    /** Snapshots the item of every visible Superpairs slot into {@link #superpairsIconCache}, so a re-covered slot can still render its icon; uses the solver's own reveal test. */
    private static void updateSuperpairsIconCache(ChestMenu menu, List<ExperimentSolver.Cell> cells) {
        for (ExperimentSolver.Cell cell : cells) {
            if (!ExperimentSolver.isRevealedPair(cell)) continue;
            // A ChestMenu's slot list is in index order, so the cell's slot is its position.
            if (cell.slot() < menu.slots.size()) {
                Slot slot = menu.slots.get(cell.slot());
                if (slot.index == cell.slot()) {
                    superpairsIconCache.put(cell.slot(), slot.getItem().copy());
                }
            }
        }
    }

    /** All lore lines joined with newlines, for keyword matching (the Powerup tile's text varies between instances). */
    private static String loreText(ItemStack stack) {
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) return "";
        return lore.lines().stream().map(line -> line.getString() + '\n').collect(java.util.stream.Collectors.joining());
    }

    private ExperimentsFeature() {
    }
}
