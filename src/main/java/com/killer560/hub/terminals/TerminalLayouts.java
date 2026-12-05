package com.killer560.hub.terminals;

import com.killer560.hub.util.ModLog;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * The old and new F7/M7 terminal and device layouts: Melody 4 or 3 rows, "Click in order!" 14 or 10 numbers, Simon Says
 * 5 or 4 rounds.
 *
 * <p>Readers of a live board work out the layout from what is on screen or in the world (terracotta buttons, numbered
 * panes, steps revealed), never from a date or a switch. What they saw last is remembered here, so code that must answer
 * before a board is open (party percentages, Termism) follows the live layout.
 *
 * <p>{@link #ASSUME_NEW_LAYOUT} picks the layout only when nothing has been seen yet and for the boards this mod builds.
 */
public final class TerminalLayouts {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoterminal");

    /** The layout for anything that has seen no live board yet: false = old (4-row Melody, 14 numbers, 5-round Simon Says),
     *  true = new (3 / 10 / 4). */
    public static final boolean ASSUME_NEW_LAYOUT = true;

    public static final int OLD_MELODY_ROWS = 4;
    public static final int NEW_MELODY_ROWS = 3;
    public static final int OLD_NUMBERS_COUNT = 14;
    public static final int NEW_NUMBERS_COUNT = 10;
    public static final int OLD_SIMON_ROUNDS = 5;
    public static final int NEW_SIMON_ROUNDS = 4;

    /** Melody's button column: where to look for the buttons (found by item) and where Termism draws them. */
    public static final int MELODY_BUTTON_COLUMN = 7;

    /** The assumed layout's button slots, used only when a Melody board shows no terracotta yet. */
    private static final int[] LEGACY_MELODY_BUTTONS = ASSUME_NEW_LAYOUT ? new int[]{16, 25, 34} : new int[]{16, 25, 34, 43};

    private static int seenMelodyRows = -1;
    private static int seenNumbersCount = -1;

    private TerminalLayouts() {
    }


    /** @return the slots of Melody's clickable row buttons, top row first: every slot in the button column whose
     *  item is a terracotta (lime on the row being played, another color on the others). A 4-row board gives
     *  16/25/34/43; a 3-row board gives three. With no terracotta on the board yet, the assumed layout's slots that
     *  fit inside the grid. */
    public static int[] melodyButtonSlots(List<ItemStack> items) {
        List<Integer> found = new ArrayList<>(4);
        for (int slot = MELODY_BUTTON_COLUMN; slot < items.size(); slot += 9) {
            if (isTerracotta(items.get(slot))) {
                found.add(slot);
            }
        }
        if (found.isEmpty()) {
            for (int slot : LEGACY_MELODY_BUTTONS) {
                if (slot < items.size()) {
                    found.add(slot);
                }
            }
        }
        int[] out = new int[found.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = found.get(i);
        }
        return out;
    }

    /** Records how many button rows a live Melody board showed (only call with a board that has terracotta). */
    public static void noteMelodyRows(int rows) {
        if (rows <= 0 || rows == seenMelodyRows) return;
        LOGGER.info("[Terminals] Melody board has {} button rows ({} layout)", rows, describe(rows, OLD_MELODY_ROWS, NEW_MELODY_ROWS));
        seenMelodyRows = rows;
    }

    /** @return the row count of the last live Melody board seen this session, else the assumed layout's. */
    public static int melodyRows() {
        return seenMelodyRows > 0 ? seenMelodyRows : ASSUME_NEW_LAYOUT ? NEW_MELODY_ROWS : OLD_MELODY_ROWS;
    }

    public static boolean isTerracotta(ItemStack stack) {
        if (stack.isEmpty()) return false;
        String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        return path.equals("terracotta") || path.endsWith("_terracotta");
    }


    /** Records how many numbered panes a live "Click in order!" board showed when it settled. */
    static void noteNumbersCount(int count) {
        if (count <= 0 || count == seenNumbersCount) return;
        LOGGER.info("[Terminals] Click in order board has {} numbers ({} layout)", count, describe(count, OLD_NUMBERS_COUNT, NEW_NUMBERS_COUNT));
        seenNumbersCount = count;
    }

    /** @return the number count of the last live "Click in order!" board seen this session, else the assumed layout's. */
    public static int numbersCount() {
        return seenNumbersCount > 0 ? seenNumbersCount : ASSUME_NEW_LAYOUT ? NEW_NUMBERS_COUNT : OLD_NUMBERS_COUNT;
    }


    // Remembered PER SERVER: p3sim.net runs the old 5-round device and Hypixel the 4-round one.
    private static final java.util.Map<String, Integer> seenSimonRoundsByServer = new java.util.HashMap<>();

    /** Servers known to run the OLD device, used before a device there has shown its count (noteSimonRounds overrides it). */
    private static int knownSimonRounds(String server) { return server.contains("p3sim") ? OLD_SIMON_ROUNDS : -1; }

    private static String serverKey() {
        try {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            net.minecraft.client.multiplayer.ServerData server = client == null ? null : client.getCurrentServer();
            return server != null && server.ip != null ? server.ip.toLowerCase(java.util.Locale.ROOT) : "local";
        } catch (RuntimeException e) {
            return "local";
        }
    }

    /** Records how many rounds the Simon Says device on this server was seen to have: 5 when a fifth step was
     *  revealed, 4 when the device completed right after its fourth round. */
    public static void noteSimonRounds(int rounds, String why) {
        String server = serverKey();
        Integer seen = seenSimonRoundsByServer.get(server);
        if (rounds <= 0 || (seen != null && seen == rounds)) return;
        LOGGER.info("[SimonSays] Device has {} rounds ({} layout) on {}: {}", rounds,
                describe(rounds, OLD_SIMON_ROUNDS, NEW_SIMON_ROUNDS), server, why);
        seenSimonRoundsByServer.put(server, rounds);
    }

    /** @return true once a live device on this server has shown its round count this session. */
    public static boolean simonRoundsSeen() { return seenSimonRoundsByServer.containsKey(serverKey()); }

    /** @return the Simon Says round count last seen live on this server this session, else what the server is known
     *  to run, else the assumed layout's. */
    public static int simonRounds() {
        String server = serverKey();
        Integer seen = seenSimonRoundsByServer.get(server);
        if (seen != null) return seen;
        int known = knownSimonRounds(server);
        return known > 0 ? known : ASSUME_NEW_LAYOUT ? NEW_SIMON_ROUNDS : OLD_SIMON_ROUNDS;
    }

    /** Forgets every layout seen this session. Nothing in the mod calls it; the testkit runs old and new boards in
     *  one client and uses it between them. */
    static void resetSeen() {
        seenMelodyRows = -1;
        seenNumbersCount = -1;
        seenSimonRoundsByServer.clear();
    }

    private static String describe(int n, int oldValue, int newValue) {
        return n == oldValue ? "old" : n == newValue ? "new" : "unknown";
    }
}
