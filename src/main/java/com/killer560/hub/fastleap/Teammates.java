package com.killer560.hub.fastleap;

import com.killer560.hub.dungeonclass.ClassOverrides;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dungeon teammates (name, class, dead) from the tab list, using the same tab regex as {@link com.killer560.hub.dungeonalerts.ClassColors}. A "(DEAD)" entry keeps the previously known class and marks the player dead, so class/name leaps skip them. Polled every 10 client ticks while in a dungeon; cleared on world change.
 */
public final class Teammates {

    private static final Pattern TAB_REGEX = Pattern.compile("^\\[\\d+] (?:\\[[^]]+] )*([A-Za-z0-9_]{1,16}) .*\\((\\w+)(?: (\\w+))?\\)$");

    public record Teammate(String name, DungeonClass clazz, boolean dead) {
    }

    private static final Map<String, Teammate> TEAMMATES = new LinkedHashMap<>();
    private static int tickCounter = 0;

    private Teammates() {
    }

    static void tick(Minecraft client) {
        if (++tickCounter < 10) {
            return;
        }
        tickCounter = 0;
        if (client.getConnection() == null || !DungeonState.isInDungeon()) {
            return;
        }
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            String plain = com.killer560.hub.util.TabText.plain(info);
            // TAB_REGEX needs "[" first and ")" last once trimmed; most of the ~80 lines are neither, and skipping
            // them spares a trim and a Matcher each.
            if (plain == null || !com.killer560.hub.util.TabText.bracketedLine(plain)) {
                continue;
            }
            Matcher m = TAB_REGEX.matcher(plain.trim());
            if (!m.matches()) {
                continue;
            }
            String name = m.group(1);
            String clazzText = m.group(2);
            Teammate old = TEAMMATES.get(name);
            if ("DEAD".equalsIgnoreCase(clazzText)) {
                TEAMMATES.put(name, new Teammate(name, old == null ? null : old.clazz(), true));
            } else if ("EMPTY".equalsIgnoreCase(clazzText)) {
                TEAMMATES.remove(name);
            } else {
                DungeonClass parsed = "Berserk".equalsIgnoreCase(clazzText) ? DungeonClass.BERSERKER : DungeonClass.byName(clazzText);
                TEAMMATES.put(name, new Teammate(name, parsed, false));
            }
        }
    }

    static void clear() {
        TEAMMATES.clear();
        tickCounter = 0;
    }

    public static String selfName() {
        Minecraft client = Minecraft.getInstance();
        return client.player == null ? "" : ChatObserver.strip(client.player.getName().getString());
    }

    /** All known teammates except yourself. */
    public static List<Teammate> noSelf() {
        String self = selfName();
        List<Teammate> out = new ArrayList<>();
        for (Teammate t : TEAMMATES.values()) {
            if (!t.name().equalsIgnoreCase(self)) {
                out.add(t);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public static boolean isKnown() {
        return !TEAMMATES.isEmpty();
    }

    /** @return the teammate (not yourself) with that exact name, ignoring case, or null. */
    public static Teammate byName(String name) {
        if (name == null) {
            return null;
        }
        String lower = ChatObserver.strip(name).toLowerCase(Locale.ROOT);
        for (Teammate t : noSelf()) {
            if (t.name().toLowerCase(Locale.ROOT).equals(lower)) {
                return t;
            }
        }
        return null;
    }

    /** The first living teammate with class {@code clazz} (the reference's {@code dungeonTeammatesNoSelf.firstOrNull}), with {@link ClassOverrides} applied to each class, so "leap to the berserk" goes to whoever is marked as doing berserk's terminal. */
    public static Teammate firstAliveOfClass(DungeonClass clazz) {
        if (clazz == null) {
            return null;
        }
        for (Teammate t : noSelf()) {
            if (!t.dead() && ClassOverrides.classOf(t.name(), t.clazz()) == clazz) {
                return t;
            }
        }
        return null;
    }
}
