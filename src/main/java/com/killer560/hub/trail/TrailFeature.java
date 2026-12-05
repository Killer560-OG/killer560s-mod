package com.killer560.hub.trail;

import com.killer560.hub.namechanger.NameChangerConfig;
import com.killer560.hub.namechanger.NameColor;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

/**
 * The squares trail: samples on {@link ClientTickEvents#END_CLIENT_TICK} into a fixed-capacity ring ({@link SquareTrail}),
 * so drawing never allocates; {@link TrailConfig#getLength()} only controls how much is drawn.
 * <p>
 * The Ribbon Trail ({@link RibbonTrail}) records and draws per frame; this class only routes to it. Both can be on at
 * once. Only the ribbon is shared; other players' ribbons are drawn by {@link RemoteTrails}. Purely visual, in both builds.
 */
public final class TrailFeature {

    /** The local player's squares (the ribbon's points live in {@link RibbonTrail#LOCAL}). */
    private static final SquareTrail SQUARES = new SquareTrail();

    private static boolean wasEnabled = false;
    private static ClientLevel lastLevel = null;
    private static volatile boolean clearRequested = false;
    private static boolean wasRibbon = false;
    /** The local look, rebuilt each tick from the settings (the renderers read it every frame). */
    private static volatile TrailSpec localSpec = null;
    /** The Name Changer's own color and fade target for Name Fade (null when no color is set), rebuilt each tick. */
    private static volatile int[] localFadeEnds = null;

    private TrailFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("TrailFeature", client -> tick()));
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("Trail render", () -> RibbonTrailConfig.getInstance().isEnabledRaw() || TrailConfig.getInstance().isEnabledRaw()), TrailFeature::onWorldRender));
        // DISCONNECT runs on the Netty thread, so it only leaves a flag the next tick drains.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clearRequested = true);
        RemoteTrails.register();
    }

    /** The local Ribbon Trail's look as it would be shared. */
    public static TrailSpec localSpec() {
        TrailSpec spec = localSpec;
        return spec != null ? spec : TrailSpec.fromConfig(RibbonTrailConfig.getInstance());
    }

    /** The Name Changer's own color (head) and its fade target (tail) as 0xRRGGBB, or null when no color is set. */
    static int[] ownFadeEnds() {
        NameChangerConfig nc = NameChangerConfig.getInstance();
        int from = nc.getOwnColor();
        if (from == NameColor.NONE) return null;
        int to = nc.isOwnColorFadeEnabled() && nc.getOwnColorFadeTo() != NameColor.NONE ? nc.getOwnColorFadeTo() : from;
        return new int[]{from & 0xFFFFFF, to & 0xFFFFFF};
    }

    private static void tick() {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (clearRequested) {
            clearRequested = false;
            clear();
        }
        if (level != lastLevel) {
            clear();
            lastLevel = level;
        }

        TrailConfig cfg = TrailConfig.getInstance();
        RibbonTrailConfig ribbon = RibbonTrailConfig.getInstance();
        boolean ribbonNow = ribbon.isEnabled();
        // Only rebuilt while the ribbon draws (localSpec() rebuilds on demand).
        if (ribbonNow) {
            localSpec = TrailSpec.fromConfig(ribbon);
            localFadeEnds = ownFadeEnds();
        } else if (localSpec != null) {
            localSpec = null;
            localFadeEnds = null;
        }
        boolean enabledNow = cfg.isEnabled();
        if (wasEnabled && !enabledNow) {
            SQUARES.clear();
        }
        wasEnabled = enabledNow;
        if (wasRibbon && !ribbonNow) {
            RibbonTrail.clear();
        }
        wasRibbon = ribbonNow;

        LocalPlayer player = client.player;
        if (!enabledNow || level == null || player == null) {
            SQUARES.forgetLast();
            return;
        }
        SQUARES.sample(player.getX(), player.getY(), player.getZ(), player.onGround(), cfg.getTeleportMode());
    }

    private static void onWorldRender(LevelRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        RibbonTrailConfig ribbon = RibbonTrailConfig.getInstance();
        if (ribbon.isEnabled()) {
            boolean hidden = !ribbon.isShowInFirstPerson() && client.options.getCameraType().isFirstPerson();
            RibbonTrail.LOCAL.draw(context, client.player, localSpec(), localFadeEnds, hidden);
        }
        TrailConfig cfg = TrailConfig.getInstance();
        if (!cfg.isEnabled() || SQUARES.size() == 0) return;
        if (!cfg.isShowInFirstPerson() && client.options.getCameraType().isFirstPerson()) return;
        SQUARES.render(context, cfg.getLength(), cfg.getSquareSize(), cfg.getOpacityPercent(), cfg.isFadeOut());
    }

    /** Drops every recorded point. */
    public static void clear() {
        SQUARES.clear();
        RibbonTrail.clear();
    }
}
