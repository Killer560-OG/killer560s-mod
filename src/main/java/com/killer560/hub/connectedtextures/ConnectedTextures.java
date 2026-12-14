package com.killer560.hub.connectedtextures;

import com.killer560.hub.connectedtextures.mixin.SpriteImageAccessor;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.sprite.FabricTextureAtlas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Connected Textures: a face of glass, a pane, a bookshelf or sandstone that meets the same block loses the frame the
 * pack's texture draws on that side. Runs only while a chunk section is meshed; each face is cut into cells and each
 * cell samples the texture shifted past the frame, so no new texture is made and the pack's own art is what shows.
 */
public final class ConnectedTextures {

    /** Which faces join and along which axes; {@code exposed}: the neighbor's own face must be visible to join. */
    enum Rule {
        GLASS(false, true, true, true), PANE(false, true, true, false),
        BOOKSHELF(true, true, false, true), SANDSTONE(true, false, true, true);

        final boolean sidesOnly;
        final boolean horizontal;
        final boolean vertical;
        final boolean exposed;

        Rule(boolean sidesOnly, boolean horizontal, boolean vertical, boolean exposed) {
            this.sidesOnly = sidesOnly;
            this.horizontal = horizontal;
            this.vertical = vertical;
            this.exposed = exposed;
        }
    }

    private static final float EPS = 1e-4f;
    private static final int U0 = 0, U1 = 1, V0 = 2, V1 = 3;
    /** Frame width in texels per texture side, measured once per sprite; cleared on every resource reload. */
    private static final Map<TextureAtlasSprite, int[]> BORDERS = new ConcurrentHashMap<>();
    private static final AtomicLong SPLIT = new AtomicLong();
    private static final ThreadLocal<Work> WORK = ThreadLocal.withInitial(Work::new);
    private static volatile TextureAtlas atlas;

    private ConnectedTextures() {
    }

    /** Faces split since launch; the testkit reads it to prove the chunk mesher went through here. */
    public static long splitCount() {
        return SPLIT.get();
    }

    /** Start of a model bake: sprites are about to be replaced. */
    static void reset() {
        BORDERS.clear();
        atlas = null;
    }

    static BlockStateModel wrap(BlockStateModel model, BlockState state) {
        Rule r = rule(state.getBlock());
        return r == null ? model : new CtmModel(model, r);
    }

    static Rule rule(Block block) {
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);
        if (!"minecraft".equals(id.getNamespace())) {
            return null;
        }
        String p = id.getPath();
        if (p.equals("glass") || p.equals("tinted_glass") || p.endsWith("_stained_glass")) {
            return Rule.GLASS;
        }
        if (p.equals("glass_pane") || p.endsWith("_stained_glass_pane")) {
            return Rule.PANE;
        }
        if (p.equals("bookshelf")) {
            return Rule.BOOKSHELF;
        }
        return p.equals("sandstone") || p.equals("red_sandstone") ? Rule.SANDSTONE : null;
    }

    /** Emits {@code model}'s quads for {@code pos} into {@code out}, connected. */
    static void emit(CtmModel model, QuadEmitter out, BlockAndTintGetter level, BlockPos pos, BlockState state,
                     net.minecraft.util.RandomSource random, java.util.function.Predicate<Direction> cullTest) {
        Work w = WORK.get();
        w.out = out;
        w.level = level;
        w.pos = pos;
        w.block = state.getBlock();
        // The moving-block renderer culls nothing, so a falling sheet drops its own inner faces.
        w.sheet = level instanceof FallingSheet.Masked m && m.killer560smod$mask() != 0 ? state : null;
        w.rule = model.rule;
        try {
            model.emitPlain(w.capture, level, pos, state, random, cullTest);
        } finally {
            w.out = null;
            w.level = null;
            w.sheet = null;
        }
    }

    /** One per mesher thread: a capture emitter whose quads are split into the real one. */
    private static final class Work implements Consumer<MutableQuadView> {
        final QuadEmitter capture = Renderer.get().quadEmitter(this);
        final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        final float[] cutsS = new float[5];
        final float[] cutsT = new float[5];
        QuadEmitter out;
        BlockAndTintGetter level;
        BlockPos pos;
        Block block;
        Rule rule;
        BlockState sheet;

        @Override
        public void accept(MutableQuadView q) {
            Direction side = sheet == null ? null : q.cullFace();
            if (side != null && !Block.shouldRenderFace(sheet, level.getBlockState(probe.setWithOffset(pos, side)), side)) {
                return;
            }
            boolean done;
            try {
                done = split(this, q);
            } catch (RuntimeException e) {
                done = false; // never break the mesher: the quad goes out plain
            }
            if (!done) {
                out.copyFrom(q);
                out.emit();
            }
        }

        boolean same(Direction a, Direction b, Direction face) {
            probe.setWithOffset(pos, a);
            if (b != null) {
                probe.move(b);
            }
            if (level.getBlockState(probe).getBlock() != block) {
                return false;
            }
            return !rule.exposed || level.getBlockState(probe.move(face)).getBlock() != block;
        }
    }

    /** Emits the quad cut into cells, or returns false when it stays whole. */
    private static boolean split(Work w, MutableQuadView q) {
        Rule r = w.rule;
        Direction face = q.lightFace();
        if (face == null || r.sidesOnly && face.getAxis() == Direction.Axis.Y) {
            return false;
        }
        Direction sDir = face.getAxis() == Direction.Axis.X ? Direction.SOUTH : Direction.EAST;
        Direction tDir = face.getAxis() == Direction.Axis.Y ? Direction.SOUTH : Direction.UP;
        float plane = coord(q, 0, face.getAxis());
        float sMin = 2, sMax = -1, tMin = 2, tMax = -1;
        for (int i = 0; i < 4; i++) {
            if (Math.abs(coord(q, i, face.getAxis()) - plane) > EPS) {
                return false;
            }
            float s = coord(q, i, sDir.getAxis()), t = coord(q, i, tDir.getAxis());
            sMin = Math.min(sMin, s);
            sMax = Math.max(sMax, s);
            tMin = Math.min(tMin, t);
            tMax = Math.max(tMax, t);
        }
        if (sMax - sMin < EPS || tMax - tMin < EPS) {
            return false;
        }
        int i00 = -1, i10 = -1, i01 = -1;
        for (int i = 0; i < 4; i++) {
            boolean lowS = near(coord(q, i, sDir.getAxis()), sMin), lowT = near(coord(q, i, tDir.getAxis()), tMin);
            if (!lowS && !near(coord(q, i, sDir.getAxis()), sMax) || !lowT && !near(coord(q, i, tDir.getAxis()), tMax)) {
                return false;
            }
            if (lowS && lowT) i00 = i;
            else if (!lowS && lowT) i10 = i;
            else if (lowS) i01 = i;
        }
        if (i00 < 0 || i10 < 0 || i01 < 0) {
            return false;
        }
        TextureAtlasSprite sprite = sprite(q);
        if (sprite == null || r == Rule.PANE && sprite.contents().name().getPath().endsWith("pane_top")) {
            return false;
        }
        float duds = (q.u(i10) - q.u(i00)) / (sMax - sMin), dvds = (q.v(i10) - q.v(i00)) / (sMax - sMin);
        float dudt = (q.u(i01) - q.u(i00)) / (tMax - tMin), dvdt = (q.v(i01) - q.v(i00)) / (tMax - tMin);
        int texW = sprite.contents().width(), texH = sprite.contents().height();
        float uSpan = sprite.getU1() - sprite.getU0(), vSpan = sprite.getV1() - sprite.getV0();
        float tus = duds / uSpan * texW, tvs = dvds / vSpan * texH, tut = dudt / uSpan * texW, tvt = dvdt / vSpan * texH;
        int[] b = BORDERS.computeIfAbsent(sprite, ConnectedTextures::measure);

        boolean sOk = r.horizontal, tOk = tDir.getAxis() == Direction.Axis.Y ? r.vertical : r.horizontal;
        Direction sNeg = sDir.getOpposite(), tNeg = tDir.getOpposite();
        boolean cSN = sOk && w.same(sNeg, null, face), cSP = sOk && w.same(sDir, null, face);
        boolean cTN = tOk && w.same(tNeg, null, face), cTP = tOk && w.same(tDir, null, face);
        float dSN = cSN ? inset(b, -tus, -tvs) : 0, dSP = cSP ? inset(b, tus, tvs) : 0;
        float dTN = cTN ? inset(b, -tut, -tvt) : 0, dTP = cTP ? inset(b, tut, tvt) : 0;
        if (dSN == 0 && dSP == 0 && dTN == 0 && dTP == 0) {
            return false;
        }
        // An inner corner (both sides joined, the diagonal not) keeps the frame's corner texels.
        boolean nn = dSN > 0 && dTN > 0 && !w.same(sNeg, tNeg, face), pn = dSP > 0 && dTN > 0 && !w.same(sDir, tNeg, face);
        boolean np = dSN > 0 && dTP > 0 && !w.same(sNeg, tDir, face), pp = dSP > 0 && dTP > 0 && !w.same(sDir, tDir, face);
        int ns = cuts(w.cutsS, sMin, sMax, nn || np ? dSN : -1, pn || pp ? 1 - dSP : -1);
        int nt = cuts(w.cutsT, tMin, tMax, nn || pn ? dTN : -1, np || pp ? 1 - dTP : -1);

        float uLo = Math.min(sprite.getU0(), sprite.getU1()), uHi = Math.max(sprite.getU0(), sprite.getU1());
        float vLo = Math.min(sprite.getV0(), sprite.getV1()), vHi = Math.max(sprite.getV0(), sprite.getV1());
        float u00 = q.u(i00), v00 = q.v(i00);
        QuadEmitter out = w.out;
        for (int a = 0; a + 1 < ns; a++) {
            float sa = w.cutsS[a], sb = w.cutsS[a + 1], sm = (sa + sb) / 2;
            for (int c = 0; c + 1 < nt; c++) {
                float ta = w.cutsT[c], tb = w.cutsT[c + 1], tm = (ta + tb) / 2;
                float shS = sm < 0.5f ? dSN : -dSP, shT = tm < 0.5f ? dTN : -dTP;
                boolean lowS = sm < dSN, highS = sm > 1 - dSP, lowT = tm < dTN, highT = tm > 1 - dTP;
                if (nn && lowS && lowT || pn && highS && lowT || np && lowS && highT || pp && highS && highT) {
                    shS = 0;
                    shT = 0;
                }
                out.copyFrom(q);
                for (int i = 0; i < 4; i++) {
                    float s = near(coord(q, i, sDir.getAxis()), sMin) ? sa : sb;
                    float t = near(coord(q, i, tDir.getAxis()), tMin) ? ta : tb;
                    setPos(out, i, face.getAxis(), plane, s, t);
                    float ds = s + shS - sMin, dt = t + shT - tMin;
                    out.uv(i, clamp(u00 + duds * ds + dudt * dt, uLo, uHi), clamp(v00 + dvds * ds + dvdt * dt, vLo, vHi));
                }
                out.emit();
            }
        }
        SPLIT.incrementAndGet();
        return true;
    }

    /** Block-space inset that skips the frame on the texture side reached by moving along (du, dv) texels per block. */
    private static float inset(int[] b, float du, float dv) {
        boolean alongU = Math.abs(du) >= Math.abs(dv);
        float rate = Math.abs(alongU ? du : dv);
        if (rate < EPS) {
            return 0;
        }
        int k = alongU ? b[du > 0 ? U1 : U0] : b[dv > 0 ? V1 : V0];
        return Math.min(k / rate, 0.25f);
    }

    /** Sorted cut points of one axis inside [lo, hi]: the ends, the midline, and the corner cuts that are wanted (else -1). */
    private static int cuts(float[] out, float lo, float hi, float c1, float c2) {
        out[0] = lo;
        int n = inside(out, inside(out, inside(out, 1, c1, lo, hi), 0.5f, lo, hi), c2, lo, hi);
        out[n++] = hi;
        Arrays.sort(out, 0, n);
        return n;
    }

    private static int inside(float[] out, int n, float c, float lo, float hi) {
        if (c > lo + EPS && c < hi - EPS) {
            out[n++] = c;
        }
        return n;
    }

    /** "sprite=[u0,u1,v0,v1]" for every measured sprite, for the testkit's notes. */
    public static String measuredBorders() {
        StringBuilder sb = new StringBuilder();
        BORDERS.forEach((s, b) -> sb.append(s.contents().name()).append('=').append(Arrays.toString(b)).append(' '));
        return sb.toString().trim();
    }

    private static TextureAtlasSprite sprite(MutableQuadView q) {
        TextureAtlas a = atlas;
        if (a == null) {
            AbstractTexture t = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
            if (!(t instanceof TextureAtlas found)) {
                return null;
            }
            atlas = a = found;
        }
        return ((FabricTextureAtlas) a).spriteFinder().find(q);
    }

    /**
     * Frame width per texture side: how many edge rows (columns) differ clearly from the middle of the texture, at most a
     * quarter. A plain edge measures 0, so nothing joins there.
     */
    private static int[] measure(TextureAtlasSprite sprite) {
        SpriteContents c = sprite.contents();
        int w = c.width(), h = c.height();
        try {
            NativeImage img = ((SpriteImageAccessor) (Object) c).killer560smod$originalImage();
            int[] mid = mean(img, w / 4, h / 4, 3 * w / 4, 3 * h / 4);
            int[] out = new int[4];
            for (int side = 0; side < 4; side++) {
                int[] first = line(img, w, h, side, 0);
                int k = 0;
                int[] l = first;
                // A frame line differs from the middle and still matches the outermost line (a book column does not).
                while (k < Math.min(w, h) / 4 && differs(l, mid) && (k == 0 || !differs(l, first))) {
                    l = line(img, w, h, side, ++k);
                }
                out[side] = k;
            }
            return out;
        } catch (RuntimeException e) {
            int k = Math.max(1, w / 16);
            return new int[] {k, k, k, k};
        }
    }

    /** Mean of the {@code k}-th line in from texture side {@code side} (U0, U1, V0, V1), its middle half only. */
    private static int[] line(NativeImage img, int w, int h, int side, int k) {
        return switch (side) {
            case U0 -> mean(img, k, h / 4, k + 1, 3 * h / 4);
            case U1 -> mean(img, w - 1 - k, h / 4, w - k, 3 * h / 4);
            case V0 -> mean(img, w / 4, k, 3 * w / 4, k + 1);
            default -> mean(img, w / 4, h - 1 - k, 3 * w / 4, h - k);
        };
    }

    /** Mean of each byte channel over [x0, x1) x [y0, y1). */
    private static int[] mean(NativeImage img, int x0, int y0, int x1, int y1) {
        long[] sum = new long[4];
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = img.getPixel(x, y);
                for (int ch = 0; ch < 4; ch++) sum[ch] += (p >>> (ch * 8)) & 0xFF;
            }
        }
        int n = Math.max(1, (x1 - x0) * (y1 - y0));
        return new int[] {(int) (sum[0] / n), (int) (sum[1] / n), (int) (sum[2] / n), (int) (sum[3] / n)};
    }

    private static boolean differs(int[] a, int[] b) {
        for (int ch = 0; ch < 4; ch++) {
            if (Math.abs(a[ch] - b[ch]) > 20) {
                return true;
            }
        }
        return false;
    }

    private static float coord(MutableQuadView q, int i, Direction.Axis axis) {
        return switch (axis) {
            case X -> q.x(i);
            case Y -> q.y(i);
            case Z -> q.z(i);
        };
    }

    private static void setPos(QuadEmitter out, int i, Direction.Axis faceAxis, float plane, float s, float t) {
        switch (faceAxis) {
            case X -> out.pos(i, plane, t, s);
            case Y -> out.pos(i, s, plane, t);
            case Z -> out.pos(i, s, t, plane);
        }
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) <= EPS;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : Math.min(v, hi);
    }
}
