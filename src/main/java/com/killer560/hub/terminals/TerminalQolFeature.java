package com.killer560.hub.terminals;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ChatObserver;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;

/**
 * Terminal QoL pack for F7/M7 P3: five small features that work with the Terminal Solver on or off, all legit.
 * <ul>
 * <li><b>Terminal Protection</b>: swallows the FIRST click within a threshold (100-700 ms) of the terminal opening, so a
 *     queued ghost click cannot hit a slot you never meant; Subtract Ping is a toggle. One-shot per terminal.
 * <li><b>Drop Key</b>: re-binds the vanilla Drop key while a terminal is open so Q cannot throw an item; see
 *     {@link #restoreDropKeyAfterCrash()}.
 * <li><b>Melody Keys</b>: number keys 1-4 click Melody's row buttons ({@link TerminalLayouts#melodyButtonSlots}). One click
 *     per keypress, the same class as Slot Binds, so it is legit.
 * <li><b>Terminal GUI Scale</b>: a separate GUI scale while a terminal is open, and one for Melody. 0 = leave Minecraft's alone.
 * <li><b>Hide Completion</b>: hides the "Player activated a terminal! (3/7)" title, and optionally the chat line (a separate
 *     toggle, see {@link #shouldHideCompletionChat}).
 * </ul>
 * Ships entirely OFF, see {@link TerminalQolConfig}.
 */
public final class TerminalQolFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-terminalqol");

    /** Allows the optional trailing group {@code DeviceTimesFeature}/{@code TerminalTimersFeature} use, for lines with split times appended. */
    private static final Pattern COMPLETION_REGEX = Pattern.compile(
            "^(\\w{1,16}) (?:activated a (?:terminal|lever)|completed a device)! \\(\\d+/\\d+\\)(?:\\s.*)?$");

    private static final int[] MELODY_KEYS = {com.killer560.hub.util.Keys.NUM_1, com.killer560.hub.util.Keys.NUM_2, com.killer560.hub.util.Keys.NUM_3, com.killer560.hub.util.Keys.NUM_4};
    private static final int[] MELODY_NUMPAD_KEYS =
            {com.killer560.hub.util.Keys.KP_1, com.killer560.hub.util.Keys.KP_2, com.killer560.hub.util.Keys.KP_3, com.killer560.hub.util.Keys.KP_4};

    // Live terminal tracking, independent of TerminalSolverFeature (which tracks only while it is on).
    private static TerminalType currentType;
    private static int currentScreenIdentity;
    private static long terminalOpenedAtMs = -1L;

    private static boolean dropKeySwapped = false;
    /** The real Drop key's name while swapped (the config's copy survives a crash; this one a profile load). */
    private static String realDropKeyName = "";

    private static boolean guiScaleApplied = false;

    private static boolean registered = false;

    private TerminalQolFeature() {
    }

    public static void register() {
        if (registered) return;
        registered = true;
        com.killer560.hub.util.PingTracker.register();
        com.killer560.hub.util.PingTracker.addDemand(() -> {
            TerminalQolConfig cfg = TerminalQolConfig.getInstance();
            return cfg.isProtectionEnabled() && cfg.isProtectionSubtractPing();
        });
        restoreDropKeyAfterCrash();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("TerminalQolFeature", client -> tick()));
    }


    /** Recomputes which terminal is open. Called from the tick and the head of every input hook: a click can land before the
     *  first tick after the screen opened, and Protection must not see a stale open time. */
    private static void syncScreen() {
        Screen screen = McCompat.screen(Minecraft.getInstance());
        if (!(screen instanceof AbstractContainerScreen<?> container)) {
            currentType = null;
            currentScreenIdentity = 0;
            terminalOpenedAtMs = -1L;
            return;
        }
        // A screen's title is fixed when it opens: match it once, not every tick and input.
        net.minecraft.network.chat.Component title = container.getTitle();
        TerminalType type;
        if (title == memoTitle) {
            type = memoType;
        } else {
            type = TerminalType.match(title.getString());
            memoTitle = title;
            memoType = type;
        }
        if (type == null) {
            currentType = null;
            currentScreenIdentity = 0;
            terminalOpenedAtMs = -1L;
            return;
        }
        int identity = System.identityHashCode(screen);
        if (type != currentType || identity != currentScreenIdentity) {
            currentType = type;
            currentScreenIdentity = identity;
            terminalOpenedAtMs = System.currentTimeMillis();
        }
    }

    private static net.minecraft.network.chat.Component memoTitle;
    private static TerminalType memoType;


    /** True when this click landed too soon after the terminal opened and must be swallowed (plays a note-block "nope").
     *  Disarms afterward, so only the first too-early click of a terminal is eaten. */
    public static boolean shouldSwallowClick() {
        syncScreen();
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        if (!cfg.isProtectionEnabled() || currentType == null || terminalOpenedAtMs < 0) return false;
        long threshold = cfg.getProtectionThresholdMs();
        if (cfg.isProtectionSubtractPing()) {
            threshold -= ping();
        }
        if (threshold <= 0) return false;
        long elapsed = System.currentTimeMillis() - terminalOpenedAtMs;
        if (elapsed > threshold) return false;
        terminalOpenedAtMs = -1L;
        playBlockedSound();
        return true;
    }

    /** Non-consuming twin of {@link #shouldSwallowClick()}, for features that send a click on the player's behalf
     *  ({@link HoverTerminalFeature}).
     *  @return true while the open terminal is inside Protection's opening window. A synthetic click is not SENT then,
     *  since swallowing it would spend the one-shot and leave the player's real first click unprotected. */
    public static boolean withinProtectionWindow() {
        syncScreen();
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        if (!cfg.isProtectionEnabled() || currentType == null || terminalOpenedAtMs < 0) return false;
        long threshold = cfg.getProtectionThresholdMs();
        if (cfg.isProtectionSubtractPing()) {
            threshold -= ping();
        }
        return threshold > 0 && System.currentTimeMillis() - terminalOpenedAtMs <= threshold;
    }

    /** The measured round trip ({@link com.killer560.hub.util.PingTracker#automationMs}); 0 when not connected. */
    private static int ping() {
        Minecraft client = Minecraft.getInstance();
        return client.getConnection() == null || client.player == null ? 0 : com.killer560.hub.util.PingTracker.automationMs();
    }

    private static void playBlockedSound() {
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) {
            client.level.playPlayerSound(SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.MASTER, 1f, 0.5f);
        }
    }


    /** 1-4 (and the numpad) click Melody's row buttons.
     *  @return true when the key was consumed, so the mixin cancels it (else vanilla would swap an item into the slot). */
    public static boolean handleMelodyKey(AbstractContainerScreen<?> screen, int keyCode) {
        syncScreen();
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        if (!cfg.isMelodyKeysEnabled() || currentType != TerminalType.MELODY || screen == null) return false;
        int row = -1;
        for (int i = 0; i < MELODY_KEYS.length; i++) {
            if (keyCode == MELODY_KEYS[i] || keyCode == MELODY_NUMPAD_KEYS[i]) {
                row = i;
                break;
            }
        }
        if (row < 0) return false;
        // Key N is the N-th button actually on the board.
        List<ItemStack> all = screen.getMenu().getItems();
        List<ItemStack> grid = all.subList(0, Math.max(0, all.size() - 36));
        int[] buttons = TerminalLayouts.melodyButtonSlots(grid);
        if (row >= buttons.length) {
            return true;
        }
        int slotIndex = buttons[row];
        List<Slot> slots = screen.getMenu().slots;
        if (slotIndex >= slots.size()) {
            LOGGER.warn("[TerminalQol] Melody key {} ignored: slot {} out of range (menu has {} slots)",
                    row + 1, slotIndex, slots.size());
            return false;
        }
        Slot slot = slots.get(slotIndex);
        // The real click path Custom GUI / Auto Terminals use. CLONE like every other terminal click: PICKUP would
        // predict lifting the item and leave a ghost item on the cursor.
        TerminalSolverFeature.invokeSlotClicked(screen, slot, 0, ContainerInput.CLONE);
        // Consumed either way: falling through would swap an item into the terminal slot.
        return true;
    }


    /** True for a "Player activated a terminal! (3/7)" style title or subtitle to suppress; with "Only Others" on, your own still shows. */
    public static boolean shouldHideCompletionTitle(Component text) {
        return TerminalQolConfig.getInstance().isHideCompletionTitles() && matchesHiddenCompletion(text);
    }

    /** The chat half of Hide Completion, a separate toggle because Terminal Timers rewrites these lines to append splits.
     *  Timer parsing is unaffected: see {@code TerminalQolChatMixin} for how the line reaches {@code ChatObserver} first. */
    public static boolean shouldHideCompletionChat(Component text) {
        return TerminalQolConfig.getInstance().isHideCompletionChat() && matchesHiddenCompletion(text);
    }

    private static boolean matchesHiddenCompletion(Component text) {
        if (text == null) return false;
        String plain = ChatObserver.strip(text);
        var match = COMPLETION_REGEX.matcher(plain);
        if (!match.matches()) return false;
        if (!TerminalQolConfig.getInstance().isHideCompletionOnlyOthers()) return true;
        Minecraft client = Minecraft.getInstance();
        return client.player == null || !match.group(1).equals(client.player.getName().getString());
    }

    private static void tick() {
        syncScreen();
        tickDropKey();
        tickGuiScale();
    }


    /** The real Drop key's name is written to the config on the swap and cleared on the restore, so
     *  {@link #restoreDropKeyAfterCrash()} can undo it on the next launch; otherwise a crash with a terminal open would
     *  make the rebind permanent (options.txt is saved on shutdown). */
    private static void tickDropKey() {
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (client.options == null) return;
        boolean wanted = cfg.isDropKeyEnabled() && currentType != null;
        if (wanted && !dropKeySwapped) {
            String realKey = client.options.keyDrop.saveString();
            realDropKeyName = realKey;
            cfg.setSavedDropKeyName(realKey);
            cfg.save();
            client.options.keyDrop.setKey(keyFor(cfg.getDropKeyCode()));
            dropKeySwapped = true;
        } else if (!wanted && dropKeySwapped) {
            restoreDropKey(client, cfg);
        }
    }

    private static void restoreDropKey(Minecraft client, TerminalQolConfig cfg) {
        // The config's copy is empty if a profile was applied mid-swap; the field kept at swap time still knows the key.
        String saved = cfg.getSavedDropKeyName();
        if (saved.isEmpty()) {
            saved = realDropKeyName;
        }
        if (!saved.isEmpty() && client.options != null) {
            client.options.keyDrop.setKey(InputConstants.getKey(saved));
        }
        realDropKeyName = "";
        cfg.setSavedDropKeyName("");
        cfg.save();
        dropKeySwapped = false;
    }

    /** Called once from {@link #register()}: a real Drop key still in the config means the last session ended mid-swap. */
    private static void restoreDropKeyAfterCrash() {
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        String saved = cfg.getSavedDropKeyName();
        if (saved.isEmpty()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.options != null) {
            client.options.keyDrop.setKey(InputConstants.getKey(saved));
            LOGGER.warn("[TerminalQol] Drop key was still swapped out from a previous session - restored to {}", saved);
        }
        cfg.setSavedDropKeyName("");
        cfg.save();
    }

    private static InputConstants.Key keyFor(int glfwKeyCode) {
        // A mouse-button drop key (KeyUtil's negative code) is handled by #handleMouseDrop: vanilla drops only on a KEY press,
        // so the vanilla Drop key is parked on nothing.
        return glfwKeyCode < 0 ? InputConstants.UNKNOWN : com.killer560.hub.compat.McInput.storedKeyInput(glfwKeyCode);
    }

    /** A mouse button bound as the terminal drop key: one THROW click on the slot under the cursor, the packet Q sends.
     *  With Custom GUI up hoveredSlot is null, so it goes through the panel's click redirect as a left click.
     *  @return whether the press was used (the caller cancels vanilla's handling). */
    public static boolean handleMouseDrop(AbstractContainerScreen<?> screen, int storedButton, double mouseX, double mouseY) {
        syncScreen();
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        int code = cfg.getDropKeyCode();
        if (!cfg.isDropKeyEnabled() || currentType == null || !com.killer560.hub.util.KeyUtil.isMouseCode(code)
                || com.killer560.hub.util.KeyUtil.mouseButton(code) != storedButton) {
            return false;
        }
        mouseDrops++;
        if (TerminalSolverFeature.isCustomGuiActive()) {
            TerminalSolverFeature.handleCustomGuiClick(screen, mouseX, mouseY, 0);
            return true;
        }
        Slot hovered = ((com.killer560.hub.slotbinds.mixin.AbstractContainerScreenAccessor) screen).killer560smod$getHoveredSlot();
        if (hovered != null) {
            TerminalSolverFeature.invokeSlotClicked(screen, hovered, 0, ContainerInput.THROW);
        }
        return true;
    }

    /** Mouse drop-key presses handled since launch (testkit 1101-menu-term-mousedrop). */
    static int mouseDrops;


    /** Sets the window's real GUI scale once on open and back on close, so the mouse handler maps clicks with no overrides.
     *  Re-applied when it does not match: {@code Minecraft.resizeDisplay} recomputes it on a window resize. */
    private static void tickGuiScale() {
        TerminalQolConfig cfg = TerminalQolConfig.getInstance();
        int wanted = currentType == null ? 0
                : currentType == TerminalType.MELODY ? cfg.getMelodyGuiScale() : cfg.getTerminalGuiScale();
        guiScaleApplied = com.killer560.hub.util.GuiScaleOverride.tick(wanted, guiScaleApplied);
    }
}
