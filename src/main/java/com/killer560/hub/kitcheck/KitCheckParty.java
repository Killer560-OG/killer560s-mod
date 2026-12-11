package com.killer560.hub.kitcheck;

import com.killer560.hub.dungeonalerts.DungeonAlertsFeature;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.LeapMenuConfig;
import com.killer560.hub.leapmenu.LeapOrderMode;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.OutgoingChat;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Kit Check's party notes at the countdown: a teammate whose class differs from the previous run, and a class two or
 * more players share (a duplicate). "Previous run" is the party and classes of the last countdown Kit Check ran on in
 * this game session, kept in memory only. A duplicate player-and-class pair seen in that previous run is not warned
 * about again, and duplicates are never reported while a custom Leap Order is in use. A reported duplicate can also
 * play a pling and go to party chat.
 */
final class KitCheckParty {

    /** Lowercase name -> class, then the lowercase "name:CLASS" pairs that were duplicates, both of the previous run. */
    private static Map<String, DungeonClass> lastClasses = Map.of();
    private static Set<String> lastDupes = Set.of();

    private KitCheckParty() {
    }

    /** Warning lines for this countdown (empty when none or the switches are off); then remembers this party as the previous run. */
    static List<String> notes(Minecraft client, KitCheckConfig cfg) {
        Map<String, String> display = new LinkedHashMap<>();
        Map<String, DungeonClass> now = new TreeMap<>();
        String self = client.player.getGameProfile().name();
        List<String> names = new ArrayList<>(PartyTracker.teammates());
        names.add(self);
        for (String n : names) {
            DungeonClass c = PartyTracker.classOf(n);
            if (c != null) {
                now.put(n.toLowerCase(Locale.ROOT), c);
                display.put(n.toLowerCase(Locale.ROOT), n);
            }
        }
        List<String> notes = new ArrayList<>();
        if (cfg.isEnabled() && cfg.isClassChange()) {
            now.forEach((key, c) -> {
                DungeonClass was = lastClasses.get(key);
                if (was != null && was != c) {
                    notes.add(display.get(key) + " changed class: " + was.displayName() + " -> " + c.displayName());
                }
            });
        }
        Set<String> dupes = new TreeSet<>();
        Map<DungeonClass, List<String>> byClass = new LinkedHashMap<>();
        now.forEach((key, c) -> byClass.computeIfAbsent(c, k -> new ArrayList<>()).add(key));
        byClass.forEach((c, keys) -> {
            if (keys.size() > 1) {
                keys.forEach(k -> dupes.add(k + ":" + c.name()));
            }
        });
        if (cfg.isDupeClass() && !customLeapOrder()) {
            int before = notes.size();
            byClass.forEach((c, keys) -> {
                if (keys.size() > 1 && keys.stream().anyMatch(k -> !lastDupes.contains(k + ":" + c.name()))) {
                    String who = String.join(" and ", keys.stream().map(display::get).toList());
                    notes.add(c.displayName() + " is a duplicate: " + who);
                    if (cfg.isDupeParty()) {
                        OutgoingChat.command("pc Duplicate class - " + c.displayName() + ": " + who);
                    }
                }
            });
            if (notes.size() > before && cfg.isDupeSound()) {
                DungeonAlertsFeature.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.5f);
            }
        }
        if (now.size() > 1) {
            lastClasses = now;
            lastDupes = dupes;
        }
        return notes;
    }

    /** A non-Odin default order or any hand-moved spot for the class you play: duplicates are expected then. */
    static boolean customLeapOrder() {
        if (!com.killer560.hub.modules.Modules.installed("leapmenu")) {
            return false;
        }
        LeapMenuConfig lc = LeapMenuConfig.getInstance();
        return lc.getDefaultOrder() != LeapOrderMode.ODIN
                || lc.getClassOrder(PartyTracker.selfClass()).stream().anyMatch(n -> !n.isEmpty());
    }

    static void resetForTest() {
        lastClasses = Map.of();
        lastDupes = Set.of();
    }
}
