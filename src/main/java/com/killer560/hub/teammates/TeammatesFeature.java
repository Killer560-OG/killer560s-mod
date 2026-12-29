package com.killer560.hub.teammates;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.objecthider.ObjectHiderConfig;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import com.mojang.blaze3d.vertex.PoseStack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.killer560.hub.compat.McRender;
import com.killer560.hub.util.MobStyle;

/**
 * Teammate Highlight: boxes your dungeon party, colored by class ({@link DungeonClass#color()}), with optional name and
 * distance labels. Glow and the Mob styles go through {@link com.killer560.hub.util.ModelHighlights}. Teammates and classes
 * come from {@link PartyTracker}; line of sight uses a {@code Level#clip} raycast, and Through Walls is cheat-only.
 * <p>
 * Object Hider wins: a teammate it hides (Clean End) is skipped, or the box would float around nothing.
 */
public final class TeammatesFeature {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("Teammates", com.killer560.hub.util.StreamSafeOverlay.Category.MOBS);


    /** Entity id -> ARGB, rebuilt every client tick; read by the render callback. */
    private static volatile Map<Integer, Integer> targets = Map.of();

    /** Stream Safe: the targets the legit build would show (in sight). */
    private static volatile java.util.Set<Integer> inSight = java.util.Set.of();

    private TeammatesFeature() {
    }

    public static void register() {
        TeammatesEspRenderer.init();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("TeammatesFeature", TICK_BIT, client -> tick()));
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("Teammates render", () -> TeammatesConfig.getInstance().isEnabledRaw()), context -> SAFE.draw(context, TeammatesConfig.getInstance().isThroughWalls(), c -> render(c, false), c -> render(c, true))));
    }

    private static final int TICK_BIT = com.killer560.hub.util.FeatureBits.register("Teammates tick", () -> TeammatesConfig.getInstance().isEnabledRaw());

    /** The Glow and Mob-style targets; dropped with the tick's bit, as no tick clears them once the feature is off. */
    private static final com.killer560.hub.util.ModelHighlights.Targets MODEL = com.killer560.hub.util.ModelHighlights.owner(TICK_BIT);

    private static void tick() {
        TeammatesConfig cfg = TeammatesConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isEnabled() || !DungeonState.isInDungeon() || client.level == null || client.player == null) {
            targets = Map.of();
            MODEL.clear();
            return;
        }
        boolean throughWalls = cfg.isThroughWalls();
        java.util.Set<Integer> legit = throughWalls && SAFE.on() ? new java.util.HashSet<>() : null;
        Vec3 eye = client.player.getEyePosition();
        double rangeSq = cfg.getRange() * cfg.getRange();
        List<String> party = PartyTracker.teammates();
        Map<Integer, Integer> found = null;

        for (Player player : client.level.players()) {
            boolean self = player == client.player;
            if (self) {
                if (!cfg.isHighlightSelf()) continue;
            } else if (!isTeammate(player, party)) {
                continue;
            }
            String name = player.getGameProfile().name();
            if (cfg.isSkipDead() && PartyTracker.isDead(name)) continue;
            if (ObjectHiderConfig.hidesEntity.test(player)) {
                continue;
            }
            if (player.isRemoved() || (!self && player.distanceToSqr(client.player) > rangeSq)) continue;
            if (!self && !throughWalls && !hasLineOfSight(client, eye, player)) continue;
            if (legit != null && (self || hasLineOfSight(client, eye, player))) legit.add(player.getId());
            DungeonClass clazz = PartyTracker.classOf(name);
            if (found == null) {
                found = new LinkedHashMap<>(); // never mutated once published
            }
            found.put(player.getId(), clazz != null ? clazz.color() : cfg.getUnknownColor());
        }
        inSight = legit == null ? java.util.Set.of() : legit;
        targets = found == null ? Map.of() : found;
        // Under Stream Safe only a teammate in sight keeps the glow or model highlight, depth tested like the legit build.
        MobStyle style = cfg.getStyle();
        MODEL.clear();
        if (found != null && (style.model() || style == MobStyle.GLOW)) {
            float width = cfg.getLineWidth();
            for (Map.Entry<Integer, Integer> e : found.entrySet()) {
                if (legit != null && !legit.contains(e.getKey())) continue;
                MODEL.put(e.getKey(), e.getValue(), style, throughWalls && legit == null, width);
            }
        }
    }

    /** A real (not a Hypixel NPC) player the party tracker lists. */
    private static boolean isTeammate(Player player, List<String> party) {
        if (!com.killer560.hub.util.PlayerKind.isPersonId(player.getUUID())) return false;
        String name = player.getGameProfile().name();
        for (String member : party) {
            if (member.equalsIgnoreCase(name)) return true;
        }
        // The tab list is authoritative in a dungeon, even if the party-chat list has not caught up.
        if (PartyTracker.classOf(name) != null) return true;
        // Nothing known (p3sim.net has no class entries and no party): every real player is on your team.
        return party.isEmpty();
    }

    /** A block raycast from the camera to the target's eyes. */
    private static boolean hasLineOfSight(Minecraft client, Vec3 eye, Entity target) {
        BlockHitResult result = client.level.clip(new ClipContext(
                eye, target.getEyePosition(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target));
        return result.getType() == HitResult.Type.MISS;
    }

    private static void render(LevelRenderContext context, boolean legit) {
        Map<Integer, Integer> current = targets;
        TeammatesConfig cfg = TeammatesConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (current.isEmpty() || client.level == null || client.player == null || !cfg.isEnabled()) return;
        boolean throughWalls = !legit && cfg.isThroughWalls();
        MobStyle style = cfg.getStyle();
        // Stream Safe's overlay pass: a glow or a model highlight cannot leave the frame, so the hitbox stands in there.
        boolean overlay = !legit && cfg.isThroughWalls() && SAFE.on();
        boolean filled = style.fill;
        boolean outlined = style.outline || style == MobStyle.GLOW;
        float lineWidth = cfg.getLineWidth();
        float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 selfPos = client.player.getPosition(partialTick);
        // Boxes go into two reusable lists drawn with one call each, labels after.
        FILLS.clear();
        LINES.clear();
        int labels = 0;
        for (Map.Entry<Integer, Integer> target : current.entrySet()) {
            Entity entity = client.level.getEntity(target.getKey());
            if (!(entity instanceof Player player) || player.isRemoved() || legit && !inSight.contains(target.getKey())) continue;
            int color = target.getValue();
            double lx = net.minecraft.util.Mth.lerp(partialTick, player.xo, player.getX());
            double ly = net.minecraft.util.Mth.lerp(partialTick, player.yo, player.getY());
            double lz = net.minecraft.util.Mth.lerp(partialTick, player.zo, player.getZ());
            double dx = lx - player.getX(), dy = ly - player.getY(), dz = lz - player.getZ();
            AABB bb = player.getBoundingBox();
            float a = TeammatesEspRenderer.alpha(color);
            float r = ((color >> 16) & 0xFF) / 255f, g = ((color >> 8) & 0xFF) / 255f, b = (color & 0xFF) / 255f;
            boolean box = overlay || style.hitbox(player);
            if (box && filled) {
                FILLS.add(bb.minX + dx, bb.minY + dy, bb.minZ + dz, bb.maxX + dx, bb.maxY + dy, bb.maxZ + dz,
                        r, g, b, a * 0.35f);
            }
            if (box && outlined) LINES.add(bb.minX + dx, bb.minY + dy, bb.minZ + dz, bb.maxX + dx, bb.maxY + dy, bb.maxZ + dz, r, g, b, a);

            double ddx = lx - selfPos.x, ddy = ly - selfPos.y, ddz = lz - selfPos.z;
            String label = labelText(cfg, player.getId(), player.getGameProfile().name(),
                    Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz));
            if (label != null) {
                if (labels == LABEL_TEXT.length) {
                    LABEL_TEXT = java.util.Arrays.copyOf(LABEL_TEXT, labels * 2);
                    LABEL_POS = java.util.Arrays.copyOf(LABEL_POS, labels * 2 * 4);
                }
                LABEL_TEXT[labels] = label;
                LABEL_POS[labels * 4] = lx;
                LABEL_POS[labels * 4 + 1] = ly + player.getBbHeight() + 0.5;
                LABEL_POS[labels * 4 + 2] = lz;
                LABEL_POS[labels * 4 + 3] = 0xFF000000 | (color & 0xFFFFFF);
                labels++;
            }
        }
        FILLS.drawFilled(context, TeammatesEspRenderer.fillType(throughWalls));
        LINES.drawOutlines(context, TeammatesEspRenderer.lineType(throughWalls), lineWidth);
        for (int i = 0; i < labels; i++) {
            renderLabel(context, LABEL_POS[i * 4], LABEL_POS[i * 4 + 1], LABEL_POS[i * 4 + 2], LABEL_TEXT[i],
                    (int) LABEL_POS[i * 4 + 3]);
            LABEL_TEXT[i] = null;
        }
    }

    /** Render-thread scratch for {@link #render}. */
    private static final com.killer560.hub.util.BoxBatch FILLS = new com.killer560.hub.util.BoxBatch();
    private static final com.killer560.hub.util.BoxBatch LINES = new com.killer560.hub.util.BoxBatch();
    private static String[] LABEL_TEXT = new String[8];
    private static double[] LABEL_POS = new double[8 * 4];

    /** One label per teammate entity id, rebuilt only when what it says changes (render thread). */
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Label> LABELS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    private record Label(String name, int mode, long metres, String text) {
    }

    /** Name, name + distance, or distance alone; null when neither is on. */
    private static String labelText(TeammatesConfig cfg, int id, String name, double distance) {
        boolean showName = cfg.isShowName();
        boolean showDistance = cfg.isShowDistance();
        if (!showName && !showDistance) return null;
        if (!showDistance) return name;
        long metres = Math.round(distance);
        int mode = showName ? 1 : 0;
        Label cached = LABELS.get(id);
        if (cached != null && cached.metres() == metres && cached.mode() == mode && cached.name().equals(name)) {
            return cached.text();
        }
        if (LABELS.size() > 64) {
            LABELS.clear(); // bound the cache
        }
        String d = metres + "m";
        String text = showName ? name + " §7(" + d + ")" : d;
        LABELS.put(id, new Label(name, mode, metres, text));
        return text;
    }

    /** The billboard transform Thorn's stun spots use. */
    private static void renderLabel(LevelRenderContext context, double x, double y, double z,
                                    String text, int color) {
        PoseStack poseStack = context.poseStack();
        if (poseStack == null) return;
        Font font = Minecraft.getInstance().font;
        Vec3 cam = McRender.cameraPos(context);
        double dist = Math.sqrt(cam.distanceToSqr(x, y, z));
        float s = 0.025f * (float) Math.min(8.0, Math.max(1.0, dist / 12.0));
        poseStack.pushPose();
        try {
            poseStack.translate(x - cam.x, y - cam.y, z - cam.z);
            com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(context));
            poseStack.scale(s, -s, s);
            McRender.drawText(context, font, text, -McRender.textWidth(font, text) / 2f, -font.lineHeight / 2f, color, false, poseStack, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
        } finally {
            poseStack.popPose();
        }
    }
}
