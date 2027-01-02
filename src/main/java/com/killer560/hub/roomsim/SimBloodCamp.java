package com.killer560.hub.roomsim;

import com.killer560.hub.bloodcamp.BloodCampData;
import com.killer560.hub.bloodcamp.BloodMobNames;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.ModLog;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;
import java.util.List;
import java.util.Random;

/**
 * The Watcher's blood camp in the sim's Blood room (Sim Settings "Watcher Blood Camp", default OFF; OFF keeps the
 * five-second stand-in in {@code BossPortal}). Server thread, every tick. Skulls fly 16.1 blocks (first wave) or 11.9
 * (later) along the path {@code BloodCampFeature} predicts and land as blood mobs, unhittable until
 * {@link BloodCampData#fastWatcherMoveTicks}. Timing, counts and looks are recorded ones; docs/SIM.md lists the unknown.
 */
public final class SimBloodCamp {

    private static final Logger LOGGER = ModLog.get("killer560smod-sim");

    // Recorded medians, in ticks after the greeting line.
    private static final int[] FIRST_TRIPS = {121, 161, 201, 250};
    private static final int FIRST_FLIGHT = 77;
    private static final int LATER_START = 166;
    private static final int LATER_FLIGHT = 39;
    /** Ticks between a later departure and the next beyond the flight there, by mobs then alive (0..8+). */
    private static final int[] DWELL = {35, 27, 25, 19, 20, 17, 19, 13, 13};
    private static final int PASS_DELAY = 10;
    private static final int KILL_LINE_DELAY = 14;
    private static final int ENOUGH_DELAY = 45;
    private static final double ENOUGH_CHANCE = 0.11;
    /** No summon or kill line sooner than this after his last line. */
    private static final int LINE_GAP = 40;
    /** Chance a departure has a summon line: the first wave by trip, then every later one. */
    private static final double[] SUMMON_CHANCE = {0.38, 0.19, 0.18, 0.23};
    private static final double LATER_SUMMON_CHANCE = 0.5;
    private static final double KILL_LINE_CHANCE = 0.45;
    // The Watcher flies in straight lines at 0.6 blocks a tick, turning at most 35 degrees a tick, and stays 18 ticks.
    private static final double SPEED = 0.6;
    private static final float TURN = 35f;
    private static final int HOVER = 18;
    /** His feet above the room-center height: at rest, and above a skull's stand at a case (1 block in front of it). */
    private static final double REST_HEIGHT = 3;
    private static final double CASE_HEIGHT = 1;
    /** The Watchful Eyes (Floor IV on): blocks beside him and above his feet. */
    private static final double EYE_OUT = 1.65;
    private static final double EYE_UP = 0.5;
    // Real camps: a skull stops 3.6 above the floor (2.6 above center.y), its mob appears 2 above that and drops.
    private static final double END_HEIGHT = 2.6;
    private static final double MOB_ABOVE = 2;

    private static final String AS_I_FORESAW = "Ah, we meet again. As I foresaw...";
    /** Greeting per floor (index 0 = Entrance); F3 and F6 are not recorded. Master III on greets as {@link #AS_I_FORESAW}. */
    private static final String[] GREETINGS = {
            "Congratulations, you made it through the Entrance.", "Ah, you've finally arrived.", "Ah, we meet again...",
            "So you made it this far... interesting.", AS_I_FORESAW, AS_I_FORESAW, "Oh.. hello?", AS_I_FORESAW};
    /** The longer openings of the first floors: {tick, line}. */
    private static final Object[][][] INTROS = {
            {{62, "I have been watching you closely..."}, {124, "Unfortunately, for now, this is the end of the road."},
                    {214, "I sense many dead spirits eager to return to the living.."}, {290, "I will bring some of them back. Watch this."}},
            {{63, "I have been watching you closely since we last met."}, {124, "I don't know if you are ready for what's behind this door."},
                    {207, "So I will decide if you are strong enough."}},
            {{84, "I have done some experiments to develop new abilities for my Skulls."}, {166, "Let's see how you handle this!"}}};
    private static final String[] SUMMONS = {"This guy looks like a fighter.", "Go and live again!", "You'll do.",
            "Go, fight!", "Hmmm... this one!"};
    private static final String[] KILLS = {"I'm impressed.", "That one was weak anyway.", "Aw, I liked that one.",
            "Very nice.", "Not bad."};

    private static final String[] AFFIXES = {"Golden", "Healthy", "Boomer", "Stealth", "Stormy", "Speedy", ""};
    private static final int[] F7_AFFIXES = {168, 165, 146, 124, 116, 115, 58};
    private static final int[] M7_AFFIXES = {44, 90, 62, 34, 69, 62, 1};
    private static final int[] F5_AFFIXES = {11, 0, 0, 8, 0, 0, 0};
    private static final int[] NO_AFFIXES = {0, 0, 0, 0, 0, 0, 1};
    private static final int[] UNKNOWN_AFFIXES = {0, 0, 1, 0, 0, 0, 3};
    private static final Item[] WEAPONS = {Items.GOLDEN_AXE, Items.GOLDEN_SWORD, Items.IRON_AXE, Items.STONE_SWORD,
            Items.DIAMOND_AXE, Items.IRON_SWORD, Items.BOW};
    private static final int[] WEAPON_ODDS = {610, 578, 577, 562, 548, 523, 49};
    private static final Item[] CHESTS = {Items.IRON_CHESTPLATE, Items.CHAINMAIL_CHESTPLATE, Items.LEATHER_CHESTPLATE};
    private static final int[] CHEST_ODDS = {1608, 1550, 538};
    private static final Item[] LEGS_WORN = {Items.LEATHER_LEGGINGS, Items.CHAINMAIL_LEGGINGS, Items.IRON_LEGGINGS};
    private static final int[] LEG_ODDS = {1660, 1042, 1035};
    private static final Item[] BOOTS = {Items.LEATHER_BOOTS, Items.IRON_BOOTS, Items.CHAINMAIL_BOOTS};
    private static final int[] BOOT_ODDS = {1617, 1038, 1013};

    /** What a landed mob is: its tag's name, what it wears, and whether it is a giant or unseen. */
    record Look(String tag, boolean giant, boolean invisible, Map<EquipmentSlot, ItemStack> gear) {
    }

    private static final class Trip {
        final ArmorStand skull;
        final String skin;
        final Look look;
        int start = Integer.MAX_VALUE;
        final int flight;
        final double distance;
        Vec3 from;
        Vec3 to;
        Entity mob;
        Entity tag;
        boolean killed;
        double floor;
        double fallSpeed;
        /** Boomer affix: drops a lit TNT where it dies. */
        boolean boomer;
        PrimedTnt tnt;

        Trip(ArmorStand skull, String skin, Look look, int flight, double distance) {
            this.skull = skull;
            this.skin = skin;
            this.look = look;
            this.flight = flight;
            this.distance = distance;
        }
    }

    /** One straight flight of the Watcher: from, to, the tick he leaves and the tick he arrives, his yaw on the way. */
    private record Leg(Vec3 from, Vec3 to, int depart, int arrive, float yaw) {
    }

    private static final List<Leg> LEGS = new ArrayList<>();
    private static int legIndex;
    private static int killLineAt = -1;
    private static int enoughAt = -1;
    private static int lastLine;
    private static int firstCount;
    private static int moveLine;
    private static Object[][] intro;
    /** Ticks until the camp starts after the blood door opened, or 0. */
    private static int doorWait;
    /** The tick he is on while he drifts back after the pass line, or -1. */
    private static int drift = -1;
    private static ServerBossEvent bar;
    private static Entity[] eyes = new Entity[0];
    private static Random lineRng;
    private static String mapCode = "";
    /** Ticks since the greeting, or -1 before the camp started. */
    private static int tick = -1;
    private static int killable;
    private static int passAt = -1;
    private static boolean done;
    private static Vec3 center;
    private static Entity watcher;
    private static Random rng;
    private static final List<Trip> TRIPS = new ArrayList<>();
    /** -1 draws the recorded affixes; a testkit value makes one trip in boomerEvery a Boomer (0 = none) and the rest plain. */
    private static int boomerEvery = -1;
    private static final int BOOM_FUSE = 60;
    private static final double BOOM_REACH = 5.0;
    private static final String[] BOOM_DAMAGE = {"16,200", "17,280", "19,440"};
    private static int booms, boomHits;
    /** The room's chunks, kept loaded: an unloaded entity chunk comes back with new ids and stalls the camp. */
    private static int forcedX = Integer.MIN_VALUE, forcedZ;

    private SimBloodCamp() {
    }

    static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            try {
                serverTick(server);
            } catch (RuntimeException e) {
                LOGGER.error("[Sim] blood camp tick threw", e);
            }
        });
    }

    /** Testkit: {tick, trips sent, mobs landed, mobs killed, total, done ? 1 : 0}; tick -1 before it started. */
    public static int[] state() {
        int sent = 0, landed = 0, killed = 0;
        for (Trip t : TRIPS) {
            if (t.to != null) sent++;
            if (t.mob != null) landed++;
            if (t.killed) killed++;
        }
        return new int[]{tick, sent, landed, killed, TRIPS.size(), done ? 1 : 0};
    }

    /** Testkit: one trip in {@code every} is a Boomer from the next camp on (1 = all, 0 = none). */
    public static void setBoomerEvery(int every) {
        boomerEvery = every;
    }

    /** Testkit: {Boomer trips this camp, their TNTs gone off, players they hit}. */
    public static int[] boomerState() {
        int n = 0;
        for (Trip t : TRIPS) {
            if (t.boomer) n++;
        }
        return new int[]{n, booms, boomHits};
    }

    /** Testkit: each trip's {fromX, fromY, fromZ, toX, toY, toZ} once it has left its case. */
    public static List<double[]> paths() {
        List<double[]> out = new ArrayList<>();
        for (Trip t : TRIPS) {
            if (t.to != null) out.add(new double[]{t.from.x, t.from.y, t.from.z, t.to.x, t.to.y, t.to.z});
        }
        return out;
    }

    /** Testkit: the landed mobs still alive (to hit them), as entity ids on the server. */
    public static List<Integer> liveMobIds() {
        List<Integer> out = new ArrayList<>();
        for (Trip t : TRIPS) {
            if (t.mob != null && !t.killed) out.add(t.mob.getId());
        }
        return out;
    }

    /** {@code SimDoors}: the camp starts two ticks after the blood door opens. Any thread. */
    static void onBloodDoorOpened(MinecraftServer server) {
        if (server != null) server.execute(() -> doorWait = 2);
    }

    /** Testkit: {the Watcher's x, y, z} relative to the room center block's corner-to-middle, or null with no Watcher. */
    public static double[] watcherOffset() {
        Entity w = watcher;
        Vec3 c = center;
        return w == null || c == null ? null : new double[]{w.getX() - c.x, w.getY() - c.y, w.getZ() - c.z};
    }

    /** Testkit: each trip's tag name as it will land, in trip order. */
    public static List<String> tags() {
        List<String> out = new ArrayList<>();
        for (Trip t : TRIPS) out.add(t.look.tag());
        return out;
    }

    /** The center block of the room cell holding (x, z) at room-center height, or null when the grid is unknown. */
    public static BlockPos roomCenterAt(int x, int z) {
        BlockPos origin = DungeonLayout.cellCenter(0);
        int step = DungeonLayout.cellCenter(1).getX() - origin.getX();
        if (step == 0) return null;
        int gx = 2 * Math.floorDiv(x - origin.getX() + step, 2 * step);
        int gz = 2 * Math.floorDiv(z - origin.getZ() + step, 2 * step);
        return DungeonLayout.cellCenter(gx, gz);
    }

    private static void serverTick(MinecraftServer server) {
        Minecraft client = Minecraft.getInstance();
        if (client.getSingleplayerServer() != server || !SimState.isActive()) return;
        String code = SimState.mapCode();
        if (code == null) code = "";
        if (!code.equals(mapCode)) {
            reset(server.overworld());
            mapCode = code;
        }
        boolean on = SimMenuPrefs.cached().bloodCamp && SimState.canAct(client) && SimState.isGeneratedFloor();
        if (!on) {
            doorWait = 0;
            if (tick >= 0) {
                LOGGER.info("[Sim] blood camp switched off mid-camp: cleared");
                reset(server.overworld());
            }
            return;
        }
        ServerLevel level = server.overworld();
        if (tick < 0) {
            if (done) {
                if (drift >= 0) moveWatcher(++drift);
                return;
            }
            if (doorWait > 0 && --doorWait == 0) {
                BlockPos c = bloodCenter();
                if (c != null) start(server, level, c, "the blood door");
                return;
            }
            // Not before GO: he still stands where Blood was while the next floor is built.
            if (!SimRun.hasStarted()) return;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!SimMiniboss.isPlaced(p) && "Blood".equals(SimState.roomNameAt(p.getBlockX(), p.getBlockZ()))) {
                    BlockPos c = roomCenterAt(p.getBlockX(), p.getBlockZ());
                    if (c != null) start(server, level, c, p.getGameProfile().name());
                    break;
                }
            }
            return;
        }
        tick++;
        for (Object[] line : intro) {
            if (tick == (int) line[0]) say(server, (String) line[1]);
        }
        if (tick == moveLine) say(server, "Let's see how you can handle this.");
        if (tick == killable) {
            for (Trip t : TRIPS) {
                if (t.mob != null) com.killer560.hub.compat.McEntities.setInvulnerable(t.mob, false);
            }
        }
        moveWatcher(tick);
        int down = 0;
        for (int i = 0; i < TRIPS.size(); i++) {
            Trip t = TRIPS.get(i);
            if (tick == t.start) depart(server, i);
            fly(level, t);
            if (t.mob != null && !t.killed && (t.mob.isRemoved() || !t.mob.isAlive())) {
                t.killed = true;
                if (t.tag != null) t.tag.discard();
                if (killLineAt < 0 && lineRng.nextDouble() < KILL_LINE_CHANCE) killLineAt = tick + KILL_LINE_DELAY;
                if (t.boomer) {
                    t.tnt = new PrimedTnt(level, t.mob.getX(), t.mob.getY(), t.mob.getZ(), null);
                    t.tnt.setFuse(BOOM_FUSE);
                    level.addFreshEntity(t.tnt);
                }
            }
            fall(t);
            boom(server, level, t);
            if (t.killed) down++;
        }
        if (down == TRIPS.size() && down > 0 && passAt < 0) {
            passAt = tick + PASS_DELAY;
            killLineAt = -1; // the last kill gets the pass line instead
            enoughAt = -1;
        }
        if (bar != null) {
            bar.setProgress(1f - down / (float) Math.max(1, TRIPS.size()));
            if (tick % 20 == 0) server.getPlayerList().getPlayers().forEach(bar::addPlayer);
        }
        if (tick == killLineAt) {
            killLineAt = -1;
            if (tick - lastLine >= LINE_GAP) say(server, KILLS[lineRng.nextInt(KILLS.length)]);
        }
        if (tick == enoughAt) say(server, "That will be enough for now.");
        if (tick == passAt) {
            say(server, "You have proven yourself. You may pass.");
            LOGGER.info("[Sim] blood camp cleared {} ticks after the greeting ({} mobs)", tick, TRIPS.size());
            done = true;
            drift = tick;
            if (watcher != null) {
                legIndex = LEGS.size();
                addLeg(watcher.position(), rest(), tick + 1);
            }
            if (bar != null) bar.removeAllPlayers();
            bar = null;
            tick = -1;
            forceChunks(server.overworld(), 0, 0, false);
        }
    }

    /** A skull leaves its case: the line he may say with it, and where he goes next. */
    private static void depart(MinecraftServer server, int i) {
        double chance = i < firstCount ? SUMMON_CHANCE[Math.min(i, SUMMON_CHANCE.length - 1)] : LATER_SUMMON_CHANCE;
        if (lineRng.nextDouble() < chance && tick - lastLine >= LINE_GAP) {
            say(server, SUMMONS[lineRng.nextInt(SUMMONS.length)]);
        }
        if (i == TRIPS.size() - 1) {
            if (lineRng.nextDouble() < ENOUGH_CHANCE) enoughAt = tick + ENOUGH_DELAY;
        } else if (i >= firstCount) {
            int alive = 0;
            for (Trip t : TRIPS) {
                if (t.to != null && !t.killed) alive++;
            }
            int dwell = DWELL[Math.min(alive, DWELL.length - 1)];
            Vec3 from = hover(TRIPS.get(i)), to = hover(TRIPS.get(i + 1));
            int arrive = addLeg(from, to, tick + Math.max(0, dwell - 8));
            TRIPS.get(i + 1).start = arrive + Math.min(8, dwell);
        }
    }

    /** The Blood room's center block, found without a player in it. */
    private static BlockPos bloodCenter() {
        for (int gx = 0; gx <= 10; gx += 2) {
            for (int gz = 0; gz <= 10; gz += 2) {
                BlockPos c = DungeonLayout.cellCenter(gx, gz);
                if ("Blood".equals(SimState.roomNameAt(c.getX(), c.getZ()))) return c;
            }
        }
        return null;
    }

    private static void start(MinecraftServer server, ServerLevel level, BlockPos c, String by) {
        doorWait = 0;
        rng = new Random(mapCode.hashCode());
        lineRng = new Random(mapCode.hashCode() * 31L + 11);
        center = new Vec3(c.getX() + 0.5, c.getY(), c.getZ() + 0.5);
        String floor = SimState.floorLabel();
        char last = floor.isEmpty() ? 'E' : floor.charAt(floor.length() - 1);
        int n = last >= '1' && last <= '7' ? last - '0' : 0;
        boolean master = floor.startsWith("M");
        killable = BloodCampData.fastWatcherMoveTicks(floor);
        // The first floors talk longer and send later; master mode does not.
        int low = master ? 7 : n;
        int[] first = low == 0 ? new int[]{393, 424, 466, 501} : low == 1 ? new int[]{334, 374, 431, 476}
                : low == 2 ? new int[]{275, 318, 376, 419, 468} : FIRST_TRIPS;
        moveLine = low == 0 ? 564 : low == 1 ? 520 : low == 2 ? 542 : low == 4 ? 314 : low == 5 ? 302 : 307;
        intro = low < INTROS.length ? INTROS[low] : new Object[0][];
        List<double[]> cases = cases(level, c);
        java.util.Collections.shuffle(cases, rng);
        List<String> skins = BloodCampData.bloodMobSkins();
        Random boomRng = new Random(mapCode.hashCode() * 31L + 7);
        booms = 0;
        boomHits = 0;
        int total = Math.min(cases.size(), 8 + n);
        firstCount = Math.min(first.length, total);
        for (int i = 0; i < total; i++) {
            double[] at = cases.get(i);
            String skin = skins.get(rng.nextInt(skins.size()));
            boolean early = i < firstCount;
            Look look = look(boomRng, n, master);
            Trip t = new Trip(SimMobs.spawnBloodSkull(level, at[0], at[1], at[2], skin), skin, look,
                    early ? FIRST_FLIGHT : LATER_FLIGHT, early ? 16.1 : 11.9);
            if (early) t.start = first[i];
            t.boomer = look.tag().startsWith("Boomer ");
            TRIPS.add(t);
        }
        plan();
        Vec3 rest = rest();
        watcher = SimMobs.spawnWatcher(level, rest.x, rest.y, rest.z, BloodCampData.watcherSkin());
        // Spawned right after him: BloodCampFeature knows the eyes by their ids and their name.
        eyes = n >= 4 ? SimMobs.spawnWatchfulEyes(level, rest.x, rest.y, rest.z) : new Entity[0];
        moveEyes();
        bar = new ServerBossEvent(java.util.UUID.randomUUID(), Component.literal("The Watcher"),
                BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
        server.getPlayerList().getPlayers().forEach(bar::addPlayer);
        forceChunks(level, c.getX() >> 4, c.getZ() >> 4, true);
        tick = 0;
        killLineAt = -1;
        enoughAt = -1;
        say(server, master && n >= 3 ? AS_I_FORESAW : GREETINGS[n]);
        LOGGER.info("[Sim] blood camp started on {} by {}: {} mobs, killable {} ticks after the greeting, center {}", floor,
                by, total, killable, c.toShortString());
    }

    /** One mob's affix, name, health, gear and kind, at the recorded rates. */
    private static Look look(Random r, int n, boolean master) {
        String affix;
        if (boomerEvery >= 0) {
            affix = boomerEvery > 0 && r.nextInt(boomerEvery) == 0 ? "Boomer" : "";
        } else {
            int[] odds = n == 7 ? (master ? M7_AFFIXES : F7_AFFIXES) : n == 5 && !master ? F5_AFFIXES
                    : n <= 4 ? NO_AFFIXES : UNKNOWN_AFFIXES;
            affix = AFFIXES[weighted(r, odds)];
        }
        boolean giant = n == 7 && r.nextDouble() < (master ? 0.016 : 0.022);
        List<String> names = BloodMobNames.names();
        String name = giant ? "Giant" : names.get(r.nextInt(names.indexOf("Wandering Soul")));
        Map<EquipmentSlot, ItemStack> gear = new EnumMap<>(EquipmentSlot.class);
        boolean gold = affix.equals("Golden");
        gear.put(EquipmentSlot.MAINHAND, new ItemStack(giant ? Items.DIAMOND_SWORD : WEAPONS[weighted(r, WEAPON_ODDS)]));
        gear.put(EquipmentSlot.CHEST, new ItemStack(giant ? Items.DIAMOND_CHESTPLATE : gold ? Items.GOLDEN_CHESTPLATE : CHESTS[weighted(r, CHEST_ODDS)]));
        gear.put(EquipmentSlot.LEGS, new ItemStack(giant ? Items.DIAMOND_LEGGINGS : gold ? Items.GOLDEN_LEGGINGS : LEGS_WORN[weighted(r, LEG_ODDS)]));
        gear.put(EquipmentSlot.FEET, new ItemStack(giant ? Items.DIAMOND_BOOTS : gold ? Items.GOLDEN_BOOTS : BOOTS[weighted(r, BOOT_ODDS)]));
        if (giant) gear.put(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        else if (gold) gear.put(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
        else if (affix.equals("Boomer")) gear.put(EquipmentSlot.HEAD, new ItemStack(Items.PAPER));
        String hp = health(n, master, giant, affix.equals("Healthy"));
        return new Look((affix.isEmpty() ? "" : affix + " ") + name + " " + hp, giant, affix.equals("Stealth"), gear);
    }

    /** The health a blood mob's tag reads on that floor; "1" where none is recorded (any hit kills either way). */
    private static String health(int n, boolean master, boolean giant, boolean healthy) {
        if (n == 7) {
            if (giant) return master ? (healthy ? "520M" : "400M") : (healthy ? "19.5M" : "15M");
            return master ? (healthy ? "7.8M" : "6M") : (healthy ? "325k" : "250k");
        }
        if (master) return n == 3 ? "1M" : n == 4 ? "1.5M" : "1";
        return n == 0 ? "15,000" : n == 1 ? "18,000" : n == 2 ? "34,000" : n == 5 ? "60,000" : "1";
    }

    private static int weighted(Random r, int[] odds) {
        int total = 0;
        for (int o : odds) total += o;
        int roll = r.nextInt(total);
        int i = 0;
        while (roll >= odds[i]) roll -= odds[i++];
        return i;
    }

    private static Vec3 rest() {
        return new Vec3(center.x, center.y + REST_HEIGHT, center.z);
    }

    /** Where he waits at a trip's case: a block in front of it. */
    private static Vec3 hover(Trip t) {
        Vec3 c = t.to == null ? t.skull.position() : t.from;
        boolean xWall = Math.abs(c.x - center.x) > Math.abs(c.z - center.z);
        return new Vec3(c.x + (xWall ? Math.signum(center.x - c.x) : 0), c.y + CASE_HEIGHT,
                c.z + (xWall ? 0 : Math.signum(center.z - c.z)));
    }

    /** The flights known at the start: the first wave's cases by their ticks, the center for the move line, the first later case. */
    private static void plan() {
        LEGS.clear();
        legIndex = 0;
        Vec3 at = rest();
        int free = 0;
        for (int i = 0; i < firstCount; i++) {
            Trip t = TRIPS.get(i);
            Vec3 hover = hover(t);
            int arrive = addLeg(at, hover, Math.max(free, t.start - travel(at, hover)));
            t.start = Math.max(t.start, arrive);
            if (i + 1 < firstCount && TRIPS.get(i + 1).start < t.start) TRIPS.get(i + 1).start = t.start + 1;
            at = hover;
            free = t.start + HOVER;
        }
        if (firstCount >= TRIPS.size()) return;
        Vec3 mid = rest();
        // Far cases send the fourth skull late, and the real line waits for him to be back.
        moveLine = Math.max(moveLine, free + travel(at, mid));
        free = addLeg(at, mid, Math.max(free, moveLine - travel(at, mid)));
        Trip next = TRIPS.get(firstCount);
        Vec3 hover = hover(next);
        int arrive = addLeg(mid, hover, Math.max(free, moveLine + LATER_START - travel(mid, hover)));
        next.start = Math.max(moveLine + LATER_START, arrive);
    }

    private static int travel(Vec3 a, Vec3 b) {
        return (int) Math.ceil(a.distanceTo(b) / SPEED);
    }

    /** Adds a flight leaving on {@code depart}; returns its arrival tick. */
    private static int addLeg(Vec3 from, Vec3 to, int depart) {
        int arrive = depart + travel(from, to);
        LEGS.add(new Leg(from, to, depart, arrive, (float) Math.toDegrees(Math.atan2(-(to.x - from.x), to.z - from.z))));
        return arrive;
    }

    /** Moves the Watcher along his current flight (nothing while he waits), his eyes with him. */
    private static void moveWatcher(int now) {
        if (watcher == null || watcher.isRemoved()) return;
        while (legIndex < LEGS.size()) {
            Leg l = LEGS.get(legIndex);
            if (now < l.depart()) return;
            double f = l.arrive() <= l.depart() ? 1 : Math.min(1, (now - l.depart()) / (double) (l.arrive() - l.depart()));
            watcher.setPos(l.from().x + (l.to().x - l.from().x) * f, l.from().y + (l.to().y - l.from().y) * f,
                    l.from().z + (l.to().z - l.from().z) * f);
            float yaw = Mth.approachDegrees(watcher.getYRot(), l.yaw(), TURN);
            watcher.setYRot(yaw);
            watcher.setYHeadRot(yaw);
            moveEyes();
            if (f < 1) return;
            legIndex++;
        }
    }

    /** {eye, its name stand, eye, its name stand}: one each side of him. */
    private static void moveEyes() {
        if (watcher == null) return;
        double rad = Math.toRadians(watcher.getYRot());
        for (int i = 0; i + 1 < eyes.length; i += 2) {
            int side = i == 0 ? 1 : -1;
            double x = watcher.getX() + side * EYE_OUT * Math.cos(rad), z = watcher.getZ() + side * EYE_OUT * Math.sin(rad);
            double y = watcher.getY() + EYE_UP;
            eyes[i].setPos(x, y, z);
            eyes[i + 1].setPos(x, y + eyes[i].getBbHeight() + 0.1, z);
        }
    }

    /** The display cases: one wall pair holds three columns, the other two; the layout whose spots stand on a cauldron wins. */
    private static List<double[]> cases(ServerLevel level, BlockPos c) {
        List<double[]> best = null;
        int bestScore = -1;
        for (boolean swap : new boolean[]{false, true}) {
            List<double[]> out = new ArrayList<>();
            int score = 0;
            for (int s = -1; s <= 1; s += 2) {
                for (int along : new int[]{-4, 0, 4}) addColumn(out, c, swap ? along : s * 12, swap ? s * 12 : along);
                for (int along : new int[]{-9, 9}) addColumn(out, c, swap ? s * 12 : along, swap ? along : s * 12);
            }
            for (double[] p : out) {
                if (level.getBlockState(BlockPos.containing(p[0], p[1], p[2])).is(Blocks.CAULDRON)) score++;
            }
            if (score > bestScore) {
                bestScore = score;
                best = out;
            }
        }
        return best;
    }

    private static void addColumn(List<double[]> out, BlockPos c, int dx, int dz) {
        for (double dy : new double[]{1.75, 5.75, 9.75}) {
            out.add(new double[]{c.getX() + dx + 0.5, c.getY() + dy, c.getZ() + dz + 0.5});
        }
    }

    /** A trip's flight: leaves the case on its start tick in a straight line, lands as its mob on the last. */
    private static void fly(ServerLevel level, Trip t) {
        if (t.mob != null || tick < t.start || t.skull.isRemoved()) return;
        if (t.to == null) {
            t.from = t.skull.position();
            t.to = landing(level, t.from, t.distance);
        }
        int step = tick - t.start;
        if (step < t.flight) {
            Vec3 at = t.from.lerp(t.to, step / (double) t.flight);
            t.skull.setPos(at.x, at.y, at.z);
            return;
        }
        t.skull.discard();
        float yaw = (float) Math.toDegrees(Math.atan2(-(center.x - t.to.x), center.z - t.to.z));
        Entity[] made = SimMobs.spawnBloodMob(level, t.to.x, t.to.y + MOB_ABOVE, t.to.z, t.skin, t.look, yaw);
        t.floor = floorUnder(level, t.to);
        t.mob = made[0];
        t.tag = made[1];
        com.killer560.hub.compat.McEntities.setInvulnerable(t.mob, tick < killable);
    }

    /** Where a trip ends: {@code distance} from its case toward a spot near the room's center, in the air. */
    private static Vec3 landing(ServerLevel level, Vec3 from, double distance) {
        double tx = center.x + rng.nextDouble() * 8 - 4, tz = center.z + rng.nextDouble() * 8 - 4;
        double hx = tx - from.x, hz = tz - from.z, hl = Math.sqrt(hx * hx + hz * hz);
        hx /= hl;
        hz /= hl;
        Vec3 to = null;
        for (double y = center.y + END_HEIGHT; y <= center.y + END_HEIGHT + 3; y += 1) {
            double v = Math.max(-distance, Math.min(distance, from.y - y));
            double h = Math.sqrt(distance * distance - v * v);
            to = new Vec3(from.x + hx * h, from.y - v, from.z + hz * h);
            BlockPos feet = BlockPos.containing(to);
            if (level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) {
                return to;
            }
        }
        return to;
    }

    /** The top of the first solid block under {@code from}: where a mob dropped there stops. */
    private static double floorUnder(ServerLevel level, Vec3 from) {
        for (BlockPos p = BlockPos.containing(from); p.getY() >= center.y - 3; p = p.below()) {
            var shape = level.getBlockState(p).getCollisionShape(level, p);
            if (!shape.isEmpty()) return p.getY() + shape.max(Direction.Axis.Y);
        }
        return center.y - 1;
    }

    /** A landed mob and its tag drop with vanilla gravity (a no-AI mob never falls by itself). */
    private static void fall(Trip t) {
        if (t.mob == null || t.killed || t.mob.getY() <= t.floor) return;
        t.fallSpeed = (t.fallSpeed - 0.08) * 0.98;
        double y = Math.max(t.floor, t.mob.getY() + t.fallSpeed);
        t.mob.setPos(t.mob.getX(), y, t.mob.getZ());
        t.tag.setPos(t.mob.getX(), y + t.mob.getBbHeight() + 0.1, t.mob.getZ());
    }

    /** A Boomer's TNT going off: removed the tick before vanilla would blow it (no block damage), with sound and chat line. */
    private static void boom(MinecraftServer server, ServerLevel level, Trip t) {
        if (t.tnt == null || t.tnt.isRemoved()) {
            t.tnt = null;
            return;
        }
        if (t.tnt.getFuse() > 1) return;
        Vec3 at = t.tnt.position();
        t.tnt.discard();
        t.tnt = null;
        booms++;
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER, at.x, at.y, at.z, 1, 0, 0, 0, 0);
        level.playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(),
                net.minecraft.sounds.SoundSource.HOSTILE, 1f, 0.698f);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            double dx = p.getX() - at.x, dz = p.getZ() - at.z;
            if (dx * dx + dz * dz >= BOOM_REACH * BOOM_REACH || Math.abs(p.getY() - at.y) > 4) continue;
            boomHits++;
            p.sendSystemMessage(Component.literal(bare(t) + " 'sploded on you for "
                    + BOOM_DAMAGE[boomHits % BOOM_DAMAGE.length] + "!").withStyle(ChatFormatting.RED));
            LOGGER.info("[Sim] {} TNT hit {} at {} blocks", bare(t), p.getGameProfile().name(), String.format("%.2f", Math.sqrt(dx * dx + dz * dz)));
        }
    }

    /** The tag name without its health. */
    private static String bare(Trip t) {
        return t.look.tag().substring(0, t.look.tag().lastIndexOf(' '));
    }

    private static void say(MinecraftServer server, String line) {
        lastLine = tick;
        SimCoop.broadcast(server, Component.literal("[BOSS] The Watcher").withStyle(ChatFormatting.RED)
                .append(Component.literal(": " + line).withStyle(ChatFormatting.WHITE)));
    }

    /** Forces the 3 x 3 chunks around (cx, cz) on, or releases the ones it forced and the floor does not keep. */
    private static void forceChunks(ServerLevel level, int cx, int cz, boolean on) {
        if (!on && forcedX == Integer.MIN_VALUE) return;
        if (!on) {
            cx = forcedX;
            cz = forcedZ;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (on || !SimMobFloor.keepsChunk(cx + dx, cz + dz)) level.setChunkForced(cx + dx, cz + dz, on);
            }
        }
        forcedX = on ? cx : Integer.MIN_VALUE;
        forcedZ = cz;
    }

    static void reset(ServerLevel level) {
        for (Trip t : TRIPS) {
            if (!t.skull.isRemoved()) t.skull.discard();
            if (t.mob != null && !t.mob.isRemoved()) t.mob.discard();
            if (t.tag != null && !t.tag.isRemoved()) t.tag.discard();
            if (t.tnt != null && !t.tnt.isRemoved()) t.tnt.discard();
        }
        if (watcher != null && !watcher.isRemoved()) watcher.discard();
        for (Entity e : eyes) {
            if (!e.isRemoved()) e.discard();
        }
        eyes = new Entity[0];
        if (bar != null) bar.removeAllPlayers();
        bar = null;
        doorWait = 0;
        drift = -1;
        TRIPS.clear();
        LEGS.clear();
        forceChunks(level, 0, 0, false);
        watcher = null;
        tick = -1;
        passAt = -1;
        done = false;
    }
}
