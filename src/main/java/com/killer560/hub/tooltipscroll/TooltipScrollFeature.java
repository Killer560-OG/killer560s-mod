package com.killer560.hub.tooltipscroll;

import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.world.item.ItemStack;

import java.lang.ref.WeakReference;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * "Scrollable Tooltips": the mouse wheel moves the whole rendered tooltip (box and lines together) so lines that fall
 * off the screen can be reached. A tooltip taller than the screen is scrolled ({@link #scrollPx}); one that fits is
 * nudged ({@link #nudgeOffset}). The mixin pushes, translates and pops inside a try/finally so a thrown exception
 * cannot corrupt later draws. Not behind {@code SkyblockGate}, see {@link TooltipScrollConfig}.
 * <ul>
 *   <li>{@code GuiGraphicsExtractor#tooltip} is the single place every tooltip is drawn; {@link #pixelOffsetFor}
 *       measures it there.</li>
 *   <li>{@code AbstractContainerScreen#extractTooltip} and {@code mouseScrolled} give hover tracking and the wheel.</li>
 * </ul>
 * {@link #renderHookSeen()} and {@link #scrollHookSeen()} are separate so the tab can say which half of the pipeline fired.
 */
public final class TooltipScrollFeature {

    /** Space the tooltip chrome needs outside the component list: background padding plus the positioners'
     *  screen-edge margin (MenuTooltipPositioner MARGIN = 5, private, so repeated here). */
    private static final int VERTICAL_CHROME = TooltipRenderUtil.PADDING_TOP + TooltipRenderUtil.PADDING_BOTTOM + 5 + 5;
    /** Gap kept between a scrolled tooltip's text and the screen edge: the background padding plus its 1 px border. */
    private static final int EDGE = TooltipRenderUtil.PADDING_TOP + 1;

    /** Pixels a too-tall tooltip has been moved UP from its start, where its first line sits at the top of the screen
     *  (vanilla puts such a tooltip's BOTTOM at the screen bottom). 0..{@link #maxScroll}. */
    private static int scrollPx;
    /** Overflow of the tooltip drawn last: at {@code maxScroll} its last line sits at the bottom of the screen. */
    private static int maxScroll;
    /** Whether the tooltip drawn last frame was taller than the screen: the wheel then line-scrolls it ({@link #scrollPx}),
     *  else nudges its position ({@link #nudgeOffset}). The wheel is consumed either way. */
    private static boolean scrollable;
    /** Tooltip drawn last frame was wider than the screen (Shift + wheel slides it sideways). */
    private static boolean wide;
    /** nanoTime of the last tooltip draw and a cheap signature of it: a tooltip not drawn for {@link #LIVE_NANOS}, or
     *  changed in shape, is new and starts un-scrolled, so no surface needs a hover hook. */
    private static long lastDrawn;
    private static int lastSig;
    private static final long LIVE_NANOS = 300_000_000L;
    /** The hovered stack the current {@link #scrollPx} belongs to; weak so it never pins an item in memory. */
    private static WeakReference<ItemStack> hovered = new WeakReference<>(null);

    /** Pixels the whole tooltip is nudged by when it does NOT overflow. Positive moves it UP the screen, the same sign
     *  as {@link #pixelOffsetFor}. Reset when the hovered item changes. */
    private static int nudgeOffset;
    /** Bound for {@link #nudgeOffset}, recomputed every render; the fallback covers a scroll before the first render. */
    private static int maxNudge = 200;
    /** Pixels one wheel notch moves the tooltip per {@link TooltipScrollConfig#getLinesPerScroll()}; about one text line. */
    private static final int NUDGE_PX_PER_LINE = 10;

    /** Set the first time the render mixin calls {@link #pixelOffsetFor}, even with the feature off. The mixin config is
     *  {@code required:false}, so a changed signature could silently disable it; the tab reads this to say so. Fires on
     *  ANY tooltip, hence separate from {@link #scrollHookSeen}. */
    private static volatile boolean renderHookSeen;
    /** Set the first time the container-screen mixin calls {@link #onMouseScrolled}, even with the feature off. */
    private static volatile boolean scrollHookSeen;

    public static boolean renderHookSeen() { return renderHookSeen; }

    public static boolean scrollHookSeen() { return scrollHookSeen; }

    private TooltipScrollFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("TooltipScrollFeature", client -> {
            // Hover tracking only runs in container screens; clear it on close so no stale offset leaks to the next tooltip.
            if (!(McCompat.screen(client) instanceof AbstractContainerScreen<?>)) {
                setHovered(null);
            }
        }));
    }


    /** The container screen the last tooltip was drawn on; a different one resets every scroll and nudge. */
    private static WeakReference<Object> lastScreen = new WeakReference<>(null);

    public static void onScreen(Object screen) {
        if (lastScreen.get() == screen) return;
        lastScreen = new WeakReference<>(screen);
        scrollPx = 0;
        maxScroll = 0;
        scrollable = false;
        nudgeOffset = 0;
        nudgeX = 0;
    }

    /** The container hover, by SLOT: Hypixel resends slots as new ItemStack objects, which would reset the scroll by
     *  identity. The same slot keeps its scroll; a changed tooltip is caught by the signature in {@link #pixelOffsetFor}. */
    public static void setHovered(Object slot, ItemStack stack) {
        if (slot != null && slot == hoveredSlot && stack != null) {
            hovered = new WeakReference<>(stack);
            return;
        }
        hoveredSlot = stack == null ? null : slot;
        setHovered(stack);
    }

    private static Object hoveredSlot;

    /** Called every frame with the stack under the cursor (null for none); a different stack resets the scroll. */
    public static void setHovered(ItemStack stack) {
        ItemStack previous = hovered.get();
        if (previous == stack) return;
        hovered = new WeakReference<>(stack);
        scrollPx = 0;
        maxScroll = 0;
        scrollable = false;
        nudgeOffset = 0;
    }


    /** nanoTime a shown item's chat hover was last drawn, and the hover last looked at. */
    private static long chatItemDrawn;
    private static net.minecraft.network.chat.Component chatText;
    private static boolean chatTextIsItem;

    /** Every frame a chat text hover is drawn. A shown item takes the wheel like a slot's tooltip; other hovers only
     *  when too tall for the screen. */
    public static void onChatHover(net.minecraft.network.chat.Component text) {
        if (text != chatText) {
            chatText = text;
            chatTextIsItem = text != null && com.killer560.hub.util.ChatItemText.isItem(text.getString());
        }
        if (chatTextIsItem) {
            chatItemDrawn = System.nanoTime();
        }
    }

    private static boolean chatItemShown() {
        return System.nanoTime() - chatItemDrawn < LIVE_NANOS;
    }

    /** @param nudgeAllowed false from the early MouseHandler hook: only an overflowing tooltip takes the wheel there
     *  (a fitting one is nudged by the late container hook, so Storage Overlay and the other wheel users keep it).
     *  @return true if the scroll was consumed, in which case the container screen must not also act on it. */
    public static boolean onMouseScrolled(double scrollY) {
        return scroll(scrollY, true);
    }

    /** The early MouseHandler hook: only an overflowing tooltip takes the wheel (see {@code nudgeAllowed}). */
    public static boolean onWheelEarly(double scrollY) {
        return scroll(scrollY, false);
    }

    private static boolean scroll(double scrollY, boolean nudgeAllowed) {
        scrollHookSeen = true;
        TooltipScrollConfig cfg = TooltipScrollConfig.getInstance();
        // Shift turns the wheel into a sideways move of the whole tooltip (wheel up = left) and never scrolls the lines.
        boolean live = System.nanoTime() - lastDrawn < LIVE_NANOS;
        boolean container = nudgeAllowed && hovered.get() != null || chatItemShown();
        if (cfg.isEnabled() && live && (container || wide || scrollable) && scrollY != 0.0 && shiftHeld()) {
            int direction = scrollY > 0 ? -1 : 1;
            if (cfg.isInvert()) {
                direction = -direction;
            }
            nudgeX = clamp(nudgeX + direction * cfg.getLinesPerScroll() * NUDGE_PX_PER_LINE, -maxNudgeX, maxNudgeX);
            return true;
        }
        // Not enabled or nothing hovered: hand the wheel back (hotbar, other scrollable lists, bundles).
        if (!cfg.isEnabled() || !live || scrollY == 0.0 || !(container || scrollable)) return false;

        // Wheel up moves the tooltip UP, tall or fitting alike; Invert flips both.
        int step = (scrollY > 0 ? 1 : -1) * (cfg.isInvert() ? -1 : 1) * cfg.getLinesPerScroll() * NUDGE_PX_PER_LINE;
        if (scrollable) {
            scrollPx = clamp(scrollPx + step, 0, maxScroll);
        } else {
            nudgeOffset = clamp(nudgeOffset + step, -maxNudge, maxNudge);
        }
        // Consumed even when clamped at an end, so the wheel cannot fall through to the container.
        return true;
    }

    /** Pixels the tooltip is moved sideways by Shift + wheel; clamped to the GUI width each render. */
    private static int nudgeX;
    private static int maxNudgeX = 40;

    private static boolean shiftHeld() {
        var window = Minecraft.getInstance().getWindow();
        return com.killer560.hub.util.KeyUtil.isKeyDown(window, com.killer560.hub.util.Keys.LEFT_SHIFT)
                || com.killer560.hub.util.KeyUtil.isKeyDown(window, com.killer560.hub.util.Keys.RIGHT_SHIFT);
    }

    /** The sideways move for this frame (0 = none), used by the render mixin. */
    public static int horizontalOffset() {
        // Only while the feature is on and a container slot is hovered, or nudgeX would shift every later tooltip.
        return nudgeX == 0 || (hovered.get() == null && !wide && !chatItemShown()) || !TooltipScrollConfig.getInstance().isEnabled() ? 0 : nudgeX;
    }


    /**
     * Pixels {@link com.killer560.hub.tooltipscroll.mixin.TooltipScrollGraphicsMixin} should translate the whole tooltip
     * up by (0 = leave it alone, no push/pop). {@code x}, {@code y} and {@code positioner} are vanilla's own arguments.
     */
    public static int pixelOffsetFor(GuiGraphicsExtractor graphics, Font font, List<ClientTooltipComponent> components,
                                     int x, int y, ClientTooltipPositioner positioner) {
        renderHookSeen = true;
        TooltipScrollConfig cfg = TooltipScrollConfig.getInstance();
        if (!cfg.isEnabled() || font == null || components == null || components.isEmpty()) {
            scrollable = false;
            maxScroll = 0;
            return 0;
        }

        int n = components.size();
        long now = System.nanoTime();
        int w = 0;
        int sum = 0;
        for (int i = 0; i < n; i++) {
            ClientTooltipComponent c = components.get(i);
            w = Math.max(w, c.getWidth(font));
            sum += c.getHeight(font);
        }
        int sig = n * 31 + sum + w * 7;
        if (now - lastDrawn >= LIVE_NANOS || sig != lastSig) {
            scrollPx = 0;
            nudgeOffset = 0;
            nudgeX = 0;
        }
        lastDrawn = now;
        lastSig = sig;
        int guiW = graphics.guiWidth();
        int guiH = graphics.guiHeight();
        wide = w + 24 > guiW;
        // Recomputed every render so a bound never comes from another screen's measurement.
        maxNudge = Math.max(40, guiH - VERTICAL_CHROME);
        maxNudgeX = Math.max(40, guiW);
        // Vanilla's tooltip(): the box height handed to the positioner is the sum of the heights (-2 for a lone line),
        // and the text runs 2 px further (the gap under the title).
        int boxH = n == 1 ? sum - 2 : sum;
        int drawnH = n == 1 ? sum : sum + 2;
        if (drawnH + 2 * EDGE <= guiH) {
            scrollable = false;
            maxScroll = 0;
            scrollPx = 0;
            nudgeOffset = clamp(nudgeOffset, -maxNudge, maxNudge);
            return nudgeOffset;
        }
        scrollable = true;
        nudgeOffset = 0;
        // Vanilla puts a too-tall tooltip's BOTTOM at the screen bottom. Only an overflowing tooltip gets here, so
        // asking the positioner (it allocates) costs nothing for ordinary ones.
        int top = positioner == null ? guiH - boxH - 3 : positioner.positionTooltip(guiW, guiH, x, y, w, boxH).y();
        int down = EDGE - top;                         // moves the first line to the top of the screen
        maxScroll = down - (guiH - EDGE - top - drawnH); // from there up until the last line sits at the bottom
        scrollPx = clamp(scrollPx, 0, maxScroll);
        return scrollPx - down;
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
