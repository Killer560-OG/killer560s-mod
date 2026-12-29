package com.killer560.hub.leapmenu;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeonclass.ClassOverrides;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Who is in your party, in the order Hypixel lists them, plus each teammate's dungeon class when known.
 * Used by the Leap Order editor (which needs names even outside a dungeon) and the custom leap menu.
 * <ul>
 * <li>Inside a dungeon the tab list is authoritative: "[lvl] Name (Class...)" entries, same regex
 * DungeonListener (see {@code dungeonalerts/ClassColors}).
 * <li>Anywhere else, Hypixel's party chat lines: the "/party list" block, joins, leaves, kicks, disbands, Party
 * Finder joins and party-chat senders.
 * </ul>
 */
public final class PartyTracker {

    private static final Logger LOGGER = ModLog.get("killer560smod-leapmenu");

    private static final String NAME = "(?:\\[[^]]+] )?([A-Za-z0-9_]{1,16})";
    /** Hoisted: compiled once, not per comma-separated member of every "You'll be partying with" line. */
    private static final Pattern NAME_ONLY = Pattern.compile("^" + NAME + "$");
    private static final Pattern TAB_REGEX = Pattern.compile("^\\[\\d+] (?:\\[[^]]+] )*([A-Za-z0-9_]{1,16}) .*\\((\\w+)(?: (\\w+))?\\)$");
    /** Trailing IGN of a leap-menu head name - the same pattern the custom leap menu reads its heads with. */
    private static final Pattern LEAP_HEAD_IGN = Pattern.compile("([A-Za-z0-9_]{1,16})\\s*$");
    private static final Pattern LIST_HEADER = Pattern.compile("^Party Members \\(\\d+\\)$");
    private static final Pattern LIST_LINE = Pattern.compile("^Party (?:Leader|Moderators|Members): (.+)$");
    private static final Pattern LIST_ENTRY = Pattern.compile(NAME + " ●");
    private static final Pattern JOINED = Pattern.compile("^" + NAME + " joined the party\\.$");
    private static final Pattern YOU_JOINED = Pattern.compile("^You have joined " + NAME + "'s? party!$");
    private static final Pattern PARTYING_WITH = Pattern.compile("^You'll be partying with: (.+)$");
    private static final Pattern PF_JOINED = Pattern.compile("^Party Finder > ([A-Za-z0-9_]{1,16}) joined the dungeon group! \\((\\w+) Level \\d+\\)$");
    private static final Pattern PARTY_CHAT = Pattern.compile("^Party > " + NAME + ": .*$");
    private static final Pattern LEFT = Pattern.compile("^" + NAME + " (?:has left the party\\.|has been removed from the party\\.|was removed from your party because they disconnected\\.?)$");
    private static final Pattern KICKED_OFFLINE = Pattern.compile("^Kicked " + NAME + " because they were offline\\.$");
    // Other implementations PartyUtils transferLeave: the old leader left (no separate "has left the party." line).
    private static final Pattern TRANSFER_LEAVE = Pattern.compile("^The party was transferred to " + NAME + " because " + NAME + " left$");
    // Names anchored like everywhere else: an unanchored ".+ has disbanded the party!" let ANY player wipe the member list
    // by typing it in chat.
    private static final String ANY_NAME = "(?:\\[[^]]+] )?[A-Za-z0-9_]{1,16}";
    /** Every line that ends his party (left, kicked, disbanded, none). */
    public static final Pattern CLEARED = Pattern.compile("^(?:You left the party\\.|You are not currently in a party\\.|You have been kicked from the party by " + ANY_NAME + "|"
            + ANY_NAME + " has disbanded the party!|The party was disbanded because .+|You are not in a party.*|You must be in a party to join the party channel!)$");
    // Hypixel's own lines naming YOUR class: the class menu, the dungeon's pre-start broadcast (checked against your own
    // name), a Party Finder group, and the run's first line when your class is unique. Anchored on the whole line with a
    // bare name group, so no player's chat can forge one.
    private static final String CLASS_WORD = "(Mage|Tank|Healer|Archer|Berserk|Berserker)";
    private static final Pattern YOU_SELECTED = Pattern.compile("^You have selected the " + CLASS_WORD + " Dungeon Class!$");
    private static final Pattern NAME_SELECTED = Pattern.compile("^([A-Za-z0-9_]{1,16}) selected the " + CLASS_WORD + " Class!$");
    private static final Pattern PF_SET_CLASS = Pattern.compile("^Party Finder > ([A-Za-z0-9_]{1,16}) set their class to " + CLASS_WORD + " Level \\d{1,3}!$");
    private static final Pattern STATS_DOUBLED = Pattern.compile("^Your " + CLASS_WORD + " stats are doubled because you are the only player using this class!$");

    // Leader and membership lines every party feature used to parse for itself: one copy here.
    private static final Pattern MAGE_CUT = Pattern.compile("^\\[Mage] Cooldown Reduction \\d+% -> (\\d{1,2})%$");
    private static final Pattern INVITE = Pattern.compile("^" + NAME + " invited " + NAME + " to the party! They have \\d+ seconds to accept\\.$");
    private static final Pattern PROMOTED = Pattern.compile("^" + NAME + " has promoted " + NAME + " to Party Leader$");
    private static final Pattern TRANSFER_BY = Pattern.compile("^The party was transferred to " + NAME + " by " + NAME + "$");
    private static final Pattern[] LEADER_LINES = {
            Pattern.compile("^The party leader, " + NAME + " has disconnected, they have \\d+ minutes? to rejoin before the party is disbanded\\.$"),
            Pattern.compile("^The party leader " + NAME + " has rejoined\\.$"),
            Pattern.compile("^Party Leader, " + NAME + ", summoned you to their server\\.$")};
    public static final Pattern NOT_LEADER = Pattern.compile("^You are not this party's leader[.!]$");
    private static final Pattern DUNGEON_ENTER = Pattern.compile(
            "(?m)^\\s*" + NAME + " entered (?:MM )?(?:The )?Catacombs, (?:Floor [IVX]+|Entrance)!\\s*$");
    /** The SkyBlock tab's Party widget: "Party: (4/5)" or "Party: No party", then " Name: Cata 46" rows. */
    private static final Pattern WIDGET_COUNT = Pattern.compile("^Party: \\((\\d+)/\\d+\\)$");
    private static final Pattern WIDGET_MEMBER = Pattern.compile("^ ?(?:\\[[^]]+] )?([A-Za-z0-9_]{1,16}): .+$");

    /** Names as Hypixel spells them, in listing order. Includes yourself when Hypixel lists you. */
    private static final Set<String> MEMBERS = new LinkedHashSet<>();
    private static final Map<String, DungeonClass> CLASSES = new HashMap<>();
    /** Names only Hypixel's chat gave (party list, joins, Party Finder): real names, since the dungeon tab list shows a
     *  nicked player's nick. The tab read never touches it. */
    private static final Map<String, String> CHAT_NAMES = new LinkedHashMap<>();
    /** Lowercase names the dungeon tab list currently shows as "(DEAD)". */
    private static final Set<String> DEAD = new HashSet<>();
    /** Lowercase names that left or were kicked: Hypixel's dungeon tab keeps them until the run ends, so the tab read
     *  must not put them back. Cleared on a rejoin, a new party and the end of the dungeon. */
    private static final Set<String> LEFT_NAMES = new HashSet<>();
    /** Told each player found in the party: the name, and whether a join line said it (else the party was already there). */
    private static final List<java.util.function.BiConsumer<String, Boolean>> MEMBER_LISTENERS = new ArrayList<>();
    /** Lowercase names {@link #MEMBER_LISTENERS} were told, until they leave or the party ends. */
    private static final Set<String> TOLD = new HashSet<>();
    private static boolean wasInDungeon = false;
    /** Your class level from the dungeon tab, and Hypixel's own Mage cooldown cut for this run (-1 = not said). */
    private static int selfLevel = 0;
    private static int mageCut = -1;
    private static boolean readingList = false;
    private static int tickCounter = 0;
    private static int widgetTicks = 0;
    /** Whether a party is known to exist (any join, invite, party chat, list or tab widget says so; every leave, kick,
     *  disband and a new connection says no), and who leads it (null = unknown). */
    private static boolean inParty = false;
    /** You left or were removed: the dungeon tab still lists the old members, which must not bring the party back. Ends
     *  with any chat line that names a party again, a new connection, or the dungeon's end. */
    private static boolean partyGone = false;
    private static String leader = null;
    /** When a chat line last changed the party, and the tab widget reading waiting to be seen twice. */
    private static long chatChangeMs = 0L;
    private static String lastWidget = null;
    /** The connection the party was learned on (weak: a closed one is not kept alive). Render thread only. */
    private static java.lang.ref.WeakReference<Object> lastConnection = new java.lang.ref.WeakReference<>(null);

    private PartyTracker() {
    }

    /** Every other player entity loaded now (for callers that must work without the Leap Menu module). */
    public static List<Player> playersHere() {
        Minecraft client = Minecraft.getInstance();
        List<Player> result = new ArrayList<>();
        if (client.level == null || client.player == null) {
            return result;
        }
        for (Player p : client.level.players()) {
            if (p != client.player) {
                result.add(p);
            }
        }
        return result;
    }

    public static void register() {
        ChatObserver.subscribe(PartyTracker::onChat);
        // A new connection starts with nobody known (leave, kick and disband lines never reach an offline player). Only
        // a NEW connection: Hypixel fires JOIN again on every server switch over the same Connection, and the party lives
        // on through it.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (lastConnection.get() != handler.getConnection()) {
                lastConnection = new java.lang.ref.WeakReference<>(handler.getConnection());
                clearParty();
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PartyTracker", client -> {
            if (++tickCounter < 10) {
                return;
            }
            tickCounter = 0;
            try {
                readTabList(client);
            } catch (RuntimeException e) {
                LOGGER.warn("[PartyTracker] Tab list read failed: {}", e.toString());
            }
        }));
    }

    /** {@code listener} is told every other player found in the party, once until they leave or the party ends: the name, and whether a join line said it. */
    public static void onMember(java.util.function.BiConsumer<String, Boolean> listener) {
        MEMBER_LISTENERS.add(listener);
    }

    private static void tell(String name, boolean joined) {
        if (TOLD.add(name.toLowerCase(Locale.US)) && !name.equalsIgnoreCase(selfName())) {
            MEMBER_LISTENERS.forEach(l -> l.accept(name, joined));
        }
    }

    /** A party line that never reaches chat because a feature hid it (Kick Rejoin Timer's own /pl reply): read it as if it had. */
    public static void feed(Component message) {
        onChat(message);
    }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message);
        if (plain == null) {
            return;
        }
        plain = plain.trim();
        if (plain.isEmpty()) {
            return;
        }
        if (plain.startsWith("Party ") && LIST_HEADER.matcher(plain).matches()) {
            MEMBERS.clear();
            CHAT_NAMES.clear();
            readingList = true;
            inParty = true;
            chatChangeMs = System.currentTimeMillis();
            return;
        }
        Matcher m;
        if (plain.startsWith("[Mage] ") && (m = MAGE_CUT.matcher(plain)).matches()) {
            mageCut = Integer.parseInt(m.group(1));
            return;
        }
        if (plain.startsWith("Party ") && (m = LIST_LINE.matcher(plain)).matches()) {
            Matcher entry = LIST_ENTRY.matcher(m.group(1));
            boolean lead = plain.startsWith("Party Leader:");
            while (entry.find()) {
                add(entry.group(1));
                if (lead) {
                    leader = entry.group(1);
                    lead = false;
                }
            }
            return;
        }
        if (plain.contains("Catacombs, ") && (m = DUNGEON_ENTER.matcher(plain)).find()) {
            leader = m.group(1);
            return;
        }
        if (readingList && !plain.startsWith("Party ") && !plain.startsWith("-")) {
            readingList = false;
        }
        if (plain.endsWith("Class!") || plain.endsWith("using this class!") || plain.startsWith("Party Finder > ")
                && plain.contains(" set their class to ")) {
            if (onClassLine(plain)) {
                return;
            }
        }
        // Every pattern below needs "party"/"Party" in the line, except KICKED_OFFLINE's "Kicked ...": a cheap test
        // before eleven Matchers.
        if (!plain.contains("arty") && !plain.startsWith("Kicked ")) {
            return;
        }
        boolean hit = true;
        if ((m = JOINED.matcher(plain)).matches()) {
            add(m.group(1), true);
        } else if ((m = PARTY_CHAT.matcher(plain)).matches()) {
            add(m.group(1));
            hit = false;
        } else if ((m = YOU_JOINED.matcher(plain)).matches()) {
            MEMBERS.clear();
            LEFT_NAMES.clear();
            TOLD.clear();
            leader = m.group(1);
            add(m.group(1));
        } else if ((m = PARTYING_WITH.matcher(plain)).matches()) {
            for (String part : m.group(1).split(", ")) {
                Matcher n = NAME_ONLY.matcher(part.trim());
                if (n.matches()) {
                    add(n.group(1));
                }
            }
        } else if ((m = PF_JOINED.matcher(plain)).matches()) {
            add(m.group(1), true);
            DungeonClass c = parseClass(m.group(2));
            if (c != null) {
                detect(m.group(1), c);
            }
        } else if ((m = LEFT.matcher(plain)).matches() || (m = KICKED_OFFLINE.matcher(plain)).matches()) {
            if (m.group(1).equalsIgnoreCase(selfName())) {
                leftParty();
            } else {
                remove(m.group(1));
            }
        } else if ((m = TRANSFER_LEAVE.matcher(plain)).matches()) {
            add(m.group(1));
            leader = m.group(1);
            if (m.group(2).equalsIgnoreCase(selfName())) {
                leftParty();
            } else {
                remove(m.group(2));
            }
        } else if ((m = TRANSFER_BY.matcher(plain)).matches()) {
            add(m.group(1));
            leader = m.group(1);
        } else if ((m = PROMOTED.matcher(plain)).matches()) {
            add(m.group(2));
            leader = m.group(2);
        } else if ((m = INVITE.matcher(plain)).matches()) {
            // The inviter is in the party; a party with nobody in it yet is led by whoever invites first.
            boolean fresh = !inParty;
            add(m.group(1));
            if (fresh && m.group(1).equalsIgnoreCase(selfName())) {
                leader = m.group(1);
            }
        } else if (NOT_LEADER.matcher(plain).matches()) {
            inParty = true;
            if (leader != null && leader.equalsIgnoreCase(selfName())) {
                leader = null;
            }
        } else if (CLEARED.matcher(plain).matches()) {
            leftParty();
        } else {
            hit = false;
            for (Pattern p : LEADER_LINES) {
                if ((m = p.matcher(plain)).matches()) {
                    add(m.group(1));
                    leader = m.group(1);
                    hit = true;
                    break;
                }
            }
        }
        if (hit) {
            chatChangeMs = System.currentTimeMillis();
        }
    }

    /** One of Hypixel's class lines: yours is remembered as the class you are playing next, a teammate's Party Finder
     *  line is their class until the tab list says otherwise. @return true when the line was one. */
    private static boolean onClassLine(String plain) {
        Matcher m;
        String who;
        DungeonClass cls;
        if ((m = YOU_SELECTED.matcher(plain)).matches() || (m = STATS_DOUBLED.matcher(plain)).matches()) {
            who = null;
            cls = parseClass(m.group(1));
        } else if ((m = NAME_SELECTED.matcher(plain)).matches() || (m = PF_SET_CLASS.matcher(plain)).matches()) {
            who = m.group(1);
            cls = parseClass(m.group(2));
        } else {
            return false;
        }
        if (cls == null) {
            return true;
        }
        Minecraft client = Minecraft.getInstance();
        String self = client.player == null ? null : client.player.getGameProfile().name();
        if (who == null || who.equalsIgnoreCase(self)) {
            ClassOverrides.store().setLastSelectedClass(cls);
            if (who != null && self != null && !plain.startsWith("Party Finder > ") && DungeonState.isInDungeon()) {
                // The dungeon's broadcast: the tab list's class for you is out of date until its next refresh.
                detect(self, cls);
            }
        } else if (plain.startsWith("Party Finder > ") || DungeonState.isInDungeon()) {
            detect(who, cls);
        }
        return true;
    }

    private static void readTabList(Minecraft client) {
        boolean inDungeon = client.getConnection() != null && DungeonState.isInDungeon();
        if (!inDungeon) {
            if (wasInDungeon) {
                // Classes/deaths from the finished run must not leak into the next one (or into p3sim, where the tab
                // list has no class entries and selfClass() would otherwise keep returning last run's class).
                wasInDungeon = false;
                selfLevel = 0;
                mageCut = -1;
                CLASSES.clear();
                DEAD.clear();
                LEFT_NAMES.clear();
                if (partyGone) {
                    partyGone = false;
                    MEMBERS.clear();
                }
            }
            if (++widgetTicks >= 2 && com.killer560.hub.util.SkyblockGate.isOnSkyblock()) {
                widgetTicks = 0;
                readWidget(client);
            }
            return;
        }
        wasInDungeon = true;
        List<String> fromTab = new ArrayList<>();
        // In the order the tab list draws them, which is Hypixel's party order: the dungeon map's player markers come in
        // that order and InteractiveMapFeature.players pairs them up by position (getListedOnlinePlayers is a hash set).
        for (PlayerInfo info : com.killer560.hub.util.TabOrder.listed(client)) {
            String plain = com.killer560.hub.util.TabText.plain(info);
            // TAB_REGEX needs "[" first and ")" last once trimmed; most of the ~80 lines are neither, so skipping them
            // spares a trim and a Matcher each.
            if (plain == null || !com.killer560.hub.util.TabText.bracketedLine(plain)) {
                continue;
            }
            Matcher m = TAB_REGEX.matcher(plain.trim());
            if (!m.matches()) {
                continue;
            }
            String name = m.group(1);
            if (!LEFT_NAMES.isEmpty() && LEFT_NAMES.contains(name.toLowerCase(Locale.US))) {
                continue;
            }
            fromTab.add(name);
            if (m.group(3) != null && client.player != null && name.equalsIgnoreCase(client.player.getGameProfile().name())) {
                selfLevel = parseLevel(m.group(3));
            }
            if ("DEAD".equals(m.group(2))) {
                DEAD.add(name.toLowerCase(Locale.US));
            } else {
                DEAD.remove(name.toLowerCase(Locale.US));
            }
            // "DEAD" / "EMPTY" keep whatever class was known before.
            DungeonClass c = parseClass(m.group(2));
            if (c != null) {
                detect(name, c);
            }
        }
        if (!fromTab.isEmpty() && !new ArrayList<>(MEMBERS).equals(fromTab)) {
            MEMBERS.clear();
            MEMBERS.addAll(fromTab);
            fromTab.forEach(n -> tell(n, false));
        }
        if (fromTab.size() > 1 && !partyGone) {
            inParty = true;
        }
    }

    /**
     * Outside a dungeon SkyBlock's tab Party widget says who is in the party, whatever chat missed: a Party Finder
     * group joined with members already in it (Hypixel names only you), a party kept across a restart or a reconnect, a
     * line another feature starved. Applied when the same reading comes twice in a row (the widget lags a join by a few
     * seconds) and no party line came from chat in the last 8 s. No widget (turned off in the tab settings) = no change.
     */
    private static void readWidget(Minecraft client) {
        List<PlayerInfo> tab = com.killer560.hub.util.TabOrder.listed(client);
        for (int i = 0; i < tab.size(); i++) {
            String head = com.killer560.hub.util.TabText.plain(tab.get(i));
            if (head == null || !(head = head.strip()).startsWith("Party: ")) {
                continue;
            }
            List<String> names = new ArrayList<>();
            Matcher count = WIDGET_COUNT.matcher(head);
            if (count.matches()) {
                int n = Integer.parseInt(count.group(1));
                for (int j = i + 1; j < tab.size() && names.size() < n; j++) {
                    String row = com.killer560.hub.util.TabText.plain(tab.get(j));
                    Matcher m = row == null ? null : WIDGET_MEMBER.matcher(row);
                    if (m == null || !m.matches()) {
                        break;
                    }
                    names.add(m.group(1));
                }
                if (names.size() != n) {
                    return;
                }
            } else if (!"Party: No party".equals(head)) {
                return;
            }
            String reading = String.join(",", names);
            if (!reading.equals(lastWidget)) {
                lastWidget = reading;
                return;
            }
            if (System.currentTimeMillis() - chatChangeMs < 8000L) {
                return;
            }
            if (names.isEmpty()) {
                if (inParty || !MEMBERS.isEmpty()) {
                    leftParty();
                }
            } else {
                inParty = true;
                if (!new ArrayList<>(MEMBERS).equals(names)) {
                    MEMBERS.clear();
                    MEMBERS.addAll(names);
                    TOLD.removeIf(told -> names.stream().noneMatch(told::equalsIgnoreCase)); // left while chat missed it
                    names.forEach(n -> tell(n, false));
                }
                if (leader != null && names.stream().noneMatch(leader::equalsIgnoreCase)) {
                    leader = null;
                }
            }
            return;
        }
    }

    /** You left the party while still in its dungeon: {@link #teammates()} is then only the dungeon's roster. */
    public static boolean partyGone() {
        return partyGone;
    }

    /** A party is known to exist (see {@link #inParty}). */
    public static boolean inParty() {
        return inParty;
    }

    /** The party leader as Hypixel last named them, or null when unknown or not in a party. */
    public static String leader() {
        return inParty ? leader : null;
    }

    /** True only when the leader is known and is not you; an unknown leader lets a command through. */
    public static boolean knownNotLeader() {
        String lead = leader();
        String self = selfName();
        return lead != null && self != null && !lead.equalsIgnoreCase(self);
    }

    private static String selfName() {
        Minecraft client = Minecraft.getInstance();
        return client.player == null ? null : client.player.getGameProfile().name();
    }

    /** You left, were kicked, or the party ended (not a reconnect, which only forgets): the class you picked for yourself
     *  and the Leap Order layout reset, and only now. */
    private static void leftParty() {
        boolean was = inParty;
        clearAll();
        partyGone = true;
        if (was) {
            ClassOverrides.store().resetForLeftParty();
        }
    }

    /** No party: leave, kick, disband, or the tab widget saying none. */
    private static void clearAll() {
        MEMBERS.clear();
        CHAT_NAMES.clear();
        LEFT_NAMES.clear();
        TOLD.clear();
        inParty = false;
        leader = null;
    }

    /** Forgets the party: a new connection, where nothing said before it can be trusted. */
    static void clearParty() {
        clearAll();
        CLASSES.clear();
        DEAD.clear();
        readingList = false;
        partyGone = false;
        wasInDungeon = false;
        selfLevel = 0;
        mageCut = -1;
        lastWidget = null;
    }

    private static DungeonClass parseClass(String raw) {
        return raw == null ? null : "Berserk".equalsIgnoreCase(raw) ? DungeonClass.BERSERKER : DungeonClass.byName(raw);
    }

    private static void add(String name) {
        add(name, false);
    }

    private static void add(String name, boolean joined) {
        inParty = true;
        partyGone = false;
        CHAT_NAMES.put(name.toLowerCase(Locale.US), name);
        LEFT_NAMES.remove(name.toLowerCase(Locale.US));
        if (!isMember(name)) {
            MEMBERS.add(name);
        }
        tell(name, joined);
    }

    public static boolean isMember(String name) {
        return MEMBERS.stream().anyMatch(existing -> existing.equalsIgnoreCase(name));
    }

    private static void remove(String name) {
        if (LEFT_NAMES.size() < 64) {
            LEFT_NAMES.add(name.toLowerCase(Locale.US));
        }
        TOLD.remove(name.toLowerCase(Locale.US));
        MEMBERS.removeIf(existing -> existing.equalsIgnoreCase(name));
        CHAT_NAMES.remove(name.toLowerCase(Locale.US));
    }

    /** Called once a leap menu's slots have settled - the heads in it are definitely teammates, and the order they
     *  come in is Hypixel's own leap menu order (container slot order), which the Leap Order editor lays its spots
     *  out in. Remembered (and persisted) so the editor's spots start where the real menu puts them. */
    public static void noteTeammates(List<String> namesInSlotOrder) {
        // Normalized here, not at the call sites: the fast-leap path hands over raw head names ("[MVP+] Name"), which would
        // enter MEMBERS as a second, never-matching teammate and make the two paths disagree about the stored order.
        List<String> names = namesInSlotOrder.stream().map(PartyTracker::leapIgn).filter(n -> !n.isEmpty()).toList();
        if (names.isEmpty()) {
            return;
        }
        names.forEach(PartyTracker::add);
        ClassOverrides.store().setLastLeapOrder(names);
    }

    /** The IGN at the end of a leap-menu head name (rank prefix and formatting dropped), else the plain name. */
    private static String leapIgn(String raw) {
        String plain = ChatObserver.strip(raw);
        Matcher m = LEAP_HEAD_IGN.matcher(plain);
        return m.find() ? m.group(1) : plain;
    }

    /** Teammates in the order the real Spirit Leap menu last showed them (anyone it hasn't shown yet keeps Hypixel's
     *  listing order, after the ones it has). The Leap Order editor fills its 4 spots from this, so an untouched
     *  layout matches the live menu instead of being one position out. */
    public static List<String> teammatesInLeapOrder() {
        List<String> remaining = teammates();
        List<String> order = ClassOverrides.store().lastLeapOrder();
        if (order.isEmpty()) {
            return remaining;
        }
        List<String> out = new ArrayList<>(remaining.size());
        for (String wanted : order) {
            for (int i = 0; i < remaining.size(); i++) {
                if (remaining.get(i).equalsIgnoreCase(wanted)) {
                    out.add(remaining.remove(i));
                    break;
                }
            }
        }
        out.addAll(remaining);
        return out;
    }

    /** Party members Hypixel's chat named (real names, never a nick from the tab list), you included when it listed you. */
    public static List<String> chatNames() {
        return new ArrayList<>(CHAT_NAMES.values());
    }

    /** Whether {@link #teammates} would hold anyone, without building it. */
    public static boolean hasTeammates() {
        Minecraft client = Minecraft.getInstance();
        String self = client.player == null ? null : client.player.getGameProfile().name();
        for (String n : MEMBERS) {
            if (self == null || !n.equalsIgnoreCase(self)) {
                return true;
            }
        }
        return false;
    }

    /** Everyone known to be in your party except you, in Hypixel's listing order. */
    public static List<String> teammates() {
        Minecraft client = Minecraft.getInstance();
        String self = client.player == null ? null : client.player.getGameProfile().name();
        return MEMBERS.stream().filter(n -> self == null || !n.equalsIgnoreCase(self)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    /** True while the dungeon tab list shows this teammate as dead. */
    public static boolean isDead(String name) {
        return name != null && DEAD.contains(name.toLowerCase(Locale.US));
    }

    private static ItemStack lastFirst;
    private static boolean lastHaunt;

    /** Whether you are dead: the tab list says so, or hotbar slot 1 is the ghost's "Haunt" item. Route features ask it every
     *  tick: the item name is read again only when slot 1 holds a different stack. */
    public static boolean selfDead(Minecraft client) {
        if (client.player == null) {
            return true;
        }
        if (isDead(client.player.getGameProfile().name())) {
            return true;
        }
        ItemStack first = client.player.getInventory().getItem(0);
        if (first != lastFirst) {
            lastFirst = first;
            lastHaunt = !first.isEmpty() && first.getHoverName().getString().contains("Haunt");
        }
        return lastHaunt;
    }

    /** A sim teammate's class while the sim runs, else null (set by the sim). */
    private static java.util.function.Function<String, DungeonClass> simClass = name -> null;

    public static void simClasses(java.util.function.Function<String, DungeonClass> sim) {
        simClass = sim;
    }

    /** A teammate's class: the mod-wide manual override for that IGN when set ({@link ClassOverrides}), else what the
     *  dungeon tab list / Party Finder showed. Every class reader goes through here, so one override fixes all of them. */
    public static DungeonClass classOf(String name) {
        if (name == null) return null;
        DungeonClass tab = CLASSES.get(name.toLowerCase(Locale.US));
        if (tab == null) tab = simClass.apply(name);
        return tab != null && name.equalsIgnoreCase(selfName()) ? tab : ClassOverrides.classOf(name, tab);
    }

    /** What the dungeon tab list / Party Finder said this teammate is, ignoring any manual override (null = nothing yet).
     *  The Leap Order's class wizard pre-fills from this. */
    public static DungeonClass detectedClassOf(String name) {
        return name == null ? null : CLASSES.get(name.toLowerCase(Locale.US));
    }

    /** What an item ability cooldown is multiplied by: 1 unless you are a Mage in a dungeon. A Mage gets 25% plus 1% per
     *  two class levels off, 50% plus the same when the only Mage; Hypixel's own run-start figure wins when it was said. */
    public static double mageCooldownMultiplier() {
        if (!DungeonState.isInDungeon() || selfClass() != DungeonClass.MAGE) {
            return 1.0;
        }
        int cut = mageCut;
        if (cut < 0) {
            long mages = MEMBERS.stream().filter(n -> detectedClassOf(n) == DungeonClass.MAGE).count();
            cut = (mages <= 1 ? 50 : 25) + selfLevel / 2;
        }
        return 1.0 - cut / 100.0;
    }

    /** Ticks from one use of an item ability to the next: its cooldown after the Mage cut, and two more, since a use that
     *  reaches the server a moment early is refused and lost. */
    public static int ticksToNextUse(int cooldownTicks) {
        return (int) Math.ceil(cooldownTicks * mageCooldownMultiplier()) + 2;
    }

    /** Roman ("XLII") or decimal class level from the tab list, else 0. */
    private static int parseLevel(String text) {
        if (text.chars().allMatch(Character::isDigit)) {
            return text.length() > 3 ? 0 : Integer.parseInt(text);
        }
        int total = 0;
        int prev = 0;
        for (int i = text.length() - 1; i >= 0; i--) {
            int v = switch (Character.toUpperCase(text.charAt(i))) {
                case 'I' -> 1;
                case 'V' -> 5;
                case 'X' -> 10;
                case 'L' -> 50;
                case 'C' -> 100;
                default -> -1;
            };
            if (v < 0) {
                return 0;
            }
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }

    /** Your own class: what the tab list / Hypixel showed for you (a Leap Order pick on your own name no longer
     *  overrides it), else your own pick, else null. */
    public static DungeonClass selfClass() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return null;
        }
        String me = client.player.getGameProfile().name();
        DungeonClass seen = detectedClassOf(me);
        return seen != null ? seen : classOf(me);
    }

    /** Records a detected class; a stale Leap Order pick on your own name that disagrees is dropped so it never comes back. */
    private static void detect(String name, DungeonClass cls) {
        CLASSES.put(name.toLowerCase(Locale.US), cls);
        if (name.equalsIgnoreCase(selfName()) && ClassOverrides.has(name) && ClassOverrides.store().pickOf(name) != cls) {
            ClassOverrides.clear(name);
        }
    }

    /** The class you play next as Hypixel last announced it (its class menu, a Party Finder group, the dungeon's
     *  pre-start line), or null when none has been seen; kept across restarts. */
    public static DungeonClass selectedClass() {
        return ClassOverrides.store().lastSelectedClass();
    }
}
