package com.killer560.hub.kitcheck;

import com.killer560.hub.auction.BoosterCookie;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.quiver.QuiverDisplayFeature;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kit Check: on the dungeon countdown ("Starting in 5 seconds.") it compares what you carry with the minimums you set
 * (Spirit Leaps, Superboom TNT, Decoys, arrows, a God Potion and a Booster Cookie from the tab footer) and, when
 * something is short, shows one title and one chat line. It only reads: nothing is clicked, swapped or equipped, and
 * sacks are not visible to the client, so only the inventory counts. An item or effect it cannot read (no footer yet)
 * is never reported. Runs once per countdown, never per tick: on the first line whose data has arrived (floor, tab footer,
 * Booster Cookie state), else on the last line ("Starting in 1 second.") with whatever is known. With Kit Check off and
 * Warn On Duplicate Class on, only the duplicate check runs.
 */
public final class KitCheckFeature {

    private static final Pattern COUNTDOWN = Pattern.compile("Starting in ([1-5]) seconds?\\.");
    private static final long ONCE_MS = 20_000;

    private static long lastCheckMs;
    private static String lastReport, lastNotes;
    private static int checks;

    private KitCheckFeature() {
    }

    public static void register() {
        // At boot, so an old Dungeon Alerts duplicate class switch is carried over before that file is saved without it.
        KitCheckConfig.getInstance();
        ChatObserver.subscribe(c -> {
            String s = ChatObserver.strip(c);
            Matcher m = s != null && s.startsWith("Starting in ") ? COUNTDOWN.matcher(s.trim()) : null;
            if (m != null && m.matches() && (KitCheckConfig.getInstance().isEnabled() || KitCheckConfig.getInstance().isDupeClass())) {
                Minecraft mc = Minecraft.getInstance();
                int secs = m.group(1).charAt(0) - '0';
                mc.execute(() -> run(mc, secs));
            }
        });
    }

    /** The floor number of "F7" / "M3" (0 for the Entrance), or -1 when unknown. */
    static int floorNumber(String floor) {
        if (floor == null || floor.isEmpty()) {
            return -1;
        }
        char last = floor.charAt(floor.length() - 1);
        return Character.isDigit(last) ? last - '0' : floor.startsWith("E") ? 0 : -1;
    }

    /** Checks once per countdown; false when it did not run (data still missing before the last line, or already checked). */
    public static boolean run(Minecraft client, int secs) {
        long now = System.currentTimeMillis();
        if (client.player == null || now - lastCheckMs < ONCE_MS) {
            return false;
        }
        KitCheckConfig cfg = KitCheckConfig.getInstance();
        String footer = BoosterCookie.footer(client);
        boolean footerReady = footer != null && (footer.contains("Active Effects") || footer.contains("No effects active"));
        boolean kit = cfg.isEnabled();
        if (secs > 1 && (floorNumber(DungeonState.getFloor()) < 0 || kit && (cfg.isGodPotion() && !footerReady
                || cfg.isCookie() && BoosterCookie.state(client) == BoosterCookie.State.UNKNOWN))) {
            return false;
        }
        lastCheckMs = now;
        checks++;
        List<String> missing = new ArrayList<>();
        List<String> refill = new ArrayList<>();
        if (kit) {
            Inventory inv = client.player.getInventory();
            item(missing, refill, "Spirit Leap", "leap", cfg.getLeaps(), count(inv, "SPIRIT_LEAP"));
            item(missing, refill, "Superboom TNT", "boom", cfg.getBoom(), count(inv, "SUPERBOOM_TNT"));
            item(missing, refill, "Decoy", null, cfg.getDecoys(), count(inv, "DECOY"));
            int arrows = cfg.getArrows() > 0 && com.killer560.hub.modules.Modules.installed("quiver")
                    ? QuiverDisplayFeature.arrowCount(client.player) : -1;
            if (arrows >= 0) {
                item(missing, refill, "Arrows", null, cfg.getArrows(), arrows);
            }
            if (cfg.isGodPotion() && footerReady && !footer.contains("God Potion")) {
                missing.add("God Potion");
            }
            if (cfg.isCookie() && BoosterCookie.state(client) == BoosterCookie.State.INACTIVE) {
                missing.add("Booster Cookie");
            }
        }
        lastReport = missing.isEmpty() ? null : String.join(", ", missing);
        List<String> notes = KitCheckParty.notes(client, cfg);
        lastNotes = notes.isEmpty() ? null : String.join("; ", notes);
        if (missing.isEmpty() && notes.isEmpty()) {
            return true;
        }
        com.killer560.hub.util.Alerts.showTitle(missing.isEmpty() ? "§eParty check" : "§cKit short",
                "§e" + (missing.isEmpty() ? lastNotes : lastReport), 0, 60, 10);
        if (!missing.isEmpty()) {
            ModChat.send("Kit Check", ModChat.bad("Short: " + lastReport),
                    ModChat.dim(refill.isEmpty() ? "" : "  Refill with " + String.join(", ", refill)));
        }
        for (String note : notes) {
            ModChat.send("Kit Check", ModChat.bad(note));
        }
        return true;
    }

    private static void item(List<String> out, List<String> refill, String name, String gfs, int want, int have) {
        if (want > 0 && have < want) {
            out.add(name + " " + have + "/" + want);
            if (gfs != null) {
                refill.add("/k gfs " + gfs);
            }
        }
    }

    private static int count(Inventory inv, String id) {
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (id.equals(CheatUtils.skyblockId(stack))) {
                total += stack.getCount();
            }
        }
        return total;
    }

    /** For the testkit: forget the last check so the next countdown runs. */
    public static void resetForTest() {
        lastCheckMs = 0;
        lastReport = null;
        lastNotes = null;
    }

    public static void resetPartyForTest() {
        KitCheckParty.resetForTest();
    }

    public static String lastReport() { return lastReport; }

    public static String lastNotes() { return lastNotes; }

    public static int checks() { return checks; }
}
