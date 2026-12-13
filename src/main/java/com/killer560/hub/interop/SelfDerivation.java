package com.killer560.hub.interop;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.network.chat.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything this client can work out on its own, with no other mod anywhere in the party.
 * <p>
 * Nothing needs another mod, on our side or the party's: everything is checked against what Hypixel already sends
 * every client (chat lines, action bar, tab list, map item, entities and blocks).
 * <p>
 * What this class reads (public, server-sent, identical for every player in the run):
 * <ul>
 * <li><b>Action bar</b> {@code (2/4) Secrets} - the secrets found in the room YOU are standing in, right now.
 * Paired with {@link LiveMapFeature#currentRoomEntry()} it gives a per-room count without anyone announcing it.</li>
 * <li><b>Terminal / device / lever completion</b> - {@code Name activated a terminal! (3/8)} is a normal
 * server chat line everyone in the party receives, so the party-wide count needs no relay at all.</li>
 * <li><b>Blood door opened</b> and the <b>Watcher's "You may pass"</b> line - same, server chat.</li>
 * <li><b>Prince / Bat bonus lines</b> - {@code A Prince falls. +1 Bonus Score}, server chat (the Score Calculator's patterns).</li>
 * <li><b>The end-of-run Stats block's</b> {@code Secrets Found: N} - this player's OWN count (the tab list holds the team's).</li>
 * </ul>
 * Facts derived elsewhere are pushed in by their owning feature: {@code ScoreCalculatorFeature} reports the mimic
 * and the tab list's Secrets/Crypts/Deaths, {@code WitherDragonsFeature} the M7 dragon spawns.
 */
public final class SelfDerivation {

    // Server lines. Anchored and exact - a line that merely contains these words must not count.
    private static final Pattern DEVICE_COMPLETE = Pattern.compile(
            "^(\\w{1,16}) (activated|completed) a (lever|device|terminal)! \\((\\d{1,3})/(\\d{1,3})\\)(?:\\s.*)?$");
    // The Prince / Bat bonus lines use the Score Calculator's own PRINCE_KILLED / BAT_KILLED patterns.
    private static final Pattern WATCHER_DONE =
            Pattern.compile("^\\[BOSS] The Watcher: You have proven yourself\\. You may pass\\.$");
    private static final String BLOOD_DOOR_OPENED = "The BLOOD DOOR has been opened!";
    /** Trimmed Stats block line; also read by Run Stats and Run Summary. */
    public static final Pattern OWN_SECRETS = Pattern.compile("^Secrets Found: (\\d{1,6})$");

    // Hypixel's dungeon action bar carries "§7(§b2§7/§b4§7) Secrets"; formatting-stripped that is "(2/4) Secrets".
    // Other renderings drop the brackets, so both shapes are accepted; gated on being in a dungeon.
    private static final Pattern ACTION_BAR_SECRETS = Pattern.compile("\\(?(\\d{1,2})/(\\d{1,2})\\)? Secrets");

    private static String lastRoomReported = "";
    private static int lastFoundReported = -1;

    private SelfDerivation() {
    }

    static void register() {
        ChatObserver.subscribe(message -> onChat(ChatObserver.strip(message)));
        // ChatObserver drops overlay (action bar) lines; the secrets counter is fed by PlayerStatsFeature.onActionBar
        // (packet path), which already catches everything. Lines arrive several times a second; onActionBar does
        // nothing until the numbers change.
    }


    static void onRunReset() {
        lastRoomReported = "";
        lastFoundReported = -1;
    }

    private static void onChat(String plain) {
        if (!active() || plain.isEmpty()) {
            return;
        }
        Matcher m = DEVICE_COMPLETE.matcher(plain);
        if (m.matches()) {
            int done = parseInt(m.group(4));
            PartyInteropState.Counter counter = switch (m.group(3)) {
                case "terminal" -> PartyInteropState.Counter.TERMINALS_DONE;
                case "device" -> PartyInteropState.Counter.DEVICES_DONE;
                default -> PartyInteropState.Counter.LEVERS_DONE;
            };
            // The denominator lets the state tell a new P3 section (7/7, then 1/8) from a number going backward.
            PartyInteropState.offerCounter(counter, done, parseInt(m.group(5)), InteropSource.SELF, m.group(1));
            return;
        }
        Matcher own = OWN_SECRETS.matcher(plain.trim());
        if (own.matches()) {
            net.minecraft.client.player.LocalPlayer player = net.minecraft.client.Minecraft.getInstance().player;
            if (player != null) {
                PartyInteropState.offerPlayerSecrets(player.getGameProfile().name(), parseInt(own.group(1)), InteropSource.SELF);
            }
            return;
        }
        if (BLOOD_DOOR_OPENED.equals(plain)) {
            PartyInteropState.offerFlag(PartyInteropState.Flag.BLOOD_OPENED, InteropSource.SELF, null);
        } else if (WATCHER_DONE.matcher(plain).matches()) {
            PartyInteropState.offerFlag(PartyInteropState.Flag.BLOOD_DONE, InteropSource.SELF, null);
        } else if (com.killer560.hub.scorecalc.ScoreCalculator.PRINCE_KILLED.matcher(plain).matches()) {
            PartyInteropState.offerFlag(PartyInteropState.Flag.PRINCE_KILLED, InteropSource.SELF, null);
        } else if (com.killer560.hub.scorecalc.ScoreCalculator.BAT_KILLED.matcher(plain).matches()) {
            PartyInteropState.offerFlag(PartyInteropState.Flag.BAT_KILLED, InteropSource.SELF, null);
        }
    }

    public static void onActionBar(Component message) {
        if (!active()) {
            return;
        }
        String plain = com.killer560.hub.util.ChatObserver.strip(message);
        if (plain == null || plain.indexOf('/') < 0 || !plain.contains("Secrets")) {
            return; // cheapest possible reject - this runs on nearly every action bar tick
        }
        Matcher m = ACTION_BAR_SECRETS.matcher(plain);
        if (!m.find()) {
            return;
        }
        int found = parseInt(m.group(1));
        int total = parseInt(m.group(2));
        if (found < 0 || total <= 0) {
            return;
        }
        RoomEntry room = DungeonModel.currentRoomEntry();
        String name = room == null || room.name == null ? "" : room.name;
        if (name.isEmpty()) {
            return; // a count with no room to attach it to tells us nothing another feature can use
        }
        if (total != room.secrets) {
            return; // the last room's bar, still up after a warp (LiveMapFeature.onActionBar checks the same)
        }
        if (name.equals(lastRoomReported) && found == lastFoundReported) {
            return;
        }
        lastRoomReported = name;
        lastFoundReported = found;
        PartyInteropState.offerRoomSecrets(name, found, total, InteropSource.SELF, null);
    }

    private static boolean active() {
        InteropConfig cfg = InteropConfig.getInstance();
        return cfg.isEnabled() && cfg.isSelfDerivation() && DungeonState.isInDungeon();
    }

    private static int parseInt(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
