package com.killer560.hub.privacy;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.ModLog;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import org.slf4j.Logger;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Keeps this mod out of Firmament's join-time mod list ({@code firmament:mod_list}, every loaded mod id and version).
 * Firmament leaves out any mod whose fabric.mod.json has {@code custom."firmament:hide_from_modlist"}: ours has it and the
 * build stamps it on every nested library jar. Fails closed: with Firmament loaded the game refuses to start unless that
 * Firmament's classes show only that one mod-list path, still honoring the tag, every container of ours carries the tag
 * and the packet backstop below is woven. The backstop drops a mod list that names one of ours or cannot be read.
 */
public final class FirmamentGuard {

    private static final Logger LOGGER = ModLog.get("killer560smod-privacy");
    public static final String HIDE_KEY = "firmament:hide_from_modlist";
    private static final String OWN_ID = "killer560smod";
    private static final String FIRM_PACKAGE = "moe/nea/firmament";
    private static final String ANNOUNCER = FIRM_PACKAGE + "/features/misc/ModAnnouncer";
    private static final byte[] ALL_MODS = bytes("getAllMods");
    private static final byte[] HIDE = bytes(HIDE_KEY);
    private static final byte[] HIDE_CHECK = bytes("containsCustomValue");
    private static final byte[] OWN = bytes("killer560");

    /** Set once at boot when Firmament is loaded: the ids it must never send. Null = no Firmament, backstop idle. */
    private static volatile Set<String> ownIds;
    /** Testkit counters: mod lists seen, dropped. */
    private static final int[] STATS = new int[2];

    private FirmamentGuard() {
    }

    /** Boot check: returns at once without Firmament; with it, throws unless every condition above holds. */
    public static void check() {
        ModContainer firm = findFirmament();
        if (firm == null) {
            return;
        }
        String version = firm.getMetadata().getVersion().getFriendlyString();
        List<String> problems = new ArrayList<>(audit(firm.getRootPaths()));
        Set<String> ids = ownIdsMissingTag(problems);
        if (!backstopWoven()) {
            problems.add("the mod list backstop is not woven into the connection");
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Killer560's Mod cannot hide itself from this Firmament (" + version + "): "
                    + String.join("; ", problems) + ". Remove Firmament from your mods folder, then relaunch.");
        }
        ownIds = Set.copyOf(ids);
        LOGGER.info("Firmament {} found: its mod list leaves this mod out ({} ids)", version, ids.size());
    }

    /** A loaded mod with id "firmament" or Firmament's own package, whatever it is called. */
    private static ModContainer findFirmament() {
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            if (mod.getMetadata().getId().equals("firmament")) {
                return mod;
            }
            for (Path root : mod.getRootPaths()) {
                if (Files.isDirectory(root.resolve(FIRM_PACKAGE))) {
                    return mod;
                }
            }
        }
        return null;
    }

    /**
     * Reads every class in Firmament's own roots. Problems: a class outside ModAnnouncer that lists all mods, ModAnnouncer
     * without the hide-tag filter, or any class naming this mod. Public for the testkit (a released Firmament jar).
     */
    public static List<String> audit(List<Path> roots) {
        List<String> problems = new ArrayList<>();
        boolean announcerFilters = false;
        boolean announcerFound = false;
        for (Path root : roots) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".class"))::iterator) {
                    String name = root.relativize(f).toString().replace('\\', '/');
                    byte[] b = Files.readAllBytes(f);
                    if (contains(b, OWN)) {
                        problems.add(name + " names this mod");
                    }
                    if (!contains(b, ALL_MODS)) {
                        continue;
                    }
                    if (name.equals(ANNOUNCER + ".class")) {
                        announcerFound = true;
                        announcerFilters = contains(b, HIDE) && contains(b, HIDE_CHECK);
                    } else {
                        problems.add(name + " lists all mods");
                    }
                }
            } catch (IOException e) {
                problems.add("its classes cannot be read (" + e.getMessage() + ")");
            }
        }
        if (announcerFound && !announcerFilters) {
            problems.add("its mod list no longer honors " + HIDE_KEY);
        }
        return problems;
    }

    /** This mod and every library jar it carries; any without the tag is a problem. */
    private static Set<String> ownIdsMissingTag(List<String> problems) {
        Set<String> ids = new HashSet<>();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            ModContainer top = mod;
            while (top.getContainingMod().isPresent()) {
                top = top.getContainingMod().get();
            }
            if (!top.getMetadata().getId().equals(OWN_ID)) {
                continue;
            }
            String id = mod.getMetadata().getId();
            ids.add(id);
            if (!mod.getMetadata().containsCustomValue(HIDE_KEY)) {
                problems.add(id + " lacks " + HIDE_KEY);
            }
        }
        return ids;
    }

    private static boolean backstopWoven() {
        for (Method m : Connection.class.getDeclaredMethods()) {
            if (m.getName().contains("killer560smod$hideFromFirmament")) {
                return true;
            }
        }
        return false;
    }

    /** The connection hook: true to drop {@code p}, a Firmament mod list that names one of ours or cannot be read. */
    public static boolean drop(Packet<?> p) {
        Set<String> ids = ownIds;
        if (ids == null || !(p instanceof ServerboundCustomPayloadPacket c)) {
            return false;
        }
        var id = c.payload().type().id();
        if (!id.getNamespace().equals("firmament") || !id.getPath().equals("mod_list")) {
            return false;
        }
        STATS[0]++;
        try {
            for (Object entry : (List<?>) c.payload().getClass().getMethod("getMods").invoke(c.payload())) {
                if (ids.contains((String) entry.getClass().getMethod("getModid").invoke(entry))) {
                    return dropped("names " + OWN_ID);
                }
            }
            return false;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return dropped("unreadable (" + e + ")");
        }
    }

    private static boolean dropped(String why) {
        STATS[1]++;
        LOGGER.warn("Dropped Firmament's mod list: {}", why);
        return true;
    }

    /** Testkit: {seen, dropped}. */
    public static int[] stats() {
        return STATS.clone();
    }

    /** Testkit: arms the backstop with this mod's ids as if Firmament were loaded. Dev builds only. */
    public static boolean armForTest() {
        if (!BuildVariant.DEV_TOOLS) {
            return false;
        }
        List<String> problems = new ArrayList<>();
        ownIds = Set.copyOf(ownIdsMissingTag(problems));
        return problems.isEmpty() && backstopWoven();
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0, end = hay.length - needle.length; i <= end; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
