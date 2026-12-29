package com.killer560.hub.util;

import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.List;

/**
 * The Mob styles of {@link MobStyle}: a fill or an outline that follows the entity's MODEL. Each feature owns one
 * {@link Targets} (entity id -> color and look), filled on its tick. An entity's render state is tagged when it is
 * extracted ({@code util.mixin.ModelHighlightStateMixin}); when its model is built, the same model is run a second time
 * into one of the ESP render types through {@link #hull} ({@code util.mixin.ModelHighlightDrawMixin}):
 * <ul>
 * <li>Mob Fill: the model's own quads in the feature's color at the hitbox fill alpha, in {@link EspTypes#fill} (depth biased
 * toward the camera, so it lies on the mob's faces; through walls when the feature draws through walls).</li>
 * <li>Mob Outline: every face pushed out along its normal and grown in its plane by a width that scales with distance (so
 * the rim stays about Line Width pixels wide at any range), wound backwards and drawn with back faces culled
 * ({@link EspTypes#HULL}): only the far side of that shell shows, a rim around each model part. That needs the depth
 * test, so through walls the outline is vanilla's glow in the feature's color ({@link #glowArgb}).</li>
 * </ul>
 * With no target anywhere {@link #active} is false and every hook returns at its first line. Render thread only (the tick
 * that fills the targets runs on the same thread).
 */
public final class ModelHighlights {

    private ModelHighlights() {
    }

    public static final int FILL = 1, OUTLINE = 2, THRU = 4, GLOW = 8;

    /** Screen fraction per block of distance per Line Width unit: about one pixel at 1080p and 70 degrees FOV. */
    private static final float PIXEL_PER_BLOCK = 0.0013f;

    private static final List<Targets> OWNERS = new ArrayList<>();
    private static boolean active;
    private static long fillQuads, outlineQuads;

    /** One feature's model-highlighted entities. */
    public static final class Targets {
        private final Int2LongOpenHashMap map = new Int2LongOpenHashMap();
        private final int bit;

        private Targets(int bit) {
            this.bit = bit;
        }

        public void clear() {
            if (map.isEmpty()) return;
            map.clear();
            refresh();
        }

        /**
         * Tags entity {@code id}: a Mob style's fill and outline on its model, and vanilla's glow for {@link MobStyle#GLOW}
         * or a Mob outline through walls. A hitbox style tags nothing (the feature draws its box).
         */
        public void put(int id, int argb, MobStyle style, boolean throughWalls, float lineWidth) {
            boolean model = style.model();
            int flags = (model && style.fill ? FILL : 0) | (model && style.outline && !throughWalls ? OUTLINE : 0)
                    | (style == MobStyle.GLOW || model && style.outline && throughWalls ? GLOW : 0) | (throughWalls ? THRU : 0);
            if ((flags & (FILL | OUTLINE | GLOW)) == 0) return;
            long width = Math.min(255, Math.max(1, Math.round(lineWidth * 8f)));
            boolean was = map.isEmpty();
            map.put(id, (width << 40) | ((long) flags << 32) | (argb & 0xFFFFFFFFL));
            if (was) refresh();
        }
    }

    public static Targets owner() {
        return owner(-1);
    }

    /** For a feature whose tick is gated by a {@link FeatureBits} bit: with the bit off no tick clears its tags, so they are dropped here. */
    public static Targets owner(int tickBit) {
        Targets t = new Targets(tickBit);
        OWNERS.add(t);
        return t;
    }

    private static void refresh() {
        boolean any = false;
        for (Targets t : OWNERS) {
            any |= !t.map.isEmpty();
        }
        active = any;
    }

    /** The tag stored for entity {@code id}, 0 for none. */
    public static long tagOf(int id) {
        if (!active) return 0L;
        for (int i = 0, n = OWNERS.size(); i < n; i++) {
            Targets t = OWNERS.get(i);
            if (t.map.isEmpty()) continue;
            if (t.bit >= 0 && !FeatureBits.on(t.bit)) {
                t.clear();
                continue;
            }
            long v = t.map.get(id);
            if (v != 0L) return v;
        }
        return 0L;
    }

    /** The tag {@code entity} is drawn with this frame: 0 for none, under an iced box, or while highlights are hidden. */
    public static long tagFor(Entity entity) {
        if (!active) return 0L;
        long tag = tagOf(entity.getId());
        return tag == 0L || HighlightSuppression.iced.test(entity) || HighlightSuppression.hides() ? 0L : tag;
    }

    /** Glow hooks ({@code util.mixin.ModelHighlightGlow*Mixin}): the glow color of this entity, 0 for none. */
    public static int glowArgb(Entity entity) {
        long tag = tagFor(entity);
        return (tag & ((long) GLOW << 32)) != 0L ? ((int) tag | 0xFF000000) : 0;
    }

    public static boolean fills(long tag) { return (tag & ((long) FILL << 32)) != 0L; }

    public static boolean outlines(long tag) { return (tag & ((long) OUTLINE << 32)) != 0L; }

    public static RenderType fillType(long tag) { return EspTypes.fill((tag & ((long) THRU << 32)) != 0L); }

    /** Testkit: model faces drawn so far as a fill or as an outline. */
    public static long drawn(boolean outline) { return outline ? outlineQuads : fillQuads; }

    /** The shared hull pointed at {@code out}, set up for one fill or outline pass of {@code tag}. */
    public static VertexConsumer hull(VertexConsumer out, long tag, boolean outline) {
        int argb = (int) tag;
        float a = ((argb >>> 24) & 0xFF) / 255f;
        if (a <= 0f) a = 1f;
        Hull h = HULL;
        h.out = out;
        h.outline = outline;
        h.r = ((argb >> 16) & 0xFF) / 255f;
        h.g = ((argb >> 8) & 0xFF) / 255f;
        h.b = (argb & 0xFF) / 255f;
        h.a = outline ? a : a * 0.35f;
        h.grow = outline ? ((tag >>> 40) & 0xFF) / 8f * PIXEL_PER_BLOCK : 0f;
        h.n = 0;
        return h;
    }

    private static final Hull HULL = new Hull();

    /**
     * Takes a model's vertices (ModelPart.Cube sends four per face through the 11-argument {@code addVertex}, already in
     * camera space) and writes each face as position + color into {@link #out}, grown for an outline. No allocation.
     */
    private static final class Hull implements VertexConsumer {
        VertexConsumer out;
        boolean outline;
        float r, g, b, a, grow;
        final float[] q = new float[12];
        float nx, ny, nz;
        int n;

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light,
                              float normalX, float normalY, float normalZ) {
            int o = n * 3;
            q[o] = x;
            q[o + 1] = y;
            q[o + 2] = z;
            if (n == 0) {
                nx = normalX;
                ny = normalY;
                nz = normalZ;
            }
            if (++n == 4) {
                n = 0;
                emit();
            }
        }

        private void emit() {
            float[] p = q;
            if (!outline) {
                fillQuads++;
                for (int i = 0; i < 4; i++) out.addVertex(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]).setColor(r, g, b, a);
                return;
            }
            outlineQuads++;
            float cx = (p[0] + p[3] + p[6] + p[9]) * 0.25f;
            float cy = (p[1] + p[4] + p[7] + p[10]) * 0.25f;
            float cz = (p[2] + p[5] + p[8] + p[11]) * 0.25f;
            float w = grow * (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
            float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            float mx = nl > 1e-6f ? nx / nl : 0f, my = nl > 1e-6f ? ny / nl : 0f, mz = nl > 1e-6f ? nz / nl : 0f;
            // The face's two edge directions (a model face is a rectangle: 0-1 and 0-3).
            float ax = p[3] - p[0], ay = p[4] - p[1], az = p[5] - p[2];
            float bx = p[9] - p[0], by = p[10] - p[1], bz = p[11] - p[2];
            float al = (float) Math.sqrt(ax * ax + ay * ay + az * az), bl = (float) Math.sqrt(bx * bx + by * by + bz * bz);
            if (al > 1e-6f) { ax /= al; ay /= al; az /= al; } else { ax = ay = az = 0f; }
            if (bl > 1e-6f) { bx /= bl; by /= bl; bz /= bl; } else { bx = by = bz = 0f; }
            // Wound backwards (0 3 2 1), so with back faces culled only the far side of the grown shell draws.
            for (int k = 0; k < 4; k++) {
                int i = k == 0 ? 0 : 4 - k;
                float x = p[i * 3], y = p[i * 3 + 1], z = p[i * 3 + 2];
                float dx = x - cx, dy = y - cy, dz = z - cz;
                float sa = Math.signum(dx * ax + dy * ay + dz * az), sb = Math.signum(dx * bx + dy * by + dz * bz);
                out.addVertex(x + w * (mx + sa * ax + sb * bx), y + w * (my + sa * ay + sb * by),
                        z + w * (mz + sa * az + sb * bz)).setColor(r, g, b, a);
            }
        }

        // A model only ever sends whole vertices (above); the builder-style calls are not used and draw nothing.
        @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(int argb) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float w) { return this; }
        /** 26.3 only (an abstract there, an unused extra on 26.2). */
        public VertexConsumer setUv3(float u, float v) { return this; }
    }
}
