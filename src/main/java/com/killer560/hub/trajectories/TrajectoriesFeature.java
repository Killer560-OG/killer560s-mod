package com.killer560.hub.trajectories;

import com.killer560.hub.autopuzzles.AutoPuzzleUtil;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.EnderpearlItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * Bow-arrow / Ender Pearl trajectory prediction: steps vanilla projectile physics (drag 0.99/tick, gravity 0.05 for
 * arrows and 0.03 for pearls) and raycasts each step with {@code Level#clip} to find the landing. Pearl velocity is a
 * flat 1.5; arrow velocity scales with draw time. Spirit Pearls are excluded. Skyblock shortbows ({@link Shortbows})
 * show their full-power path the whole time they are held, one arc per arrow; a normal bow shows only while drawn.
 * Purely visual.
 */
public final class TrajectoriesFeature {

    private static final double ARROW_DRAG = 0.99;
    private static final double ARROW_GRAVITY = 0.05;
    private static final double PEARL_DRAG = 0.99;
    private static final double PEARL_GRAVITY = 0.03;
    /** A fully drawn vanilla bow's arrow speed (power 1.0 x 3.0), which every shortbow shot leaves at. */
    private static final double FULL_BOW_SPEED = 3.0;

    private TrajectoriesFeature() {
    }

    public static void register() { LevelRenderEvents.COLLECT_SUBMITS.register(TrajectoriesFeature::onWorldRender); }

    /** Test views: render calls, frames that drew an arc, and what the last call drew. Reset at the top of every call. */
    private static long renderCalls;
    private static long framesDrawn;
    private static int lastArcCount;
    private static String lastKind = "NONE";
    private static float[] lastYaws = new float[0];
    private static float lastPitch;
    private static double lastSpeed;
    private static final List<List<Vec3>> lastArcs = new ArrayList<>();

    public static long renderCalls() { return renderCalls; }

    public static long framesDrawn() { return framesDrawn; }

    public static int lastArcCount() { return lastArcCount; }

    public static String lastKind() { return lastKind; }

    public static float[] lastYaws() { return lastYaws.clone(); }

    public static float lastPitch() { return lastPitch; }

    public static double lastSpeed() { return lastSpeed; }

    /** Copies of the last call's arcs (each its simulated points, the impact last when it hit a block). */
    public static List<List<Vec3>> lastArcs() {
        List<List<Vec3>> out = new ArrayList<>();
        for (List<Vec3> arc : lastArcs) {
            out.add(new ArrayList<>(arc));
        }
        return out;
    }

    private static void onWorldRender(LevelRenderContext context) {
        renderCalls++;
        lastArcCount = 0;
        lastKind = "NONE";
        lastYaws = NO_YAWS; // read only through lastYaws(), which clones
        lastSpeed = 0;
        lastArcs.clear();
        TrajectoriesConfig cfg = TrajectoriesConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isEnabled() || McCompat.screen(client) != null || client.player == null || client.level == null) return;
        Player player = client.player;
        ItemStack heldItem = player.getMainHandItem();
        Item item = heldItem.getItem();
        float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        float yaw = player.getViewYRot(partial);
        float pitch = player.getViewXRot(partial);
        Vec3 eye = player.getEyePosition(partial);
        classifyHeld(heldItem);
        if (heldShortbow) {
            // Fires on click at full power, so the path shows while held. Each arrow gets its own arc (side ones +-5
            // degrees of yaw); shortbow arrows leave from the eye (arrowOrigin), a normal bow from the hand offset.
            if (!cfg.isShowShortbows()) return;
            boolean terminator = heldTerminator;
            float[] offsets = Shortbows.yawOffsets(heldArrows);
            float[] yaws = new float[offsets.length];
            for (int i = 0; i < offsets.length; i++) {
                yaws[i] = yaw + offsets[i];
                Vec3 origin = AutoPuzzleUtil.arrowOrigin(eye, yaws[i], terminator);
                renderTrajectory(context, client.level, player, origin, yaws[i], pitch, false, FULL_BOW_SPEED);
            }
            record("SHORTBOW", yaws, pitch, FULL_BOW_SPEED);
            return;
        }
        if (cfg.isShowBows() && item instanceof BowItem) {
            // Only while drawn (an idle bow has no use ticks left), with vanilla's draw curve (BowItem.getPowerForTime).
            if (!player.isUsingItem() || player.getUsedItemHand() != InteractionHand.MAIN_HAND) return;
            double speed = bowSpeed(72000 - player.getUseItemRemainingTicks());
            if (speed == 0) return;
            renderTrajectory(context, client.level, player, AutoPuzzleUtil.arrowOrigin(eye, yaw, false), yaw, pitch, false, speed);
            record("BOW", new float[]{yaw}, pitch, speed);
            return;
        }
        if (cfg.isShowThrown() && (item == Items.SNOWBALL || item == Items.EGG)) {
            renderTrajectory(context, client.level, player, AutoPuzzleUtil.arrowOrigin(eye, yaw, false), yaw, pitch, true, 1.5);
            record("THROWN", new float[]{yaw}, pitch, 1.5);
            return;
        }
        if (cfg.isShowPearls() && item instanceof EnderpearlItem) {
            if (!isSpiritPearl(heldItem)) {
                renderTrajectory(context, client.level, player, AutoPuzzleUtil.arrowOrigin(eye, yaw, false), yaw, pitch, true, 1.5);
                record("PEARL", new float[]{yaw}, pitch, 1.5);
            }
        }
    }

    private static final float[] NO_YAWS = new float[0];

    // The pearl's name test, cached per frame. The name comes from the CUSTOM_NAME / ITEM_NAME components (replaced,
    // never edited) and the Language.
    private static ItemStack pearlStack;
    private static Object pearlCustomName;
    private static Object pearlItemName;
    private static net.minecraft.locale.Language pearlLanguage;
    private static boolean pearlSpirit;

    private static boolean isSpiritPearl(ItemStack stack) {
        Object custom = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
        Object itemName = stack.get(net.minecraft.core.component.DataComponents.ITEM_NAME);
        net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
        if (stack != pearlStack || custom != pearlCustomName || itemName != pearlItemName || language != pearlLanguage) {
            String name = ChatFormatting.stripFormatting(stack.getHoverName().getString());
            pearlSpirit = name != null && name.toLowerCase(java.util.Locale.ROOT).contains("spirit");
            pearlStack = stack;
            pearlCustomName = custom;
            pearlItemName = itemName;
            pearlLanguage = language;
        }
        return pearlSpirit;
    }

    // Cached shortbow answers for the held stack (asked every frame whatever is held). They read only LORE and
    // CUSTOM_DATA (and the Language); components are replaced, never edited, so the same objects give the same answers.
    private static ItemStack heldStack;
    private static boolean heldEmpty;
    private static Object heldLore;
    private static Object heldData;
    private static net.minecraft.locale.Language heldLanguage;
    private static boolean heldShortbow;
    private static boolean heldTerminator;
    private static int heldArrows = 1;

    private static void classifyHeld(ItemStack stack) {
        boolean empty = stack.isEmpty();
        Object lore = stack.get(net.minecraft.core.component.DataComponents.LORE);
        Object data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
        if (stack == heldStack && empty == heldEmpty && lore == heldLore && data == heldData && language == heldLanguage) return;
        heldShortbow = Shortbows.isShortbow(stack);
        heldTerminator = heldShortbow && Shortbows.isTerminator(stack);
        heldArrows = heldShortbow ? Shortbows.arrowCount(stack) : 1;
        heldStack = stack;
        heldEmpty = empty;
        heldLore = lore;
        heldData = data;
        heldLanguage = language;
    }

    private static void record(String kind, float[] yaws, float pitch, double speed) {
        lastKind = kind;
        lastYaws = yaws;
        lastPitch = pitch;
        lastSpeed = speed;
        lastArcCount = lastArcs.size();
        if (lastArcCount > 0) {
            framesDrawn++;
        }
    }

    /** Water slows an arrow to 0.6 and a pearl to 0.8 a tick, like vanilla. */
    private static final double ARROW_WATER_DRAG = 0.6;
    private static final double PEARL_WATER_DRAG = 0.8;
    /** Entity hit margin around a target's box, vanilla's projectile pick. */
    private static final double ENTITY_MARGIN = 0.3;

    /**
     * Steps one projectile from {@code start}: block raycast per step, water drag, and the first living or pickable
     * entity the path crosses. The returned points end at the impact when it hit something. Each tick moves, then slows
     * (Hypixel's 1.8 order, also vanilla arrows'); 26.3's own pearl slows first, so the arc is its flight one tick ahead.
     * @return the points, and the impact point or null when it flew all {@code range} ticks
     */
    public static Sim simulate(Level level, Player player, Vec3 start, float yaw, float pitch, boolean isPearl,
                               double speed, int range) {
        Vec3 position = start;
        Vec3 motion = lookVector(yaw, pitch).normalize().scale(speed);
        List<Vec3> points = new ArrayList<>(range + 2);
        Vec3 impact = null;
        net.minecraft.world.phys.shapes.CollisionContext collision =
                net.minecraft.world.phys.shapes.CollisionContext.of(player);
        for (int i = 0; i < range; i++) {
            points.add(position);
            Vec3 next = position.add(motion);
            HitResult hit = level.clip(new ClipContext(position, next,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, collision));
            if (hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult blockHit) {
                impact = blockHit.getLocation();
                points.add(impact);
                break;
            }
            position = next;
            double drag = level.getFluidState(net.minecraft.core.BlockPos.containing(position))
                    .is(net.minecraft.tags.FluidTags.WATER) ? (isPearl ? PEARL_WATER_DRAG : ARROW_WATER_DRAG)
                    : (isPearl ? PEARL_DRAG : ARROW_DRAG);
            motion = new Vec3(motion.x * drag, motion.y * drag - (isPearl ? PEARL_GRAVITY : ARROW_GRAVITY), motion.z * drag);
        }
        if (points.size() >= 2) {
            Vec3 entityHit = firstEntityHit(level, player, points, impact);
            if (entityHit != null) {
                impact = entityHit;
            }
        }
        return new Sim(points, impact);
    }

    /** The arc's points (cut at the impact when there was one) and that impact. */
    public record Sim(List<Vec3> points, Vec3 impact) { }

    /** Cuts {@code points} at the nearest entity box crossed before the end; one entity query for the whole arc. */
    private static Vec3 firstEntityHit(Level level, Player player, List<Vec3> points, Vec3 blockImpact) {
        Vec3 f = points.get(0);
        double x0 = f.x, y0 = f.y, z0 = f.z, x1 = x0, y1 = y0, z1 = z0;
        for (Vec3 p : points) {
            x0 = Math.min(x0, p.x); y0 = Math.min(y0, p.y); z0 = Math.min(z0, p.z);
            x1 = Math.max(x1, p.x); y1 = Math.max(y1, p.y); z1 = Math.max(z1, p.z);
        }
        AABB bounds = new AABB(x0, y0, z0, x1, y1, z1);
        List<net.minecraft.world.entity.Entity> near = level.getEntities(player, bounds.inflate(1.0),
                e -> e.isPickable() && !e.isSpectator());
        if (near.isEmpty()) return null;
        for (int i = 0; i + 1 < points.size(); i++) {
            Vec3 a = points.get(i);
            Vec3 b = points.get(i + 1);
            Vec3 best = null;
            double bestDist = Double.MAX_VALUE;
            for (net.minecraft.world.entity.Entity e : near) {
                java.util.Optional<Vec3> hit = e.getBoundingBox().inflate(ENTITY_MARGIN).clip(a, b);
                if (hit.isPresent() && a.distanceToSqr(hit.get()) < bestDist) {
                    bestDist = a.distanceToSqr(hit.get());
                    best = hit.get();
                }
            }
            if (best != null) {
                while (points.size() > i + 1) {
                    points.remove(points.size() - 1);
                }
                points.add(best);
                return best;
            }
        }
        return null;
    }

    /** A vanilla bow's arrow speed after {@code useTicks} of drawing (vanilla's power curve times 3.0); 0 below 0.1 power. */
    public static double bowSpeed(int useTicks) {
        float t = useTicks / 20f;
        float power = Math.min((t * t + t * 2f) / 3f, 1f);
        return power < 0.1f ? 0 : power * FULL_BOW_SPEED;
    }

    private static void renderTrajectory(LevelRenderContext context, Level level, Player player, Vec3 start,
                                          float yaw, float pitch, boolean isPearl, double speed) {
        Sim sim = simulate(level, player, start, yaw, pitch, isPearl, speed, TrajectoriesConfig.getInstance().getRange());
        List<Vec3> points = sim.points();
        int argb = TrajectoriesConfig.getInstance().effectiveColor();
        float cr = (argb >> 16 & 255) / 255f, cg = (argb >> 8 & 255) / 255f, cb = (argb & 255) / 255f;
        if (points.size() >= 2) {
            WorldRenderUtils.renderLineStrip(context, points, cr, cg, cb, 1f, 2f);
            lastArcs.add(points);
        }
        if (sim.impact() != null) {
            Vec3 loc = sim.impact();
            com.killer560.hub.util.StyledBoxes.box(context, com.killer560.hub.util.BoxStyles.TRAJECTORIES, new AABB(loc.x - 0.15, loc.y - 0.15, loc.z - 0.15,
                    loc.x + 0.15, loc.y + 0.15, loc.z + 0.15), cr, cg, cb, 0.35f, 1f, 2f, false);
        }
    }

    private static Vec3 lookVector(float yaw, float pitch) {
        double yawRad = Math.toRadians(-yaw - 180.0);
        double pitchRad = Math.toRadians(-pitch);
        double horizontal = -Math.cos(pitchRad);
        return new Vec3(Math.sin(yawRad) * horizontal, Math.sin(pitchRad), Math.cos(yawRad) * horizontal);
    }
}
