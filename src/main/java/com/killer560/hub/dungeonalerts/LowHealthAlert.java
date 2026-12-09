package com.killer560.hub.dungeonalerts;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.scoreboard.ScoreboardData;
import com.killer560.hub.scoreboard.ScoreboardPattern;
import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * Teammate Low Health Alert: the dungeon sidebar lists every teammate as {@code [H] Name 1,234❤}, and Hypixel colors the number
 * red when low. A title and a sound fire once each time a teammate's number turns red (again only after it left red), by
 * default only while you play Healer; yellow ("getting low", a higher sound) alerts too with Alert At Yellow Health. The line
 * is matched whole with {@link ScoreboardPattern#TEAMMATES} and read the tick after the team update arrives (and once a second).
 */
public final class LowHealthAlert {

    private static final Map<String, Integer> wasTier = new HashMap<>();
    /** Set by the team-packet hook (the sidebar lines are team prefix/suffix), and once a second as a safety net. */
    private static volatile boolean dirty = true;
    private static int sinceRead = 0;
    private static int alertsFired = 0;
    private static int alertSounds = 0;
    private static String lastAlertTitle = null;

    private LowHealthAlert() {
    }

    static void tick(Minecraft client) {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        if (client.player == null || !DungeonState.isInDungeon() || !com.killer560.hub.util.SkyblockGate.allows()) {
            wasTier.clear();
            dirty = true;
            clearSelf();
            return;
        }
        if (!cfg.isLowHealthEnabled()) {
            // The reading stays: Auto Ult's Wish On Clear reads {@link #selfLow()} with this alert off.
            wasTier.clear();
            dirty = true;
            selfDirty = false;
            selfTier = 0;
            return;
        }
        if (selfDirty) {
            selfDirty = false;
            tickSelf(client, cfg);
        }
        if (!dirty && ++sinceRead < 20) {
            return;
        }
        dirty = false;
        sinceRead = 0;
        if (cfg.isLowHealthOnlyHealer() && selfClass() != DungeonClass.HEALER) {
            wasTier.clear();
            return;
        }
        boolean yellow = cfg.isLowHealthYellow();
        String self = client.player.getGameProfile().name();
        List<String> lines = ScoreboardData.sidebarNow(client);
        Set<String> seen = new HashSet<>();
        for (String line : lines) {
            Matcher m = ScoreboardPattern.TEAMMATES.matcher(line);
            if (!m.matches()) {
                continue;
            }
            String name = m.group("username");
            String health = m.group("health");
            if (name == null || health == null || name.equals(self)) {
                continue;
            }
            seen.add(name);
            String color = m.group("color");
            int tier = "DEAD".equals(health) ? 0 : "c".equals(color) ? 2 : yellow && "e".equals(color) ? 1 : 0;
            Integer was = wasTier.put(name, tier);
            if (tier > (was == null ? 0 : was)) {
                alert(name, health.length() > 12 ? health.substring(0, 12) : health, tier);
            }
        }
        wasTier.keySet().retainAll(seen);
    }

    /** Fractions of max health under which your own health is "low" (red tier) and "getting low" (yellow tier). */
    static final double SELF_LOW = 0.3, SELF_GETTING_LOW = 0.5;
    /** Your own health from the action bar (set by {@link #onSelfHealth}, read on the client tick). */
    private static volatile long selfCur = -1, selfMax = -1, selfAtMs;
    private static volatile boolean selfDirty;
    private static int selfTier;

    /** The action bar printed "cur/max" health (PlayerStatsFeature.noteManaShort, read with the HUD off too). */
    public static void onSelfHealth(long cur, long max) {
        long now = System.currentTimeMillis();
        selfCur = cur;
        selfMax = max;
        selfAtMs = now;
        selfDirty = true;
        histCur[histAt] = cur;
        histMs[histAt] = now;
        histAt = (histAt + 1) % histCur.length;
        long peak = 0;
        for (int i = 0; i < histCur.length; i++) {
            if (now - histMs[i] <= BURST_MS && histCur[i] > peak) {
                peak = histCur[i];
            }
        }
        if (max > 0 && cur > 0 && cur < max * BURST_BELOW && peak - cur >= max * BURST_LOSS) {
            burstAtMs = now;
        }
    }

    /** A burst: at least {@link #BURST_LOSS} of max health lost within {@link #BURST_MS}, now under {@link #BURST_BELOW}. */
    static final double BURST_LOSS = 0.25, BURST_BELOW = 0.5;
    static final long BURST_MS = 1000;
    private static final long[] histCur = new long[16], histMs = new long[16];
    private static int histAt;
    private static volatile long burstAtMs;

    /** Own health fell fast (see {@link #BURST_LOSS}) in the last 5 s and the reading is still under {@link #BURST_BELOW}:
     *  a dying player does not wait to cross the low line (death came 1-2 s after the first red reading). */
    public static boolean selfBurst() {
        long cur = selfCur, max = selfMax, now = System.currentTimeMillis();
        return cur > 0 && max > 0 && cur < max * BURST_BELOW && now - burstAtMs < 5000 && now - selfAtMs < 5000;
    }

    /** A reading from before a world change (or a disabled state) is dropped, so a join never fires from a stale or zero figure. */
    static void clearSelf() {
        selfCur = -1;
        selfMax = -1;
        selfDirty = false;
        selfTier = 0;
        burstAtMs = 0;
        java.util.Arrays.fill(histMs, 0L);
    }

    private static void tickSelf(Minecraft client, DungeonAlertsConfig cfg) {
        long cur = selfCur, max = selfMax;
        if (!cfg.isLowHealthSelf() || cur <= 0 || max <= 0 || client.player.isDeadOrDying()
                || com.killer560.hub.compat.McCompat.screen(client) instanceof net.minecraft.client.gui.screens.DeathScreen) {
            selfTier = 0;
            return;
        }
        double f = (double) cur / max;
        int tier = f < SELF_LOW ? 2 : cfg.isLowHealthYellow() && f < SELF_GETTING_LOW ? 1 : 0;
        int was = selfTier;
        selfTier = tier;
        if (tier > was) {
            alert(null, String.valueOf(cur), tier);
        }
    }

    private static void alert(String name, String health, int tier) {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        String who = name == null ? "You" : name;
        String title = (tier == 2 ? "§c" : "§e") + who + (name == null ? " §aare " : " §ais ") + (tier == 2 ? "low" : "getting low");
        lastAlertTitle = title;
        alertsFired++;
        DungeonAlertsFeature.showTitle(Component.literal(title), Component.literal((tier == 2 ? "§c" : "§e") + health + "❤"), 0, 25, 5);
        if (cfg.isLowHealthSound()) {
            alertSounds++;
            DungeonAlertsFeature.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, tier == 2 ? 0.6f : 1.2f);
        }
        DungeonAlertsFeature.LOGGER.info("[LowHealth] {} {} {} ({})", who, name == null ? "are" : "is", tier == 2 ? "low" : "getting low", health);
    }

    /** Your class: the tab list, else a pick on your own IGN ({@link PartyTracker#selfClass}). */
    static DungeonClass selfClass() {
        return PartyTracker.selfClass();
    }

    /** A scoreboard team changed (DungeonAlertsPacketMixin, after vanilla applied it): read the sidebar next tick. */
    public static void markDirty() {
        dirty = true;
    }

    static void onWorldChange() {
        dirty = true;
        wasTier.clear();
        clearSelf();
    }

    /** Your own health from the action bar (a reading under 5 s old) is under the red tier ({@link #SELF_LOW}). */
    public static boolean selfLow() {
        long cur = selfCur, max = selfMax;
        return cur > 0 && max > 0 && (double) cur / max < SELF_LOW && System.currentTimeMillis() - selfAtMs < 5000;
    }

    /** For the testkit: alert sounds played since the client started. */
    public static int alertSounds() {
        return alertSounds;
    }

    /** For the testkit: alerts shown since the client started. */
    public static int alertsFired() {
        return alertsFired;
    }

    /** For the testkit: the last alert's title text. */
    public static String lastAlertTitle() {
        return lastAlertTitle;
    }
}
