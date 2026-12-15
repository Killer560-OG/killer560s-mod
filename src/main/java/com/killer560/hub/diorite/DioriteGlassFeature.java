package com.killer560.hub.diorite;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.regex.Pattern;
import com.killer560.hub.compat.McBlocks;

/**
 * "I Hate Diorite": client-side {@code Level#setBlock} swap of the F7/M7 Storm-phase pillars' diorite blocks for stained
 * glass, so you can see Storm through them. Glass has the same collision box, so movement and hitboxes are unchanged. Cheat
 * build only: it exposes what a normal client could not see.
 */
public final class DioriteGlassFeature {

    private static final Pattern STORM_START_REGEX =
            Pattern.compile("^\\[BOSS] Storm: Pathetic Maxor, just like expected\\.$");
    private static final Pattern STORM_END_REGEX =
            Pattern.compile("^\\[BOSS] Storm: I should have known that I stood no chance\\.$");

    private static final int RADIUS = 3;
    private static final int HEIGHT = 37;

    private record Pillar(BlockPos center, BlockState glass) {
    }

    private static final Pillar[] PILLARS = {
            new Pillar(new BlockPos(46, 169, 41), McBlocks.LIME_STAINED_GLASS.defaultBlockState()),
            new Pillar(new BlockPos(46, 169, 65), McBlocks.YELLOW_STAINED_GLASS.defaultBlockState()),
            new Pillar(new BlockPos(100, 169, 65), McBlocks.PURPLE_STAINED_GLASS.defaultBlockState()),
            new Pillar(new BlockPos(100, 169, 41), McBlocks.RED_STAINED_GLASS.defaultBlockState()),
    };

    /** Glass in the world cannot be kept out of a capture: while Stream Safe covers this, the pillars stay diorite. */
    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE = com.killer560.hub.util.StreamSafeOverlay.key(
            "I Hate Diorite", com.killer560.hub.util.StreamSafeOverlay.Category.BLOCKS);
    /** Real state of every pillar block swapped to glass (at most four pillars), emptied with the level. */
    private static final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<BlockState> SAVED =
            new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    private static net.minecraft.world.level.Level savedLevel;

    private static boolean stormPhaseActive = false;
    private static boolean wasInDungeon = false;
    private static int tickCounter = 0;

    private DioriteGlassFeature() {
    }

    public static void register() {
        // ChatObserver, not Fabric CHAT/GAME: other mods can cancel a server line via ALLOW_GAME and re-add their own copy,
        // which Fabric listeners never see. Triggers are exact/anchored server-format lines, so this mod's own messages can't match.
        ChatObserver.subscribe(DioriteGlassFeature::onChatMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("DioriteGlassFeature", client -> tick(client)));
    }

    private static void onChatMessage(Component message) {
        if (!DioriteGlassConfig.getInstance().isEnabled()) {
            return;
        }
        String raw = ChatObserver.strip(message);
        if (STORM_START_REGEX.matcher(raw).matches()) {
            stormPhaseActive = true;
        } else if (STORM_END_REGEX.matcher(raw).matches()) {
            stormPhaseActive = false;
        }
    }

    /** The glass for a diorite block at {@code pos}, or null. Called by the level mixin the moment a server block change is
     *  applied, so a pillar that is lowered or rebuilt shows glass the same tick. */
    public static BlockState glassFor(BlockPos pos, BlockState state) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || state == null) {
            return null;
        }
        Block block = state.getBlock();
        if (block != Blocks.DIORITE && block != Blocks.POLISHED_DIORITE) {
            return null;
        }
        if (!active()) {
            return null;
        }
        Pillar pillar = pillarAt(pos);
        if (pillar == null) {
            return null;
        }
        SAVED.put(pos.asLong(), state);
        return pillar.glass();
    }

    /** Test hook: how many pillar blocks are shown as glass now. */
    public static int swapped() {
        return SAVED.size();
    }

    /** Puts the diorite back where the glass still stands (switched off, or Stream Safe now covers it). */
    private static void restore(Minecraft client) {
        if (client.level != null && client.level == savedLevel) {
            for (var e : SAVED.long2ObjectEntrySet()) {
                BlockPos pos = BlockPos.of(e.getLongKey());
                if (isPillarGlass(pos, client.level.getBlockState(pos))) {
                    client.level.setBlock(pos, e.getValue(), 19);
                }
            }
        }
        SAVED.clear();
    }

    /** Whether {@code state} at {@code pos} is this feature's glass standing in for a pillar's diorite (any build). */
    public static boolean isPillarGlass(BlockPos pos, BlockState state) {
        Pillar pillar = pillarAt(pos);
        return pillar != null && state == pillar.glass();
    }

    private static Pillar pillarAt(BlockPos pos) {
        for (Pillar pillar : PILLARS) {
            BlockPos c = pillar.center();
            if (Math.abs(pos.getX() - c.getX()) <= RADIUS && Math.abs(pos.getZ() - c.getZ()) <= RADIUS
                    && pos.getY() >= c.getY() && pos.getY() <= c.getY() + HEIGHT) {
                return pillar;
            }
        }
        return null;
    }

    /** In the F7/M7 boss with the setting on - the whole boss, not only Storm's phase. */
    public static boolean active() {
        return DioriteGlassConfig.getInstance().isEnabled() && DungeonState.isF7OrM7() && DungeonState.isBossPhaseActive()
                && !SAFE.on();
    }

    private static void tick(Minecraft client) {
        boolean inDungeon = DungeonState.isInDungeon();
        if (!inDungeon && wasInDungeon) {
            stormPhaseActive = false;
        }
        wasInDungeon = inDungeon;

        if (client.level != savedLevel) {
            SAVED.clear();
            savedLevel = client.level;
        }
        if (!active() || client.level == null || client.player == null) {
            if (!SAVED.isEmpty()) {
                restore(client);
            }
            return;
        }
        // The per-block scan is cheap but not free: throttled to every 10 ticks (0.5s).
        if (tickCounter++ % 10 != 0) {
            return;
        }
        for (Pillar pillar : PILLARS) {
            BlockPos min = pillar.center().offset(-RADIUS, 0, -RADIUS);
            BlockPos max = pillar.center().offset(RADIUS, HEIGHT, RADIUS);
            for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
                BlockState cur = client.level.getBlockState(pos);
                if (glassFor(pos, cur) != null) {
                    client.level.setBlock(pos.immutable(), pillar.glass(), 19);
                }
            }
        }
    }
}
