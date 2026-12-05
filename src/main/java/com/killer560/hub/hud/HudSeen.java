package com.killer560.hub.hud;

import java.util.HashMap;
import java.util.Map;

/**
 * "When did this HUD element last actually draw?": the source of truth the HUD position editor uses to decide what may
 * be dragged (any HUD on screen in the last 10 s, plus its own enabled toggle).
 * <p>
 * Every element stamps itself from inside its own real render path, past all of its gates, rather than the editor
 * evaluating a second "should this be visible?" predicate that would drift from the render path. The element is
 * asked directly only for {@link HudElement#isEnabledInSettings()}.
 * <p>
 * Opening the editor is NOT a draw: {@link #markDrawn} ignores stamps while {@link HudEditorScreen} is open, because
 * the editor renders each listed element for its preview and that must not keep it listed.
 */
public final class HudSeen {

    /**
     * How long after an element last drew it stays editable in the HUD position editor.
     */
    public static final long GRACE_MS = 10_000L;

    /** id -> a one-element long array holding the last draw's {@code System.currentTimeMillis()}; a mutable slot so
     *  {@link #markDrawn} (once per drawing element per frame) does not re-box a Long. */
    private static final Map<String, long[]> LAST_DRAWN = new HashMap<>();

    /** See {@link #markHudFrame}. */
    private static long lastLiveFrameMs = 0L;

    private HudSeen() {
    }

    /**
     * Called once per frame from {@link HudInGameRenderer}, past its own gates: the HUD is live, so the grace clock runs.
     * It is separate from wall time because no HUD draws while a settings screen is open, which would empty the editor.
     */
    public static void markHudFrame() {
        lastLiveFrameMs = System.currentTimeMillis();
    }

    /** The moment the HUD was last live, which the editor measures its grace window from (now if it never drew). */
    public static long lastLiveFrameMs() {
        return lastLiveFrameMs == 0L ? System.currentTimeMillis() : lastLiveFrameMs;
    }

    /**
     * Called by an element from inside its own draw path once it has committed to putting pixels on screen (past its
     * enabled check, gates and "nothing to show" early-outs); stamping earlier would make an empty element look seen.
     */
    public static void markDrawn(String id) {
        if (id == null || HudVisibility.editorOpen()) {
            return;
        }
        long[] slot = LAST_DRAWN.get(id);
        if (slot == null) {
            slot = new long[1];
            LAST_DRAWN.put(id, slot);
        }
        slot[0] = System.currentTimeMillis();
    }

    /** Milliseconds since the element last drew, or {@link Long#MAX_VALUE} if it never has. */
    public static long msSince(String id, long asOfMs) {
        long[] slot = LAST_DRAWN.get(id);
        return slot == null ? Long.MAX_VALUE : asOfMs - slot[0];
    }

    /** Whether the element had drawn within {@link #GRACE_MS} of {@code asOfMs}. The editor passes the moment it was
     *  opened, since nothing draws while it is up. */
    public static boolean drawnWithinGrace(String id, long asOfMs) {
        return msSince(id, asOfMs) <= GRACE_MS;
    }

    /** Live version of {@link #drawnWithinGrace} for callers outside the editor (the clamp memo in {@link HudElementRegistry}). */
    public static boolean drawnRecently(String id) {
        return drawnWithinGrace(id, System.currentTimeMillis());
    }

    /** Drops an element's stamp (paired with {@link HudElementRegistry#unregister}) so a reused id cannot inherit it. */
    public static void forget(String id) {
        LAST_DRAWN.remove(id);
    }
}
