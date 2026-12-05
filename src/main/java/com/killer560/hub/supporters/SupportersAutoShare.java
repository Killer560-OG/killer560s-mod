package com.killer560.hub.supporters;

import com.killer560.hub.namechanger.NameChangerConfig;
import com.killer560.hub.namechanger.NameColor;
import com.killer560.hub.trail.RibbonTrailConfig;
import com.killer560.hub.trail.TrailSpec;
import net.minecraft.client.Minecraft;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Automatic "Share if Supporter": pushes the Cosmetics fields through {@link SupportersSelfService} when they changed
 * since the last successful push.
 * <p>
 * Throttled to {@link #MIN_PUSH_GAP_MS} on top of the relay's own 429; a skipped push is retried at the next tab
 * rebuild. A name failing {@link SupporterNameValidator} is never sent. The name carries the nearest legacy {@code &}
 * color (the fade's FROM color); a fade goes alongside as the relay's {@code colors} list.
 * <p>
 * The Ribbon Trail (never the squares Trail) goes as {@code trail} while sharing and the ribbon are on ({@link
 * #trailToShare}, {@link #shareCurrent}). Linked status is checked once at startup ({@link #tickStartupCheck}). With no
 * display name the push carries only the trail (or clears the entry); neither replaces a name staff set.
 */
public final class SupportersAutoShare {

    private static final long MIN_PUSH_GAP_MS = 4_000L;

    private static volatile String lastPushedKey;
    private static volatile long lastPushAtMs = -1L;
    private static volatile long requestSeq;
    /** True once this session pushed a non-empty entry for the account; only then may an empty push clear it. */
    private static volatile boolean sharedSomething;

    private SupportersAutoShare() {
    }

    /** The relay refuses scales outside 0.5-2.0 but the own-size slider goes to 0.05: clamp, or every push 400s. */
    public static double sharedScale(double scale) { return Double.isNaN(scale) ? 1.0 : Math.max(0.5, Math.min(2.0, scale)); }

    /**
     * @param plainName   the display name, plain text (no codes)
     * @param argb        the picked color (the fade's FROM color), or {@link NameColor#NONE}
     * @param whitelisted must already be confirmed by a fresh {@code GET /supporters/me}
     * @param colors      color per visible letter, or null; sent only with one entry per visible letter
     * @param animation   Wave/Pulse, or null; sent only with {@code colors}
     * @param trail       {@link #trailToShare}, or null; with no display name the entry goes up with an empty name
     * @param mob         {@link #mobToShare}, or null; with no name, trail or mob the entry is cleared
     * @param onError     called on the client thread with a short reason when a push was rejected; may be null
     */
    public static void maybeShare(boolean shareIfSupporter, boolean whitelisted, String plainName, int argb,
                                   int[] colors, com.killer560.hub.namechanger.NameAnimation.Spec animation,
                                   double scale, TrailSpec trail, String mob, Consumer<String> onError) {
        if (!shareIfSupporter || !whitelisted) return;
        scale = sharedScale(scale);

        String rawName = plainName == null || plainName.isEmpty() ? ""
                : (argb == NameColor.NONE ? "" : "&" + NameColor.codeFor(argb)) + plainName;
        if (colors != null && (rawName.isEmpty()
                || colors.length != NameColor.visibleLetters(SupportersFeature.colorize(rawName)))) {
            colors = null;
        }
        final int[] sendColors = colors;
        final com.killer560.hub.namechanger.NameAnimation.Spec sendAnimation = colors == null ? null : animation;
        final String sendMob = com.killer560.hub.mobskin.MobSkins.sanitize(mob);
        String key = rawName + "|" + scale + "|" + java.util.Arrays.toString(colors) + "|" + sendAnimation + "|" + trail
                + "|" + sendMob;
        if (key.equals(lastPushedKey)) return;
        boolean empty = rawName.isEmpty() && trail == null && sendMob == null;
        // A clear only takes back what this instance pushed: an instance with default cosmetics must never wipe another's.
        if (empty && !sharedSomething) return;
        long now = System.currentTimeMillis();
        if (lastPushAtMs > 0 && now - lastPushAtMs < MIN_PUSH_GAP_MS) {
            return; // too soon; the next rebuild retries
        }
        if (!rawName.isEmpty() && SupporterNameValidator.validate(rawName) != null) {
            return; // would 400; the tab's validation tells the player why
        }
        lastPushAtMs = now;
        lastPushedKey = key;
        long seq = ++requestSeq;
        sharedSomething = !empty;
        CompletableFuture<SupportersSelfService.SaveResult> future = empty
                ? SupportersSelfService.clear()
                : SupportersSelfService.save(rawName, scale, sendColors, sendAnimation, trail, sendMob);
        future.whenComplete((result, ignored) -> Minecraft.getInstance().execute(() -> {
            if (seq != requestSeq) {
                return; // superseded by a newer change
            }
            if (result.ok()) {
                SupportersFeature.refreshNow();
            } else {
                lastPushedKey = null; // let the next rebuild retry
                // A 429 is not shown to the player.
                if (onError != null && result.httpStatus() != 429) {
                    onError.accept(result.error() == null ? "share failed" : result.error());
                }
            }
        }));
    }

    /** Whether the relay last said this account is a linked supporter; nothing is shared before it says yes. */
    private static volatile boolean linked = false;

    public static boolean isLinked() { return linked; }

    public static void setLinked(boolean value) { linked = value; }

    private static final long FIRST_CHECK_DELAY_MS = 10_000L;
    private static final long RETRY_BASE_MS = 30_000L;
    private static final long RETRY_MAX_MS = 15 * 60_000L;
    private static volatile boolean startupDone = false;
    private static volatile boolean startupInFlight = false;
    private static volatile long nextStartupCheckAtMs = -1L;
    private static volatile int startupFailures = 0;
    private static volatile String startupState = "waiting";

    /**
     * Every client tick: once, {@link #FIRST_CHECK_DELAY_MS} after start, asks the relay without blocking whether this
     * account is a linked supporter. A failure retries after 30 s, doubling to 15 minutes; an answer ends it.
     */
    public static void tickStartupCheck() {
        if (startupDone || startupInFlight) return;
        long now = System.currentTimeMillis();
        if (nextStartupCheckAtMs < 0) {
            nextStartupCheckAtMs = now + FIRST_CHECK_DELAY_MS;
            return;
        }
        if (now < nextStartupCheckAtMs) return;
        startupInFlight = true;
        long seq = requestSeq;
        SupportersSelfService.fetchMe().whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
            if (seq != requestSeq) {
                startupInFlight = false; // account swapped meanwhile: ask again
                return;
            }
            onStartupMe(result);
        }));
    }

    /** The startup check's answer, on the client thread; public for the testkit. */
    public static void onStartupMe(SupportersSelfService.MeResult result) {
        startupInFlight = false;
        if (result != null && result.ok()) {
            startupDone = true;
            linked = result.whitelisted();
            startupState = linked ? "linked" : "not linked";
            if (linked) {
                shareCurrent(null);
            }
            return;
        }
        startupFailures++;
        long delay = Math.min(RETRY_MAX_MS, RETRY_BASE_MS << Math.min(10, startupFailures - 1));
        nextStartupCheckAtMs = System.currentTimeMillis() + delay;
        startupState = "retry in " + delay / 1000 + " s after " + startupFailures + " failure(s)"
                + (result == null || result.error() == null ? "" : ": " + result.error());
    }

    /** "waiting", "linked", "not linked" or "retry in N s after K failure(s): reason" - for the testkit. */
    public static String startupCheckState() { return startupState; }

    /** The shared name: text without the color (sent separately), prefixed {@code &l} when Bold Name is on. */
    public static String sharedPlainName() {
        NameChangerConfig nc = NameChangerConfig.getInstance();
        String text = NameColor.migrate(nc.getOwnDisplayName()).text();
        return nc.isOwnBold() && !text.isEmpty() ? "&l" + text : text;
    }

    /** The account switcher swapped accounts: nothing about the old one carries over; the startup check reruns. */
    public static void accountChanged() {
        requestSeq++;
        linked = false;
        sharedSomething = false;
        lastPushedKey = null;
        lastPushAtMs = -1L;
        startupDone = false;
        startupFailures = 0;
        nextStartupCheckAtMs = -1L;
        startupState = "waiting";
    }

    /** Reset Cosmetics was pressed: the next push may clear the shared entry even if nothing was shared this session. */
    public static void clearOnNextShare() {
        sharedSomething = true;
        lastPushedKey = null;
    }

    /** The list has no entry for self although this session shared one (cleared elsewhere): forget the last push. */
    static void selfMissing() {
        if (linked && sharedSomething) {
            lastPushedKey = null;
        }
    }

    /** The Ribbon Trail while Share Trail and the ribbon are on, else null. The squares Trail is never shared. */
    public static TrailSpec trailToShare() {
        if (!SupportersConfig.getInstance().isShareTrail() || !RibbonTrailConfig.getInstance().isEnabledRaw()) return null;
        return TrailSpec.fromConfig(RibbonTrailConfig.getInstance());
    }

    /** One line on why the trail is not shared, or null; shown beside the Share Trail switch. */
    public static String trailShareBlocker() {
        if (!linked) return "Only supporters can share a trail.";
        if (!SupportersConfig.getInstance().isShareIfSupporter()) return "Turn on Share if Supporter to share your trail.";
        return null;
    }

    /** The Play as Mob choice as shared, or null for the normal player. */
    public static String mobToShare() {
        String id = com.killer560.hub.mobskin.MobSkins.sanitize(SupportersConfig.getInstance().getActiveOwnMob());
        // The relay only knows the mob list, so pets stay local.
        return com.killer560.hub.mobskin.MobSkins.isPet(id) ? null : id;
    }

    /** Pushes the current settings; no-op unless linked, sharing is on and something changed. */
    public static void shareCurrent(Consumer<String> onError) {
        SupportersConfig cfg = SupportersConfig.getInstance();
        NameChangerConfig nc = NameChangerConfig.getInstance();
        maybeShare(cfg.isShareIfSupporter(), linked, sharedPlainName(), nc.getOwnColor(),
                com.killer560.hub.namechanger.NameChangerFeature.ownShareColours(),
                com.killer560.hub.namechanger.NameChangerFeature.ownShareAnimation(), cfg.getOwnScale(),
                trailToShare(), mobToShare(), onError);
    }
}
