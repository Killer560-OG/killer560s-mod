package com.killer560.hub.mobesp;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.MobStyle;
import com.killer560.hub.cheatutils.WitherEspFeature;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Dungeon Mob Highlight: starred mobs, bats, Wither Highlight (both builds, never through walls) and Wither ESP (cheat,
 * through walls, wins when both are on), each with its own color ({@link MobEspConfig}). The optional Tracer goes to each
 * highlighted wither's hitbox center.
 * <p>
 * Hypixel puts a starred mob's "✯ ... ❤" name on an invisible armor stand, so each stand maps to the mob at id
 * {@code standId - 1} (Withermancers {@code - 3}), else the first valid entity in the stand's box shifted 1 block down;
 * player-model minibosses are matched by name. Bats: a visible, alive, non-passenger {@link Bat} whose max health isn't 6.
 * Styles: Outline Box / Filled Box ({@link EspRenderer}) or Glow (vanilla's outline via the cheatutils
 * {@code WitherGlow*Mixin}s, so no entity data is mutated).
 * <p>
 * Legit: a target shows only with a clear {@code Level#clip} line of sight, and boxes are depth-tested. Through Walls
 * (cheat only) skips both for starred mobs and bats. Starred mobs have no range or room limit; bats are chosen by Range or,
 * with Room Scoped, by the player's current room plus a margin ({@link #currentRoomBox}).
 */
public final class MobEspFeature {

    private static final String STAR = "✯";
    private static final String HEART = "❤";
    private static final Set<String> MINIBOSS_NAMES = Set.of(
            "Shadow Assassin", "Lost Adventurer", "Frozen Adventurer", "Diamond Guy", "King Midas");

    /** A player-model dungeon miniboss's name (Shadow Assassin, Lost Adventurer...). */
    public static boolean isMinibossName(String name) {
        return MINIBOSS_NAMES.contains(name);
    }

    /** Everything a box target needs; glow targets only need the color. */
    record Box(int argb, MobStyle style, boolean throughWalls) {
    }

    /** Entity id -> box spec, rebuilt every client tick; read by the render callback. */
    private static volatile Map<Integer, Box> boxTargets = Map.of();
    /** Entity id -> ARGB for the targets whose style is Glow; read by the glow mixins. */
    private static volatile Map<Integer, Integer> glowTargets = Map.of();
    /** Entity id -> ARGB for Wither ESP targets that also get a tracer line (a Glow style needs a tracer too). */
    private static volatile Map<Integer, Integer> tracerTargets = Map.of();
    /** Starred name-tag armor stand id -> resolved real mob id (resolved once own cache). */
    private static final Map<Integer, Integer> standToMob = new HashMap<>();
    private static Object lastLevel = null;

    /**
     * Line-of-sight cache: {@code hasLineOfSight} is a full {@code Level#clip} voxel walk, so each entity's raycast is
     * refreshed every {@link #LOS_REFRESH_TICKS} ticks, staggered by entity id. Value packs {@code tick << 1 | result}.
     */
    private static final Map<Integer, Long> losCache = new HashMap<>();
    private static final int LOS_REFRESH_TICKS = 4;
    private static long tickCounter = 0;

    /** Room Scoped box cache - only rebuilt when the room, the margin or the scan snapshot actually changes. */
    private static DungeonLayout cachedLayout = null;
    private static int cachedRoom = -1;
    private static double cachedRoomMargin = -1.0;
    private static AABB cachedRoomBox = null;

    private MobEspFeature() {
    }

    public static void register() {
        EspRenderer.init();
        LiveMapFeature.addScanConsumer("MobHighlight", MobEspFeature::readsRooms);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("MobEspFeature", client -> tick()));
        GhostMobs.register();
        LevelRenderEvents.COLLECT_SUBMITS.register(MobEspFeature::render);
    }

    /** Hide Ghost Mobs and Fels go by cleared rooms, starred mobs by the room's name and Include Next Rooms, Room Scoped bats by its walls. */
    private static boolean readsRooms() {
        MobEspConfig cfg = MobEspConfig.getInstance();
        return cfg.isHideGhostMobs() || cfg.getStarredMobsRaw() || cfg.getFelSkullsRaw() || cfg.getBatsRaw() && cfg.isRoomScoped();
    }

    /** Testkit: entity id -> ARGB of every box target drawn this tick (glow targets included). */
    public static Map<Integer, Integer> drawnColors() {
        Map<Integer, Integer> out = new HashMap<>();
        boxTargets.forEach((id, b) -> out.put(id, b.argb()));
        out.putAll(glowTargets);
        return out;
    }

    /** Stream Safe this tick: boxes, tracers and glow (as outline boxes) go to the capture-hidden overlay. */
    private static volatile boolean streamSafe;

    /** Stream Safe: the targets in sight, which the legit build would show, so they also stay in the frame. */
    private static volatile Set<Integer> inSight = Set.of();
    private static final Set<Integer> FOUND_SIGHT = new HashSet<>();

    /** Glow mixin hook: whether this entity should get the vanilla glow outline. */
    public static boolean shouldGlow(Entity entity) {
        GlowSet set = glowSet; // per entity per frame: a binary search over ints, no boxed id
        return entity != null && set.ids.length != 0 && java.util.Arrays.binarySearch(set.ids, entity.getId()) >= 0
                && !com.killer560.hub.util.HighlightSuppression.iced.test(entity);
    }

    /** Glow mixin hook: the ARGB outline color for this entity, or null if Dungeon Mob Highlight isn't glowing it. */
    public static Integer glowColor(Entity entity) {
        GlowSet set = glowSet;
        if (entity == null || set.ids.length == 0 || com.killer560.hub.util.HighlightSuppression.iced.test(entity)) return null;
        int i = java.util.Arrays.binarySearch(set.ids, entity.getId());
        return i >= 0 ? set.colors[i] : null;
    }

    /** {@link #glowTargets} as sorted entity ids and colors, published with it: the glow hooks run per entity per frame,
     *  so they search ints instead of a boxed-key map. */
    private record GlowSet(int[] ids, Integer[] colors) {
    }

    private static final GlowSet NO_GLOW = new GlowSet(new int[0], new Integer[0]);
    private static volatile GlowSet glowSet = NO_GLOW;

    private static GlowSet glowSetOf(Map<Integer, Integer> targets) {
        if (targets.isEmpty()) return NO_GLOW;
        int[] ids = new int[targets.size()];
        int n = 0;
        for (Integer id : targets.keySet()) {
            ids[n++] = id;
        }
        java.util.Arrays.sort(ids);
        Integer[] colors = new Integer[ids.length];
        for (int i = 0; i < ids.length; i++) {
            colors[i] = targets.get(ids[i]);
        }
        return new GlowSet(ids, colors);
    }

    private static void tick() {
        MobEspConfig cfg = MobEspConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        tickCounter++;
        streamSafe = cfg.isStreamSafe();
        if (client.level != lastLevel) {
            // Entity ids restart on a new server, so a dungeon -> dungeon warp would otherwise keep stale ids.
            lastLevel = client.level;
            standToMob.clear();
            KNOWN_STARRED.clear();
            MINI_HOME.clear();
            STAIRS_UPPER.clear();
            UPPER_SPOTS.clear();
            PREDICTED_FELS.clear();
            STARRED_ROOMS.clear();
            MIMIC_CHESTS_SPENT.clear();
            NAMES.clear();
            chestTargets = List.of();
            losCache.clear();
            invalidateLayout();
            NextRooms.reset();
            clearTargets();
        }
        if ((tickCounter & 63L) == 0L && !NAMES.isEmpty()) {
            NAMES.keySet().removeIf(Entity::isRemoved);
        }
        boolean hasWorld = client.level != null && client.player != null;
        // Cheapest gates first: a disabled feature must not reach DungeonState/LiveMap at all.
        boolean anyRaw = (cfg.getStarredMobsRaw() || cfg.getBatsRaw() || cfg.getBloodMobsRaw() || cfg.getWithersRaw()
                || cfg.getWitherHighlightRaw() || cfg.getFelSkullsRaw() || cfg.getMimicRaw())
                && com.killer560.hub.util.SkyblockGate.allows();
        if (!hasWorld || !anyRaw) {
            if (!boxTargets.isEmpty() || !glowTargets.isEmpty() || !tracerTargets.isEmpty()) {
                standToMob.clear();
                losCache.clear();
                clearTargets();
            }
            return;
        }
        boolean inDungeon = DungeonState.isInDungeon();
        boolean inBoss = DungeonModel.isInBoss();
        boolean wantStars = cfg.isStarredMobsEnabled() && inDungeon && !inBoss;
        boolean wantBats = cfg.isBatsEnabled() && inDungeon && !inBoss;
        boolean wantFels = cfg.isFelSkullsEnabled() && inDungeon && !inBoss;
        boolean wantMimic = cfg.isMimicEnabled() && inDungeon && !inBoss;
        // Fel Skulls are predicted from where the starred mobs are, so the starred stands are read for either.
        boolean readStars = wantStars || wantFels;
        // Blood Mobs: the Watcher's mobs, by identity (BloodCampFeature tracks them), drawn like starred mobs but with no
        // Range or Room Scoped limit.
        Set<Integer> bloodIds = cfg.isBloodMobsEnabled() && inDungeon && !inBoss
                && com.killer560.hub.modules.Modules.installed("bloodcamp")
                ? com.killer560.hub.bloodcamp.BloodCampFeature.bloodMobIds() : Set.of();
        boolean wantBlood = !bloodIds.isEmpty();
        boolean witherActive = (cfg.getWithersRaw() || cfg.getWitherHighlightRaw())
                && WitherEspFeature.isWitherBossActive(client) && cfg.isWitherBossOn(
                        com.killer560.hub.fastleap.Floor7Tracker.currentPhase().ordinal() - 1);
        boolean wantWitherEsp = witherActive && cfg.isWithersEnabled();
        // Wither ESP wins when both are on - otherwise the same wither is drawn twice.
        boolean wantWitherHighlight = witherActive && !wantWitherEsp && cfg.isWitherHighlightEnabled();

        if (!readStars) {
            standToMob.clear();
            KNOWN_STARRED.clear();
        }
        if (!wantMimic && !chestTargets.isEmpty()) {
            chestTargets = List.of();
        }
        if (!readStars && !wantBats && !wantBlood && !wantWitherEsp && !wantWitherHighlight && !wantMimic) {
            losCache.clear();
            clearTargets();
            return;
        }

        boolean throughWalls = cfg.isThroughWalls();
        MobStyle style = cfg.getStyle();
        Vec3 eye = client.player.getEyePosition();
        // Room Scoped replaces Range entirely for bats; if the room isn't known yet (map not
        // scanned, or standing off the grid) fall back to Range rather than showing nothing.
        AABB roomBox = wantBats && cfg.isRoomScoped()
                ? currentRoomBox(client, cfg.getRoomMargin()) : null;
        double rangeSq = roomBox != null ? Double.MAX_VALUE : cfg.getRange() * cfg.getRange();

        // One Tracer setting for both wither modes: the ESP draws it to every highlighted wither, the legit highlight only to
        // one that passed the line-of-sight test in accept().
        boolean witherTracer = (wantWitherEsp || wantWitherHighlight) && cfg.isWitherTracerEnabled();

        // Reused every tick, and published below only when they differ from what is drawn.
        Map<Integer, Box> foundBoxes = FOUND_BOXES;
        Map<Integer, Integer> foundGlows = FOUND_GLOWS;
        Map<Integer, Integer> foundTracers = FOUND_TRACERS;
        foundBoxes.clear();
        foundGlows.clear();
        foundTracers.clear();
        FOUND_SIGHT.clear();
        int stars = 0;
        int starredColor = com.killer560.hub.gui.ThemeAccent.orDefault(cfg.getStarredColor(), MobEspConfig.DEFAULT_STARRED_COLOR);
        int bats = 0;
        List<ArmorStand> felSkullsSeen = FEL_SKULLS_SEEN;
        List<Entity> mimicsSeen = MIMICS_SEEN;
        felSkullsSeen.clear();
        mimicsSeen.clear();
        int withers = 0;
        int bloodDrawn = 0;
        boolean nextRooms = wantStars && cfg.isNextRooms();
        if (nextRooms) {
            NextRooms.update();
        }

        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity == client.player || GhostMobs.hidden(entity)) continue;
            if (wantBlood && bloodIds.contains(entity.getId())) {
                // A Floor VII giant's eye can sit above the Blood Room's ceiling while its body is in view, so without ESP
                // a blood mob also counts as seen when the middle of its box is.
                boolean seen = throughWalls || hasLineOfSight(client, eye, entity)
                        || hasLineOfSightTo(client, eye, entity, entity.getBoundingBox().getCenter(), BODY_LOS_KEY);
                if (seen && accept(client, eye, entity, Double.MAX_VALUE, null, true, style, throughWalls,
                        foundBoxes, foundGlows, cfg.getBloodColor())) {
                    bloodDrawn++;
                }
                continue;
            }
            if (witherActive && entity instanceof WitherBoss && WitherEspFeature.isRealWither(entity)) {
                // Both wither modes ignore Range and Room Scoped; Wither ESP is also always through walls.
                boolean espMode = wantWitherEsp;
                if (!espMode && !wantWitherHighlight) continue;
                // The same color in both modes.
                int color = cfg.getWitherHighlightColor();
                boolean wallsOk = espMode;
                if (accept(client, eye, entity, Double.MAX_VALUE, null, wallsOk, espMode ? style : cfg.getWitherHighlightStyle(), wallsOk,
                        foundBoxes, foundGlows, color)) {
                    withers++;
                    if (witherTracer) {
                        foundTracers.put(entity.getId(), color);
                    }
                }
            } else if (wantBats && entity instanceof Bat bat) {
                if (isSecretBat(bat) && accept(client, eye, bat, rangeSq, roomBox, throughWalls, style,
                        throughWalls, foundBoxes, foundGlows, cfg.getBatColor())) {
                    bats++;
                }
            } else if (readStars && entity instanceof ArmorStand stand) {
                // A dungeon room is full of unnamed decoration stands; only those can be Fel skulls.
                if (!stand.hasCustomName()) {
                    if (wantFels && isFelSkull(client, stand)) {
                        felSkullsSeen.add(stand);
                    }
                    continue;
                }
                String name = starredName(stand);
                if (name == null) continue;
                Entity mob = resolveMob(client, stand, name);
                if (mob != null && (GhostMobs.hidden(mob) || ignoredMiniboss(client, mob))) continue;
                if (mob != null) {
                    rememberStarred(mob);
                }
                // Starred mobs ignore Range and Room Scoped: all of them are drawn until they die, wherever they are.
                // Line of sight still applies.
                if (wantStars && mob != null && accept(client, eye, mob, Double.MAX_VALUE, null, throughWalls, style,
                        throughWalls, foundBoxes, foundGlows, starredColor)) {
                    stars++;
                }
            } else if (readStars && entity instanceof Player p && isMiniboss(client, p)) {
                rememberStarred(p);
                if (wantStars && accept(client, eye, p, Double.MAX_VALUE, null, throughWalls, style, throughWalls,
                        foundBoxes, foundGlows, starredColor)) {
                    stars++;
                }
            } else if (wantMimic && entity instanceof net.minecraft.world.entity.monster.zombie.Zombie z && z.isBaby()
                    && z.isAlive() && !z.isRemoved()) {
                mimicsSeen.add(z);
            } else if (nextRooms && isValidMob(client, entity) && entity.isAlive() && NextRooms.starred(client, entity)
                    && !ignoredMiniboss(client, entity)
                    && accept(client, eye, entity, Double.MAX_VALUE, null, throughWalls, style, throughWalls,
                            foundBoxes, foundGlows, starredColor)) {
                // A mob of the next room whose name tag is not here yet: drawn, never remembered as starred.
                stars++;
            }
        }
        // Keep only stands still on the client under a starred name.
        if (!standToMob.isEmpty()) {
            standToMob.keySet().removeIf(MobEspFeature::notStarredStand);
        }
        if (readStars) {
            // Starred mobs whose name-tag stand the client no longer has: servers keep stands loaded for a shorter range
            // than mobs, so a mob 1.5-2 room tiles away stays while its star does not. A mob once seen starred stays starred.
            stars += rememberedStarred(client, eye, wantStars, throughWalls, style, foundBoxes, foundGlows,
                    starredColor);
        }
        if (wantFels) {
            fels(client, eye, felSkullsSeen, throughWalls, style, foundBoxes, foundGlows, cfg.getFelColor());
        } else if (!PREDICTED_FELS.isEmpty()) {
            PREDICTED_FELS.clear();
        }
        if (wantMimic) {
            mimics(client, eye, mimicsSeen, throughWalls, style, foundBoxes, foundGlows, cfg.getMimicColor());
        }
        // A target that FAILED the raycast must keep its cached "not visible" answer, or the expensive case would
        // never be cached at all - so prune by age instead of by what got accepted this tick.
        if ((tickCounter & 63L) == 0L) {
            losCache.values().removeIf(v -> tickCounter - (v >>> 1) > 100L);
        }

        if (!foundBoxes.equals(boxTargets)) {
            boxTargets = Map.copyOf(foundBoxes);
        }
        // The Mob styles are drawn on the models. Under Stream Safe only a target in sight is, depth tested like the legit build.
        MODEL.clear();
        if (style.model() || cfg.getWitherHighlightStyle().model()) {
            float width = cfg.getLineWidth();
            for (Map.Entry<Integer, Box> e : foundBoxes.entrySet()) {
                Box b = e.getValue();
                boolean walls = b.throughWalls();
                if (b.style().model() && !(streamSafe && walls && !FOUND_SIGHT.contains(e.getKey()))) {
                    MODEL.put(e.getKey(), b.argb(), b.style(), walls && !streamSafe, width);
                }
            }
        }
        boolean sightChanged = !FOUND_SIGHT.equals(inSight);
        if (sightChanged) {
            inSight = Set.copyOf(FOUND_SIGHT);
        }
        // Under Stream Safe only the targets in sight keep the vanilla glow.
        if (sightChanged || !foundGlows.equals(glowTargets) || streamSafe != glowSafe) {
            Map<Integer, Integer> glows = Map.copyOf(foundGlows);
            Map<Integer, Integer> inFrame = glows;
            if (streamSafe) {
                inFrame = new HashMap<>(glows);
                inFrame.keySet().retainAll(inSight);
            }
            glowSafe = streamSafe;
            glowSet = glowSetOf(inFrame);
            glowTargets = glows;
        }
        if (!foundTracers.equals(tracerTargets)) {
            tracerTargets = Map.copyOf(foundTracers);
        }
    }

    /** Whether {@link #glowSet} was last built for Stream Safe. Client thread. */
    private static boolean glowSafe;

    /** Client-thread scratch for {@link #tick}. */
    private static final List<ArmorStand> FEL_SKULLS_SEEN = new java.util.ArrayList<>();
    private static final List<Entity> MIMICS_SEEN = new java.util.ArrayList<>();
    private static final Map<Integer, Box> FOUND_BOXES = new LinkedHashMap<>();
    private static final Map<Integer, Integer> FOUND_GLOWS = new LinkedHashMap<>();
    private static final Map<Integer, Integer> FOUND_TRACERS = new LinkedHashMap<>();

    /**
     * The room the player stands in, from the live scanned dungeon: {@link DungeonLayout#current()}, {@code roomAtWorld}
     * and the room's even tiles (each 32x32 around {@link DungeonLayout#cellCenter}), inflated by {@code margin}. Vertically
     * unbounded: rooms stack over several floors.
     *
     * @return the box, or null when the room isn't known yet (the caller falls back to Range).
     */
    private static AABB currentRoomBox(Minecraft client, double margin) {
        DungeonLayout layout = DungeonLayout.current();
        if (layout != cachedLayout) {
            cachedLayout = layout;
            cachedRoom = -1;
            cachedRoomBox = null;
        }
        int room = layout.roomAtWorld(client.player.getX(), client.player.getZ());
        if (room < 0 || room >= layout.roomCount()) return null;
        if (room == cachedRoom && margin == cachedRoomMargin && cachedRoomBox != null) return cachedRoomBox;
        int[] tiles = layout.tiles(room);
        if (tiles == null || tiles.length == 0) return null;
        double minX = Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (int tile : tiles) {
            BlockPos centre = DungeonLayout.cellCenter(tile);
            minX = Math.min(minX, centre.getX() - 16.0);
            minZ = Math.min(minZ, centre.getZ() - 16.0);
            maxX = Math.max(maxX, centre.getX() + 16.0);
            maxZ = Math.max(maxZ, centre.getZ() + 16.0);
        }
        cachedRoom = room;
        cachedRoomMargin = margin;
        // y 0..255, the same vertically-unbounded room box SecretWaypointsFeature's mimic check builds.
        cachedRoomBox = new AABB(minX - margin, 0.0, minZ - margin, maxX + margin, 255.0, maxZ + margin);
        return cachedRoomBox;
    }

    private static void invalidateLayout() {
        cachedLayout = null;
        cachedRoom = -1;
        cachedRoomBox = null;
    }

    /**
     * @param rangeSq      squared range limit, or {@code Double.MAX_VALUE} when the target ignores Range
     * @param roomBox      Room Scoped box the target must sit inside, or null for range-based selection
     * @param skipRaycast  true to accept without a line-of-sight check (through-walls modes only)
     */
    private static boolean accept(Minecraft client, Vec3 eye, Entity target, double rangeSq, AABB roomBox,
                                  boolean skipRaycast, MobStyle as, boolean noDepth,
                                  Map<Integer, Box> foundBoxes, Map<Integer, Integer> foundGlows, int color) {
        Integer id = target.getId(); // boxed once
        if (target.isRemoved() || foundBoxes.containsKey(id) || foundGlows.containsKey(id)) return false;
        // Cheap rejections first, so the raycast below only ever runs for a target that could actually be shown.
        if (roomBox != null) {
            if (!roomBox.contains(target.getX(), target.getY(), target.getZ())) return false;
        } else if (target.distanceToSqr(client.player) > rangeSq) {
            return false;
        }
        if (!skipRaycast && !hasLineOfSight(client, eye, target)) return false;
        if (streamSafe && (!noDepth || hasLineOfSight(client, eye, target))) FOUND_SIGHT.add(id);
        if (as == MobStyle.GLOW) {
            foundGlows.put(id, color);
        } else {
            Box box = lastBox;
            if (box == null || box.argb() != color || box.style() != as || box.throughWalls() != noDepth) {
                box = lastBox = new Box(color, as, noDepth);
            }
            foundBoxes.put(id, box);
        }
        return true;
    }

    /** Testkit: hitboxes drawn since boot (a mob drawn on its model gets none). */
    public static long boxesDrawn() { return drawnBoxes; }
    private static long drawnBoxes;

    /** One box moved by (dx, dy, dz) in {@code style}'s fill and outline, into the through-walls or the depth-tested lists. */
    private static void addBox(MobStyle style, boolean walls, AABB bb, double dx, double dy, double dz,
                               float r, float g, float b, float a) {
        drawnBoxes++;
        if (style.fill) {
            (walls ? FILL_WALLS : FILL_DEPTH).add(bb.minX + dx, bb.minY + dy, bb.minZ + dz, bb.maxX + dx, bb.maxY + dy,
                    bb.maxZ + dz, r, g, b, a * 0.35f);
        }
        if (style.outline) {
            (walls ? LINE_WALLS : LINE_DEPTH).add(bb.minX + dx, bb.minY + dy, bb.minZ + dz, bb.maxX + dx, bb.maxY + dy,
                    bb.maxZ + dz, r, g, b, a);
        }
    }

    /** The last box spec handed out: every target of one kind shares one, so a tick allocates none. Client thread. */
    private static Box lastBox;

    private static void render(LevelRenderContext context) {
        Map<Integer, Box> current = boxTargets;
        Map<Integer, Integer> tracers = tracerTargets;
        List<ChestBox> chests = chestTargets;
        Minecraft client = Minecraft.getInstance();
        boolean safe = streamSafe;
        Map<Integer, Integer> glows = safe ? glowTargets : Map.of();
        if ((current.isEmpty() && tracers.isEmpty() && chests.isEmpty() && glows.isEmpty()) || client.level == null
                || client.player == null) return;
        if (safe && !com.killer560.hub.util.StreamSafeOverlay.begin(context)) return;
        MobEspConfig renderCfg = MobEspConfig.getInstance();
        float lineWidth = renderCfg.getLineWidth();
        float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        if (!tracers.isEmpty()) {
            // WorldRenderUtils.tracerOrigin reads the camera directly: the player's eye position lags a tick behind it
            // (same as DoorKeysFeature's tracer).
            Vec3 eyes = WorldRenderUtils.tracerOrigin(context);
            float thickness = renderCfg.getWitherTracerThickness();
            for (Map.Entry<Integer, Integer> target : tracers.entrySet()) {
                Entity entity = client.level.getEntity(target.getKey());
                if (!WorldRenderUtils.boxable(entity)) continue;
                // Aim at the hitbox center rather than the feet: a wither's box is 3.5 blocks tall and a line to
                // its origin reads as pointing at the floor underneath it.
                Vec3 lerped = entity.getPosition(partialTick);
                Vec3 centre = entity.getBoundingBox().move(lerped.subtract(entity.position())).getCenter();
                if (safe) {
                    int argb = target.getValue() >>> 24 == 0 ? target.getValue() | 0xFF000000 : target.getValue();
                    com.killer560.hub.util.StreamSafeOverlay.line(eyes.x, eyes.y, eyes.z, centre.x, centre.y, centre.z,
                            argb, thickness);
                }
                if (!safe || inSight.contains(target.getKey())) {
                    EspRenderer.tracer(context, eyes, centre, target.getValue(), thickness, true);
                }
            }
        }
        // Every box into four reusable lists (fill / outline x depth-tested / through walls), each drawn with ONE call.
        FILL_DEPTH.clear();
        FILL_WALLS.clear();
        LINE_DEPTH.clear();
        LINE_WALLS.clear();
        for (Map.Entry<Integer, Box> target : current.entrySet()) {
            Entity entity = client.level.getEntity(target.getKey());
            if (!WorldRenderUtils.boxable(entity) || com.killer560.hub.util.HighlightSuppression.iced.test(entity)) continue;
            Box box = target.getValue();
            boolean walls = box.throughWalls();
            // A Mob style is drawn on the model; its hitbox stands in on the Stream Safe overlay and for an invisible mob.
            boolean onModel = !box.style().hitbox(entity);
            if (onModel && !(safe && walls)) continue;
            // entity.getBoundingBox().move(entity.getPosition(partialTick).subtract(entity.position())), without the
            // three allocations.
            double dx = net.minecraft.util.Mth.lerp(partialTick, entity.xo, entity.getX()) - entity.getX();
            double dy = net.minecraft.util.Mth.lerp(partialTick, entity.yo, entity.getY()) - entity.getY();
            double dz = net.minecraft.util.Mth.lerp(partialTick, entity.zo, entity.getZ()) - entity.getZ();
            AABB bb = entity.getBoundingBox();
            int argb = box.argb();
            float r = ((argb >> 16) & 0xFF) / 255f, g = ((argb >> 8) & 0xFF) / 255f, b = (argb & 0xFF) / 255f;
            float a = EspRenderer.alpha(argb);
            addBox(box.style(), walls, bb, dx, dy, dz, r, g, b, a);
            if (safe && walls && !onModel && inSight.contains(target.getKey())) addBox(box.style(), false, bb, dx, dy, dz, r, g, b, a);
        }
        for (ChestBox c : chests) {
            AABB bb = c.box();
            int argb = c.spec().argb();
            float r = ((argb >> 16) & 0xFF) / 255f, g = ((argb >> 8) & 0xFF) / 255f, b = (argb & 0xFF) / 255f;
            float a = EspRenderer.alpha(argb);
            addBox(c.spec().style(), c.spec().throughWalls(), bb, 0, 0, 0, r, g, b, a);
            if (safe && c.spec().throughWalls() && c.inSight()) addBox(c.spec().style(), false, bb, 0, 0, 0, r, g, b, a);
        }
        if (safe) {
            // Glow cannot leave the game's frame: a glowing target is outlined on the overlay instead.
            for (Map.Entry<Integer, Integer> target : glows.entrySet()) {
                Entity entity = client.level.getEntity(target.getKey());
                if (!WorldRenderUtils.boxable(entity) || com.killer560.hub.util.HighlightSuppression.iced.test(entity)) continue;
                double dx = net.minecraft.util.Mth.lerp(partialTick, entity.xo, entity.getX()) - entity.getX();
                double dy = net.minecraft.util.Mth.lerp(partialTick, entity.yo, entity.getY()) - entity.getY();
                double dz = net.minecraft.util.Mth.lerp(partialTick, entity.zo, entity.getZ()) - entity.getZ();
                AABB bb = entity.getBoundingBox();
                int argb = target.getValue();
                LINE_WALLS.add(bb.minX + dx, bb.minY + dy, bb.minZ + dz, bb.maxX + dx, bb.maxY + dy, bb.maxZ + dz,
                        ((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f, (argb & 0xFF) / 255f,
                        EspRenderer.alpha(argb));
            }
            // Only the cheat part (through walls) leaves the frame; the legit seen-mob boxes stay in it.
            FILL_WALLS.drawStreamSafe(false, 0f, 1f);
            LINE_WALLS.drawStreamSafe(true, lineWidth, 1f);
            FILL_DEPTH.drawFilled(context, EspRenderer.fillType(false));
            LINE_DEPTH.drawOutlines(context, EspRenderer.lineType(false), lineWidth);
            return;
        }
        FILL_DEPTH.drawFilled(context, EspRenderer.fillType(false));
        FILL_WALLS.drawFilled(context, EspRenderer.fillType(true));
        LINE_DEPTH.drawOutlines(context, EspRenderer.lineType(false), lineWidth);
        LINE_WALLS.drawOutlines(context, EspRenderer.lineType(true), lineWidth);
    }

    /** Render-thread scratch for {@link #render}, reused every frame. */
    private static final com.killer560.hub.util.BoxBatch FILL_DEPTH = new com.killer560.hub.util.BoxBatch();
    private static final com.killer560.hub.util.BoxBatch FILL_WALLS = new com.killer560.hub.util.BoxBatch();
    private static final com.killer560.hub.util.BoxBatch LINE_DEPTH = new com.killer560.hub.util.BoxBatch();
    private static final com.killer560.hub.util.BoxBatch LINE_WALLS = new com.killer560.hub.util.BoxBatch();

    /**
     * Every starred mob the client can see right now, whatever the ESP's own settings, range or room scope say, dead bodies
     * left standing ({@link GhostMobs#dead}) excepted: Auto Clear's target list. Client thread.
     */
    public static List<Entity> starredMobs(Minecraft client) { return starredMobs(client, null); }

    /**
     * {@link #starredMobs(Minecraft)}, also filling {@code tags} (when not null) with each mob's name tag text, whose
     * health Auto Clear's one-tap estimate reads. A miniboss found by name and no stand gets no entry.
     */
    public static List<Entity> starredMobs(Minecraft client, Map<Integer, String> tags) {
        List<Entity> out = new java.util.ArrayList<>();
        if (client.level == null || client.player == null) return out;
        Set<Integer> seen = new HashSet<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity == client.player) continue;
            Entity mob = null;
            String tag = null;
            if (entity instanceof ArmorStand stand && stand.hasCustomName()) {
                String name = starredName(stand);
                if (name != null) {
                    mob = resolveMob(client, stand, name);
                    tag = name;
                    if (mob != null && ignoredMiniboss(client, mob)) {
                        mob = null;
                    }
                }
            } else if (entity instanceof Player p && isMiniboss(client, p)) {
                mob = p;
            }
            if (mob != null && mob.isAlive() && !mob.isRemoved() && !GhostMobs.dead(mob) && seen.add(mob.getId())) {
                out.add(mob);
            }
            if (mob != null && tag != null && tags != null) {
                tags.put(mob.getId(), tag);
            }
        }
        return out;
    }

    /**
     * Each named stand's text, re-read only when its custom-name Component is a different object (the client keeps the one a
     * data packet set, so a rename is seen the tick it lands; getString() per stand per tick was costly). Pruned every
     * 64 ticks and cleared on a world change. Client thread.
     */
    private static final Map<ArmorStand, NameMemo> NAMES = new java.util.IdentityHashMap<>();
    private record NameMemo(net.minecraft.network.chat.Component source, String starred) {
    }
    private static int nameReads;

    /** The stand's "✯ ... ❤" name, or null when its name is not a starred tag (or it has none). */
    static String starredName(ArmorStand stand) {
        net.minecraft.network.chat.Component c = stand.getCustomName();
        if (c == null) return null;
        NameMemo m = NAMES.get(stand);
        if (m == null || m.source() != c) {
            String name = c.getString();
            nameReads++;
            m = new NameMemo(c, name.contains(STAR) && name.contains(HEART) ? name : null);
            NAMES.put(stand, m);
        }
        return m.starred();
    }

    private static boolean notStarredStand(Integer standId) {
        return !(Minecraft.getInstance().level.getEntity(standId) instanceof ArmorStand s) || s.isRemoved()
                || starredName(s) == null;
    }

    /** Testkit: how many stand names were read (built into a String) since the jar loaded. */
    public static int nameReadsForTest() { return nameReads; }

    private static boolean isSecretBat(Bat bat) {
        return bat.isAlive() && !bat.isPassenger() && !bat.isInvisible() && bat.getMaxHealth() != 6.0f;
    }

    private static boolean isMiniboss(Minecraft client, Player p) {
        return p != client.player && p.getUUID().version() == 2 && MINIBOSS_NAMES.contains(p.getName().getString())
                && !ignoredMini(p);
    }

    /** A miniboss (by name, any of the five) of an ignored room, however it was found: through its star stand or on its own. */
    private static boolean ignoredMiniboss(Minecraft client, Entity e) {
        return e instanceof Player p && p != client.player && p.getUUID().version() == 2
                && MINIBOSS_NAMES.contains(p.getName().getString()) && ignoredMini(p);
    }

    /** Miniboss entity id -> the room it was first seen in (its own: it spawns there). Cleared with the level. */
    private static final Map<Integer, String> MINI_HOME = new java.util.HashMap<>();

    private static final int[][] PROBES = {{0, 0}, {2, 0}, {-2, 0}, {0, 2}, {0, -2}, {4, 0}, {-4, 0}, {0, 4}, {0, -4}};

    /** The room this miniboss belongs to: where it was first seen, so one that walks into another room keeps its own. */
    private static String homeRoom(Player p) {
        String home = MINI_HOME.get(p.getId());
        // Standing on a tile edge or in a connector the map has no room for: the room is the nearest one within a few blocks
        // (a miniboss spawns inside its room), never "none", or an ignored room's miniboss is listed.
        for (int i = 0; home == null && i < PROBES.length; i++) {
            home = com.killer560.hub.dungeon.DungeonModel.roomNameAt(p.getX() + PROBES[i][0], p.getZ() + PROBES[i][1]);
        }
        if (home != null) {
            MINI_HOME.put(p.getId(), home);
        }
        return home;
    }

    /** Whether this miniboss is left alone: its first-seen room is on the list, or it is Stairs' upper one ({@link #stairsUpper}). */
    private static boolean ignoredMini(Player p) {
        String room = homeRoom(p);
        return "Stairs".equals(room) ? stairsUpper(p) : ignoresMinibossIn(room);
    }

    /** The room a miniboss in view counts for (its home room), or null when it is left alone or no room is known. */
    public static String countedMiniRoom(Player p) {
        return ignoredMini(p) ? null : homeRoom(p);
    }

    /** Stairs has two minibosses; only the lower one (y about 69) must die to clear it, never the upper (y about 83). */
    private static final double STAIRS_UPPER_MIN_Y = 80.0, STAIRS_UPPER_MAX_Y = 86.0;
    /** A mini seen again under a new entity id this close (blocks) to a known upper one's spot is that one. */
    private static final double SAME_SPOT = 3.0, SAME_ROOM = 48.0;
    /** Stairs miniboss entity id -> true when it is the upper one: decided once at first sight and kept, so one that walks or is
     *  teleported keeps its answer. Cleared with the level. */
    private static final Map<Integer, Boolean> STAIRS_UPPER = new java.util.HashMap<>();
    /** x, z of the upper ones found so far, for a mini back in view under a new id (at most a few: one per Stairs room). */
    private static final List<double[]> UPPER_SPOTS = new java.util.ArrayList<>();

    /**
     * Whether a Stairs miniboss is the upper one, by where it first stood (never by name). A height outside the upper
     * band decides lower for good; at upper height it is the upper one only where none is known yet or at a known upper spot.
     */
    private static boolean stairsUpper(Player p) {
        Boolean known = STAIRS_UPPER.get(p.getId());
        if (known != null) {
            return known;
        }
        double y = p.getY() - com.killer560.hub.secrets.DungeonState.simYOffset();   // the capture's own height: the sim floor sits higher, Hypixel at 0
        boolean upper = y >= STAIRS_UPPER_MIN_Y && y <= STAIRS_UPPER_MAX_Y;
        if (upper) {
            boolean near = false;
            boolean anyHere = false;
            for (double[] s : UPPER_SPOTS) {
                double d = Math.hypot(s[0] - p.getX(), s[1] - p.getZ());
                near |= d <= SAME_SPOT;
                anyHere |= d <= SAME_ROOM;
            }
            upper = near || !anyHere;
            if (upper && !near) {
                UPPER_SPOTS.add(new double[]{p.getX(), p.getZ()});
            }
        }
        STAIRS_UPPER.put(p.getId(), upper);
        return upper;
    }

    /** Rooms whose miniboss is never a starred mob: not shown, never a clear target. Hypixel clears these rooms with the
     *  miniboss alive, so Auto Clear ends the room at its last other starred death. Add names here. */
    private static final Set<String> MINIBOSS_IGNORED_ROOMS = Set.of("Layers", "Waterfall", "Wizard", "Balcony", "Pit", "Chambers", "Atlas", "Duncan", "Perch", "Golden Oasis",
            "Small Waterfall", "Long Hall", "Mirror");

    /** Whether {@code room}'s miniboss is left alone (always on, no setting). */
    public static boolean ignoresMinibossIn(String room) {
        return room != null && MINIBOSS_IGNORED_ROOMS.contains(room);
    }

    /** Maps a starred name-tag stand to its real mob (see this class's doc), caching a successful match. */
    static Entity resolveMob(Minecraft client, ArmorStand stand, String name) {
        Integer cached = standToMob.get(stand.getId());
        if (cached == null || cached != stand.getId() - 1) {
            int offset = name.toUpperCase(Locale.ROOT).contains("WITHERMANCER") ? 3 : 1;
            Entity byId = client.level.getEntity(stand.getId() - offset);
            if (byId != null && !(byId instanceof ArmorStand) && isValidMob(client, byId)) {
                // Also over a match by position: a tag can be here before its own mob, which then never got one.
                standToMob.put(stand.getId(), byId.getId());
                return byId;
            }
        }
        if (cached != null) {
            // A tag stays its first mob's for good: one left behind by a dead or out-of-range mob is not rematched to a nearby plain mob.
            Entity mob = client.level.getEntity(cached);
            return mob != null && !mob.isRemoved() ? mob : null;
        }

        // A fast mob outruns its tag by a block or more, so after the box under the tag comes a wider one around it.
        AABB box = stand.getBoundingBox();
        Entity mob = nearestFreeMob(client, stand, box.move(0.0, -1.0, 0.0));
        if (mob == null) {
            mob = nearestFreeMob(client, stand, box.inflate(TAG_LAG, 0.0, TAG_LAG).expandTowards(0.0, -3.0, 0.0));
        }
        if (mob != null) {
            standToMob.put(stand.getId(), mob.getId());
        }
        return mob;
    }

    /** How far a name tag may trail its mob sideways and still be matched to it. */
    private static final double TAG_LAG = 2.0;

    /** The closest living real mob inside {@code box} that no other tag has claimed and that has no tag of its own, or null. */
    private static Entity nearestFreeMob(Minecraft client, ArmorStand stand, AABB box) {
        Entity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Entity e : client.level.getEntities(stand, box, x -> !(x instanceof ArmorStand) && !(x instanceof ExperienceOrb))) {
            double d = e.distanceToSqr(stand);
            if (d < bestDist && e.isAlive() && isValidMob(client, e) && !standToMob.containsValue(e.getId())
                    && tagAfter(client, e) == null) {
                best = e;
                bestDist = d;
            }
        }
        return best;
    }

    /**
     * Whether {@code mob}'s own tag has no star ("[Lv173] Undead Skeleton 360k❤"): Hypixel spawns every dungeon mob's tag
     * right after it (a Withermancer's three ids on), so that mob is plain and never the body of a starred tag beside it.
     */
    static boolean hasPlainTag(Minecraft client, Entity mob) {
        ArmorStand tag = tagAfter(client, mob);
        return tag != null && starredName(tag) == null;
    }

    /** The name tag Hypixel spawned right after {@code mob}, or null. */
    public static ArmorStand tagAfter(Minecraft client, Entity mob) {
        return client.level.getEntity(mob.getId() + (mob instanceof WitherSkeleton ? 3 : 1)) instanceof ArmorStand s
                && s.getCustomName() != null && s.getCustomName().getString().contains(HEART) ? s : null;
    }

    /** {@code mob}'s own name tag, starred or plain, or null: the one spawned right after it, else the starred one matched to it. */
    static ArmorStand ownTag(Minecraft client, Entity mob) {
        ArmorStand tag = tagAfter(client, mob);
        if (tag != null) {
            return tag;
        }
        for (Map.Entry<Integer, Integer> m : standToMob.entrySet()) {
            if (m.getValue() == mob.getId() && client.level.getEntity(m.getKey()) instanceof ArmorStand s) {
                return s;
            }
        }
        return null;
    }

    /** Only real living, non-bat, non-wither entities (never a dropped item, projectile or you) count as a star mob. */
    private static boolean isValidMob(Minecraft client, Entity e) {
        if (!(e instanceof LivingEntity) || e instanceof Bat) return false;
        if (e == client.player || e instanceof WitherBoss || e instanceof AbstractArrow) return false;
        if (e instanceof Player p) return !p.isInvisible() && p.getUUID().version() == 2;
        return true;
    }

    /** A real block raycast from the camera to the target's eyes, refreshed at most every
     *  {@link #LOS_REFRESH_TICKS} ticks per entity and staggered by entity id (see {@link #losCache}). */
    private static boolean hasLineOfSight(Minecraft client, Vec3 eye, Entity target) {
        return hasLineOfSightTo(client, eye, target, null, 0);
    }

    /** Cache key salt for the ray to a blood mob's box center: entity ids are positive, so the salted key never meets one. */
    private static final int BODY_LOS_KEY = Integer.MIN_VALUE;

    /** {@link #hasLineOfSight} to {@code point} (null: the target's eyes, read only when the cache misses), cached under
     *  {@code target.getId() ^ keySalt}. */
    private static boolean hasLineOfSightTo(Minecraft client, Vec3 eye, Entity target, Vec3 point, int keySalt) {
        Integer id = target.getId() ^ keySalt;
        Long cached = losCache.get(id);
        if (cached != null && (tickCounter + target.getId()) % LOS_REFRESH_TICKS != 0) return (cached & 1L) != 0L;
        if (point == null) point = target.getEyePosition();
        BlockHitResult result = client.level.clip(new ClipContext(
                eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target));
        boolean visible = result.getType() == HitResult.Type.MISS;
        losCache.put(id, (tickCounter << 1) | (visible ? 1L : 0L));
        return visible;
    }


    /** Mob ids seen with a starred name tag (or a named miniboss), kept while they live; cleared with the level. */
    static final Set<Integer> KNOWN_STARRED = new HashSet<>();
    /** Fel skull stand ids predicted starred: seen within {@link #FEL_PACK_RADIUS} of a starred mob. */
    private static final Set<Integer> PREDICTED_FELS = new HashSet<>();
    /** Rooms (see {@link #roomKey}) a starred mob or a predicted Fel was ever seen in. */
    private static final Set<Long> STARRED_ROOMS = new HashSet<>();
    /** Trapped chests whose mimic has come out: no longer highlighted. */
    private static final Set<Long> MIMIC_CHESTS_SPENT = new HashSet<>();
    /** Testkit hook: rooms off the scanned map (no layout) counted as cleared. */
    static final Set<Long> TEST_CLEARED_ROOMS = new HashSet<>();
    /** How close to a starred mob a Fel skull is part of its pack: "starred mobs will spawn by each other". */
    static final double FEL_PACK_RADIUS = 6.0;

    private record ChestBox(AABB box, Box spec, boolean inSight) {
    }

    private static volatile List<ChestBox> chestTargets = List.of();
    private static long lastChestScanTick = Long.MIN_VALUE / 2;
    /** Testkit: what the Fel and Mimic passes did last tick. */
    private static final Set<Integer> LAST_FELS_DRAWN = new HashSet<>();
    private static int lastOtherFelsDrawn;

    private static void rememberStarred(Entity mob) {
        if (KNOWN_STARRED.add(mob.getId())) {
            Vec3 p = mob.position();
            STARRED_ROOMS.add(roomKey(p.x, p.z));
        }
    }

    /** Draws the remembered starred mobs this tick's stands did not already draw; forgets the dead. */
    private static int rememberedStarred(Minecraft client, Vec3 eye, boolean draw, boolean throughWalls, MobStyle style,
                                         Map<Integer, Box> foundBoxes, Map<Integer, Integer> foundGlows,
                                         int color) {
        int drawn = 0;
        Iterator<Integer> it = KNOWN_STARRED.iterator();
        while (it.hasNext()) {
            Entity mob = client.level.getEntity(it.next());
            if (mob == null || mob.isRemoved() || !mob.isAlive()) {
                it.remove();
                continue;
            }
            if (draw && !GhostMobs.hidden(mob) && accept(client, eye, mob, Double.MAX_VALUE, null, throughWalls, style, throughWalls,
                    foundBoxes, foundGlows, color)) {
                drawn++;
                rememberedDrawn++;
            }
        }
        return drawn;
    }

    private static int rememberedDrawn;

    /**
     * A dormant Fel: an unnamed armor stand wearing a skull (what the dungeon sim places, roomsim/SimMobs#spawnFel). The
     * Blood Room's flying skulls are not Fels.
     */
    static boolean isFelSkull(Minecraft client, ArmorStand stand) {
        if (stand.isRemoved() || stand.isPassenger()) return false;
        net.minecraft.world.item.ItemStack head = stand.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD);
        // A wither skeleton skull too: the sim's sleeping Fels wear it.
        if (head.isEmpty() || !(head.is(net.minecraft.world.item.Items.PLAYER_HEAD)
                || head.is(net.minecraft.world.item.Items.SKELETON_SKULL)
                || head.is(net.minecraft.world.item.Items.WITHER_SKELETON_SKULL))) {
            return false;
        }
        if (!stand.isInvisible()) return false;
        return !(com.killer560.hub.modules.Modules.installed("bloodcamp")
                && com.killer560.hub.bloodcamp.BloodCampFeature.inBloodRoomTile(stand.position()));
    }

    /**
     * A Fel skull within {@link #FEL_PACK_RADIUS} of a living starred mob is predicted starred and stays so. In a room where
     * starred mobs or predicted Fels were seen and none is left alive, every other Fel skull is drawn too (the missing star
     * is in one of them). Once the map shows the room cleared, none of its skulls is drawn.
     */
    private static void fels(Minecraft client, Vec3 eye, List<ArmorStand> skulls, boolean throughWalls, MobStyle style,
                             Map<Integer, Box> foundBoxes, Map<Integer, Integer> foundGlows, int color) {
        LAST_FELS_DRAWN.clear();
        lastOtherFelsDrawn = 0;
        List<Entity> starred = FEL_STARRED;
        starred.clear();
        for (Integer id : KNOWN_STARRED) {
            Entity e = client.level.getEntity(id);
            if (e != null && e.isAlive() && !e.isRemoved() && !GhostMobs.dead(e)) {
                starred.add(e);
            }
        }
        Set<Integer> liveSkulls = FEL_LIVE;
        liveSkulls.clear();
        for (ArmorStand s : skulls) {
            liveSkulls.add(s.getId());
            if (!PREDICTED_FELS.contains(s.getId())) {
                for (Entity m : starred) {
                    if (m.distanceToSqr(s) <= FEL_PACK_RADIUS * FEL_PACK_RADIUS) {
                        PREDICTED_FELS.add(s.getId());
                        STARRED_ROOMS.add(roomKey(s.getX(), s.getZ()));
                        LOGGER.info("[DungeonESP] Fel skull #{} predicted starred: {} blocks from starred {} #{}", s.getId(),
                                String.format(Locale.ROOT, "%.1f", Math.sqrt(m.distanceToSqr(s))), m.getType().toShortString(),
                                m.getId());
                        break;
                    }
                }
            }
        }
        PREDICTED_FELS.retainAll(liveSkulls);
        // Rooms still holding a living starred mob or a predicted Fel.
        Set<Long> busy = FEL_BUSY;
        busy.clear();
        for (Entity m : starred) {
            busy.add(roomKey(m.getX(), m.getZ()));
        }
        for (ArmorStand s : skulls) {
            if (PREDICTED_FELS.contains(s.getId())) {
                busy.add(roomKey(s.getX(), s.getZ()));
            }
        }
        for (ArmorStand s : skulls) {
            long room = roomKey(s.getX(), s.getZ());
            boolean predicted = PREDICTED_FELS.contains(s.getId());
            boolean others = !predicted && STARRED_ROOMS.contains(room) && !busy.contains(room) && !roomCleared(room);
            if (predicted && roomCleared(room)) continue;
            if ((predicted || others) && accept(client, eye, s, Double.MAX_VALUE, null, throughWalls, style,
                    throughWalls, foundBoxes, foundGlows, color)) {
                LAST_FELS_DRAWN.add(s.getId());
                if (others) {
                    lastOtherFelsDrawn++;
                }
            }
        }
    }

    /** Client-thread scratch for {@link #fels}. */
    private static final List<Entity> FEL_STARRED = new java.util.ArrayList<>();
    private static final Set<Integer> FEL_LIVE = new HashSet<>();
    private static final Set<Long> FEL_BUSY = new HashSet<>();

    /** A room id from the scanned map, or (off the map) a key for the 32x32 dungeon cell. */
    static long roomKey(double x, double z) {
        int room = DungeonLayout.current().roomAtWorld(x, z);
        if (room >= 0) return room;
        long tx = Math.round((x - DungeonModel.START_X) / 32.0);
        long tz = Math.round((z - DungeonModel.START_Z) / 32.0);
        return -1_000_000L - ((tx + 500L) * 2000L + (tz + 500L));
    }

    static boolean roomCleared(long key) {
        if (TEST_CLEARED_ROOMS.contains(key) || key < 0) return TEST_CLEARED_ROOMS.contains(key);
        DungeonLayout layout = DungeonLayout.current();
        int[] tiles = key < layout.roomCount() ? layout.tiles((int) key) : null;
        if (tiles == null) return false;
        for (int tile : tiles) {
            if (DungeonModel.isRoomCleared(tile)) return true;
        }
        return false;
    }

    /**
     * Mimic: a baby zombie and, before it comes out, the trapped chest it hides in. A chest stops being drawn once a mimic
     * has been seen beside it.
     */
    private static void mimics(Minecraft client, Vec3 eye, List<Entity> mimics, boolean throughWalls, MobStyle style,
                               Map<Integer, Box> foundBoxes, Map<Integer, Integer> foundGlows, int color) {
        lastMimicsDrawn = 0;
        for (Entity m : mimics) {
            if (accept(client, eye, m, Double.MAX_VALUE, null, throughWalls, style, throughWalls, foundBoxes,
                    foundGlows, color)) {
                lastMimicsDrawn++;
            }
        }
        long now = client.level.getGameTime();
        if (now - lastChestScanTick < 10 && now >= lastChestScanTick) return;
        lastChestScanTick = now;
        List<ChestBox> out = new java.util.ArrayList<>();
        int r = 48;
        BlockPos at = client.player.blockPosition();
        for (int cx = (at.getX() - r) >> 4; cx <= (at.getX() + r) >> 4; cx++) {
            for (int cz = (at.getZ() - r) >> 4; cz <= (at.getZ() + r) >> 4; cz++) {
                net.minecraft.world.level.chunk.ChunkAccess chunk;
                try {
                    chunk = client.level.getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
                } catch (RuntimeException e) {
                    continue;
                }
                if (!(chunk instanceof net.minecraft.world.level.chunk.LevelChunk lc)) continue;
                for (BlockPos p : lc.getBlockEntities().keySet()) {
                    if (!client.level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.TRAPPED_CHEST)) continue;
                    if (MIMIC_CHESTS_SPENT.contains(p.asLong())) continue;
                    Vec3 c = Vec3.atCenterOf(p);
                    boolean spent = false;
                    for (Entity m : mimics) {
                        if (m.position().distanceToSqr(c) <= 64.0) {
                            spent = true;
                        }
                    }
                    if (spent) {
                        MIMIC_CHESTS_SPENT.add(p.asLong());
                        LOGGER.info("[DungeonESP] mimic out of the trapped chest at {} {} {}: chest no longer drawn",
                                p.getX(), p.getY(), p.getZ());
                        continue;
                    }
                    boolean seen = throughWalls || clearTo(client, eye, c);
                    if (seen) {
                        out.add(new ChestBox(new AABB(p.getX() + 0.0625, p.getY(), p.getZ() + 0.0625, p.getX() + 0.9375,
                                p.getY() + 0.875, p.getZ() + 0.9375), new Box(color, style == MobStyle.GLOW ? MobStyle.FILLED : style, throughWalls),
                                streamSafe && (!throughWalls || clearTo(client, eye, c))));
                    }
                }
            }
        }
        chestTargets = List.copyOf(out);
    }

    private static int lastMimicsDrawn;

    private static boolean clearTo(Minecraft client, Vec3 from, Vec3 to) {
        BlockHitResult hit = client.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                client.player));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(BlockPos.containing(to));
    }


    public static int lastOtherFelsDrawn() { return lastOtherFelsDrawn; }

    public static int rememberedDrawn() { return rememberedDrawn; }

    /** Testkit: how often Include Next Rooms rebuilt its spawn spots (only on a room or layout change). */
    public static int nextRoomRebuilds() { return NextRooms.rebuilds(); }

    public static int lastMimicsDrawn() { return lastMimicsDrawn; }

    public static int chestTargetCount() { return chestTargets.size(); }

    public static void setTestRoomCleared(double x, double z, boolean cleared) {
        long key = roomKey(x, z);
        if (cleared) {
            TEST_CLEARED_ROOMS.add(key);
        } else {
            TEST_CLEARED_ROOMS.remove(key);
        }
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-mobesp");

    /** The Mob-style targets, drawn on their models. */
    private static final com.killer560.hub.util.ModelHighlights.Targets MODEL = com.killer560.hub.util.ModelHighlights.owner();

    private static void clearTargets() {
        MODEL.clear();
        chestTargets = List.of();
        boxTargets = Map.of();
        glowSet = NO_GLOW;
        glowTargets = Map.of();
        tracerTargets = Map.of();
    }
}
