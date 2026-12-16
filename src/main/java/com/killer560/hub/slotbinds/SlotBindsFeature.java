package com.killer560.hub.slotbinds;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.inventorysearch.mixin.ContainerScreenPositionAccessor;
import com.killer560.hub.itemprotect.ItemProtect;
import com.killer560.hub.itemprotect.ItemProtectConfig;
import com.killer560.hub.itemprotect.ItemProtectFeature;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Slot Binds: links slots in the Inventory screen (E menu); shift-clicking one swaps it with its bound partner
 * using vanilla's SWAP container click ({@code handleContainerInput}). One end must be a hotbar slot (36-44).
 * <p>
 * Needs one read-only accessor mixin ({@link AbstractContainerScreenAccessor}) for the protected
 * {@code hoveredSlot}.
 * <p>
 * <b>Display:</b> every bound pair gets a border on both slots plus a connecting line, drawn from {@link #render}
 * and gated by {@link SlotBindsConfig#getOverlayMode()} (always, or only while hovering one of the pair). No HUD
 * popup. Hooks {@code ScreenEvents.afterExtract} like {@code ItemProtectFeature}, so the border lands on top of the item.
 * <p>
 * <b>Bind flow:</b> the bind key over a bound slot deletes its bind. Over an unbound slot it arms
 * {@code pendingSlot}, highlighted by {@link #render} with a line to the cursor; a second press over another slot
 * finalizes the pair, or cancels if that slot is not a legal partner or is the same slot. Left clicks are never
 * consumed by this flow.
 * <p>
 * <b>Hold and release:</b> the bind key press is a gesture decided when the key comes UP, from where the cursor is then:
 * <ul>
 *   <li><b>Dragged to another slot</b> (released over a different slot, cursor moved at least
 *   {@link #DRAG_MIN_PX}): the two slots are swapped with the same real SWAP click the shift-click bind uses,
 *   sent one tick later through {@link ActionGate.Actor#SLOT_BIND}. One end must be a hotbar slot, like a
 *   bind. Nothing is bound and Protect never toggles. Lock In Place items are refused.</li>
 *   <li><b>Released over the same slot</b> (or without a real drag): the single press exactly as before -
 *   deletes the bind if the slot is bound, otherwise arms it for a second press. Only the timing moved, from
 *   key-down to key-up.</li>
 *   <li><b>Shared with Protect Item</b> (both features on the same key, see {@link #ownsSharedKey}): a
 *   quick press - released within {@link #QUICK_PRESS_MS} with no drag - toggles protect on the item under
 *   the press. A press that dragged is a slot bind only. A slow hold with no drag does nothing.</li>
 * </ul>
 * <p>
 * <b>Many to one:</b> a slot may be in several binds ({@link SlotBindsConfig#pairs}); a shift-click
 * swaps with {@link SlotBindsConfig#partnerOf} (the partner it swapped with last, else its first bind), still one
 * SWAP click sent from the click itself. Setup: while the bind key is HELD, a left click selects a slot and every
 * further left click links or unlinks a slot with it ({@link SlotBindsConfig#setupClick}; the hotbar end stays
 * selected); every bind is drawn and a hint line shows while the key is held. A press used for setup clicks does
 * nothing on release. The Inventory Sorter screen edits the same binds.
 */
public final class SlotBindsFeature {

    /** Cursor travel, in GUI pixels, before a held bind key counts as a drag. Half of an 18-pixel slot pitch,
     *  so a hand tremor across a slot edge is not a move. */
    static final double DRAG_MIN_PX = 9.0;

    /** Shared with Protect Item: a press released sooner than this with no drag toggles protect. A constant, not a
     *  setting - the drag itself is what decides, so this only separates a tap from a slow hold. */
    static final long QUICK_PRESS_MS = 300L;

    /** Client ticks a finished drag may wait for {@link ActionGate} before it is dropped. */
    private static final int DRAG_MAX_WAIT_TICKS = 4;

    /** One held press of the bind key, from key-down to key-up. */
    private static final class Gesture {
        /** The slot under the cursor at key-down, or null when pressed over no slot. */
        final Slot startSlot;
        final double startX;
        final double startY;
        final long startMs;
        /** True when Protect Item uses this same key (decided at key-down). */
        final boolean sharedWithProtect;
        /** True once a left click made a setup pick during this press: the release then does nothing else. */
        boolean setup;

        Gesture(Slot startSlot, double startX, double startY, long startMs, boolean sharedWithProtect) {
            this.startSlot = startSlot;
            this.startX = startX;
            this.startY = startY;
            this.startMs = startMs;
            this.sharedWithProtect = sharedWithProtect;
        }
    }

    /** A decided drag, waiting for {@link ActionGate} to let its one SWAP click through. */
    private static final class QueuedDrag {
        final AbstractContainerScreen<?> screen;
        /** Container slot index passed to the SWAP click (the end that is not the hotbar one, or the start). */
        final int slot;
        /** Hotbar index 0-8 passed as the SWAP button. */
        final int hotbarButton;
        int ticksLeft = DRAG_MAX_WAIT_TICKS;

        QueuedDrag(AbstractContainerScreen<?> screen, int slot, int hotbarButton) {
            this.screen = screen;
            this.slot = slot;
            this.hotbarButton = hotbarButton;
        }
    }

    /** Only one drag can be waiting: a new release replaces it. Cleared when its screen is no longer open. */
    private static QueuedDrag queuedDrag;

    private SlotBindsFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(SlotBindsFeature::onScreenInit);
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SlotBindsFeature.drag",
                SlotBindsFeature::onStartTick));
    }

    /**
     * Whether the Slot Binds key and the Protect Item key are the same key and both features are live on this screen.
     * Then the key's gesture belongs to Slot Binds: Protect's own key press steps aside and {@link #resolve} calls
     * {@link ItemProtectFeature#toggleProtectFromSlot} on release when the press was quick. Off the inventory screen
     * Slot Binds is not active, so Protect keeps its press behavior there.
     */
    public static boolean ownsSharedKey(Screen screen, int key) {
        if (key == KeyUtil.NONE || !(screen instanceof InventoryScreen)) return false;
        SlotBindsConfig cfg = SlotBindsConfig.getInstance();
        ItemProtectConfig protect = ItemProtectConfig.getInstance();
        return cfg.isEnabled() && cfg.getBindKey() == key && protect.isProtectItemEnabled()
                && protect.getProtectKey() == key;
    }

    private static void onScreenInit(Minecraft client, Screen screen, int scaledWidth, int scaledHeight) {
        if (!SlotBindsConfig.getInstance().isEnabled() || !(screen instanceof InventoryScreen)) return;
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        // Slot picked while setting up a bind (-1 = none), fresh per screen open; render() reads it for the highlight/line.
        int[] pendingSlot = {-1};
        // The bind key press currently held down, if any.
        Gesture[] gesture = {null};
        // Last cursor position seen by render(); the key handlers get no mouse position.
        double[] mouse = {0, 0};

        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            SlotBindsConfig cfg = SlotBindsConfig.getInstance();
            Slot hovered = accessor.killer560smod$getHoveredSlot();

            if (gesture[0] != null && com.killer560.hub.compat.McInput.button(event) == 0
                    && cfg.getBindKey() != KeyUtil.codeForMouseButton(0)) {
                // Setup: the bind key is held, so a left click picks slots instead of moving items.
                gesture[0].setup = true;
                if (hovered != null) {
                    pendingSlot[0] = cfg.setupClick(pendingSlot[0], hovered.index);
                }
                return false;
            }
            if (hovered == null || !event.hasShiftDown() || hovered.index < 5 || hovered.index >= 45) return true;
            int bound = cfg.partnerOf(hovered.index);
            if (bound == -1) return true;
            int from;
            int to;
            if (hovered.index >= 36 && hovered.index < 45) {
                from = bound;
                to = hovered.index;
            } else if (bound >= 36 && bound < 45) {
                from = hovered.index;
                to = bound;
            } else {
                return true;
            }
            // This direct SWAP bypasses Lock In Place's slot-click hook, so refuse a locked item at either end here.
            Slot partner = findSlot((AbstractContainerScreen<?>) screen, bound);
            if (lockedInPlace(hovered.getItem()) || (partner != null && lockedInPlace(partner.getItem()))) {
                ModChat.send("Slot Binds", ModChat.bad("Lock In Place holds that item, so it stays where it is."));
                return false;
            }
            client.gameMode.handleContainerInput(
                    ((net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) screen)
                            .getMenu().containerId,
                    from, to % 36, ContainerInput.SWAP, client.player);
            cfg.noteSwap(hovered.index, bound);
            return false;
        });

        // The bind may be a key or a mouse button: one press/release path, fed by both.
        java.util.function.IntPredicate bindPress = code -> {
            SlotBindsConfig cfg = SlotBindsConfig.getInstance();
            if (cfg.getBindKey() == -1 || code != cfg.getBindKey()) return true;
            if (gesture[0] != null) {
                return false; // key repeat of the same press
            }
            Slot hovered = accessor.killer560smod$getHoveredSlot();
            Integer hoveredIndex = hovered == null ? null : hovered.index;
            if (pendingSlot[0] != -1) {
                // The second press places the other end on the hovered slot, decided on key-down.
                finishBind(cfg, pendingSlot, hoveredIndex);
                return false;
            }
            boolean shared = ownsSharedKey(screen, code);
            // Decided on key-up (see resolve).
            gesture[0] = new Gesture(hovered, mouse[0], mouse[1], System.currentTimeMillis(), shared);
            // Off a bindable slot the key still reaches the game.
            return !shared && (hovered == null || hovered.index < 5 || hovered.index >= 45);
        };
        java.util.function.IntPredicate bindRelease = code -> {
            SlotBindsConfig cfg = SlotBindsConfig.getInstance();
            if (gesture[0] == null || cfg.getBindKey() == -1 || code != cfg.getBindKey()) return true;
            Gesture held = gesture[0];
            gesture[0] = null;
            if (held.setup) {
                pendingSlot[0] = -1; // setup ends with the key; the binds were saved click by click
                return false;
            }
            Slot released = accessor.killer560smod$getHoveredSlot();
            resolve((AbstractContainerScreen<?>) screen, cfg, pendingSlot, held, released, mouse[0], mouse[1]);
            return false;
        };
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) ->
                bindPress.test(com.killer560.hub.compat.McInput.key(event)));
        ScreenKeyboardEvents.allowKeyRelease(screen).register((s, event) ->
                bindRelease.test(com.killer560.hub.compat.McInput.key(event)));
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) ->
                bindPress.test(KeyUtil.codeForMouseButton(com.killer560.hub.compat.McInput.button(event))));
        ScreenMouseEvents.allowMouseRelease(screen).register((s, event) ->
                bindRelease.test(KeyUtil.codeForMouseButton(com.killer560.hub.compat.McInput.button(event))));

        com.killer560.hub.gui.BelowTooltip.register(screen, (s, graphics, mouseX, mouseY, partialTick) -> {
            mouse[0] = mouseX;
            mouse[1] = mouseY;
            render((AbstractContainerScreen<?>) screen, graphics, mouseX, mouseY, pendingSlot[0], gesture[0]);
        });
    }

    /**
     * Decides a bind key press on key-up. A drag to another slot is a swap, never a protect toggle. Otherwise a
     * shared key's quick press toggles protect, and an unshared key does the single press it always did.
     */
    private static void resolve(AbstractContainerScreen<?> screen, SlotBindsConfig cfg, int[] pendingSlot,
                                Gesture held, Slot released, double x, double y) {
        long heldMs = System.currentTimeMillis() - held.startMs;
        double travel = Math.hypot(x - held.startX, y - held.startY);
        boolean dragged = released != null && held.startSlot != null
                && released.index != held.startSlot.index && travel >= DRAG_MIN_PX;
        if (dragged) {
            queueDrag(screen, held.startSlot, released);
            return;
        }
        if (held.sharedWithProtect) {
            if (held.startSlot != null && cfg.isBound(held.startSlot.index)) {
                pressBind(cfg, pendingSlot, held.startSlot.index); // first press on a bound slot only removes the bind
            } else if (heldMs < QUICK_PRESS_MS) {
                if (com.killer560.hub.modules.Modules.installed("itemprotect")) {
                    ItemProtectFeature.toggleProtectFromSlot(held.startSlot);
                }
            }
            return;
        }
        if (held.startSlot != null && held.startSlot.index >= 5 && held.startSlot.index < 45) {
            pressBind(cfg, pendingSlot, held.startSlot.index);
        }
    }

    /** The single press of the bind key over {@code index}: deletes the slot's binds if it is bound, otherwise arms it
     *  so the next press places the other end. */
    private static void pressBind(SlotBindsConfig cfg, int[] pendingSlot, int index) {
        if (cfg.isBound(index)) {
            cfg.removeBind(index);
            cfg.save();
            return;
        }
        pendingSlot[0] = index;
    }

    /**
     * Checks a hold-and-release drag and queues its one SWAP click. The swap is the same vanilla SWAP the shift-click
     * bind sends: the start item goes to the released slot, and whatever was there comes back to the start. One end
     * must be a hotbar slot (36-44), and both must be bindable inventory slots (5-44).
     */
    private static void queueDrag(AbstractContainerScreen<?> screen, Slot from, Slot to) {
        int a = from.index;
        int b = to.index;
        if (a < 5 || a >= 45 || b < 5 || b >= 45) {
            return; // crafting grid, output or offhand: not a slot a bind can use
        }
        boolean aHotbar = a >= 36 && a < 45;
        boolean bHotbar = b >= 36 && b < 45;
        if (!aHotbar && !bHotbar) {
            ModChat.send("Slot Binds", ModChat.bad("A drag needs one end on the hotbar."));
            return;
        }
        if (lockedInPlace(from.getItem()) || lockedInPlace(to.getItem())) {
            ModChat.send("Slot Binds", ModChat.bad("Lock In Place holds that item, so it stays where it is."));
            return;
        }
        int hotbarEnd = bHotbar ? b : a;
        int slot = bHotbar ? a : b;
        queuedDrag = new QueuedDrag(screen, slot, hotbarEnd - 36);
    }

    private static boolean lockedInPlace(ItemStack stack) {
        ItemProtectConfig protect = ItemProtectConfig.getInstance();
        return protect.isLockInPlace() && ItemProtect.isExplicitlyProtected(stack);
    }

    /** Sends a queued drag's SWAP click once {@link ActionGate} grants this tick. Dropped if the inventory closed. */
    private static void onStartTick(Minecraft client) {
        QueuedDrag drag = queuedDrag;
        if (drag == null) return;
        if (McCompat.screen(client) != drag.screen || client.gameMode == null || client.player == null
                || drag.ticksLeft-- <= 0) {
            queuedDrag = null;
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.SLOT_BIND, drag.screen)) {
            return; // another automated click owns this tick; try again next tick
        }
        queuedDrag = null;
        client.gameMode.handleContainerInput(drag.screen.getMenu().containerId, drag.slot, drag.hotbarButton,
                ContainerInput.SWAP, client.player);
    }

    /** Second press of the bind key while a bind is pending: binds the pending slot to {@code target} when
     *  the pair is legal ({@link SlotBindsConfig#legal}) and new, keeping the binds either slot already has;
     *  otherwise just cancels. Either way nothing is left pending. Public for the testkit (case 703). */
    public static boolean finishBind(SlotBindsConfig cfg, int[] pendingSlot, Integer target) {
        int first = pendingSlot[0];
        pendingSlot[0] = -1;
        if (first == -1 || target == null || !cfg.addBind(first, target)) return false;
        cfg.save();
        return true;
    }

    /** Draws a border around each bound slot plus a line to its partner, and a border plus a cursor-following line for
     *  the pending slot. While the bind key is held and the cursor moved past {@link #DRAG_MIN_PX}, the held slot gets
     *  the same cursor line. Runs every frame the inventory is open; a handful of pairs, so no caching. */
    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics,
                               double mouseX, double mouseY, int pendingSlot, Gesture held) {
        SlotBindsConfig cfg = SlotBindsConfig.getInstance();
        if (!cfg.isEnabled()) return;
        ContainerScreenPositionAccessor pos = (ContainerScreenPositionAccessor) screen;
        int leftPos = pos.killer560smod$getLeftPos();
        int topPos = pos.killer560smod$getTopPos();
        int color = cfg.drawnOverlayColor();

        if (pendingSlot != -1) {
            Slot slot = findSlot(screen, pendingSlot);
            if (slot != null) {
                int sx = leftPos + slot.x;
                int sy = topPos + slot.y;
                if (SlotHighlights.claim(SlotHighlights.Layer.SLOT_BINDS, slot)) {
                    mark(graphics, sx, sy, color);
                }
                drawLink(graphics, sx + 8, sy + 8, (int) mouseX, (int) mouseY, color);
            }
        }

        if (held != null && held.startSlot != null
                && Math.hypot(mouseX - held.startX, mouseY - held.startY) >= DRAG_MIN_PX) {
            int sx = leftPos + held.startSlot.x;
            int sy = topPos + held.startSlot.y;
            if (SlotHighlights.claim(SlotHighlights.Layer.SLOT_BINDS, held.startSlot)) {
                mark(graphics, sx, sy, color);
            }
            drawLink(graphics, sx + 8, sy + 8, (int) mouseX, (int) mouseY, color);
        }

        // While a bind is being set up every bind shows, also in On Hover mode, with one line saying what a click does.
        boolean setup = pendingSlot != -1
                || (held != null && (held.setup || System.currentTimeMillis() - held.startMs >= QUICK_PRESS_MS));
        if (setup) {
            String hint = pendingSlot == -1 ? "Slot Binds: click a slot to select it"
                    : "Slot Binds: click slots to link or unlink them";
            net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
            com.killer560.hub.gui.MenuStyle.text(graphics, hint, leftPos + (176 - font.width(hint)) / 2,
                    topPos - 11, com.killer560.hub.gui.MenuStyle.TXT);
        }
        boolean onHover = !setup && cfg.getOverlayMode() == SlotBindsConfig.OverlayMode.ON_HOVER;
        java.util.List<int[]> pairs = cfg.pairs();
        for (int i = 0; i < pairs.size(); i++) {
            int[] pair = pairs.get(i);
            Slot slotA = findSlot(screen, pair[0]);
            Slot slotB = findSlot(screen, pair[1]);
            if (slotA == null || slotB == null) continue;
            int ax = leftPos + slotA.x;
            int ay = topPos + slotA.y;
            int bx = leftPos + slotB.x;
            int by = topPos + slotB.y;

            if (onHover && !isHoveringSlot(mouseX, mouseY, ax, ay) && !isHoveringSlot(mouseX, mouseY, bx, by)) {
                continue;
            }

            if (SlotHighlights.claim(SlotHighlights.Layer.SLOT_BINDS, slotA)) {
                mark(graphics, ax, ay, color);
            }
            if (SlotHighlights.claim(SlotHighlights.Layer.SLOT_BINDS, slotB)) {
                mark(graphics, bx, by, color);
            }

            drawLink(graphics, ax + 8, ay + 8, bx + 8, by + 8, color);
        }
    }

    /** A slot highlight in the player's Highlight Style: a ring, a fill or both. */
    private static void mark(GuiGraphicsExtractor graphics, int x, int y, int color) {
        if (SlotStyles.outlines(SlotHighlights.Layer.SLOT_BINDS)) {
            graphics.outline(x - 1, y - 1, 18, 18, color);
        }
        if (SlotStyles.fills(SlotHighlights.Layer.SLOT_BINDS)) {
            SlotStyles.wash(graphics, x, y, color);
        }
    }

    private static Slot findSlot(AbstractContainerScreen<?> screen, int index) {
        for (Slot slot : screen.getMenu().slots) {
            if (slot.index == index) return slot;
        }
        return null;
    }

    private static boolean isHoveringSlot(double mouseX, double mouseY, int x, int y) {
        return mouseX >= x - 1 && mouseX < x + 17 && mouseY >= y - 1 && mouseY < y + 17;
    }

    /** A straight 2px line between two points (rotate the pose, fill a rectangle): a pair's link or the slot-to-cursor line. */
    public static void drawLink(GuiGraphicsExtractor graphics, int ax, int ay, int bx, int by, int color) {
        float dx = bx - ax;
        float dy = by - ay;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < 1f) return;
        float angle = (float) Math.atan2(dy, dx);
        graphics.pose().pushMatrix();
        graphics.pose().translate((float) ax, (float) ay);
        graphics.pose().rotate(angle);
        graphics.fill(0, -1, Math.round(length), 1, color);
        graphics.pose().popMatrix();
    }
}
