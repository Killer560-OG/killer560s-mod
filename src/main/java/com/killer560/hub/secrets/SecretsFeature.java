package com.killer560.hub.secrets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Locale;

/** Expands the interaction hitbox of levers, buttons, chests and Wither Essence skulls. Gated on the master
 *  toggle, a Hypixel/p3sim connection and each block's own toggle, plus the optional "Dungeons Only" (inside a
 *  run) and "Boss Only" (levers and buttons, boss fight only) gates, see {@link DungeonState}. */
public final class SecretsFeature {

    private SecretsFeature() {
    }

    /** The block mixins' {@code getShape} runs during {@code Blocks.<clinit>}, before
     *  {@code Minecraft.getInstance()} exists, hence the null guard. */
    private static boolean isOnDungeonServer() {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return false;
        if (com.killer560.hub.util.HypixelServer.byBrand(client)) return true;
        ServerData server = client.getCurrentServer();
        // The mod's own dungeon sim counts.
        if (server == null || server.ip == null) return com.killer560.hub.dungeon.SimHooks.canAct(client);
        // Called by every getShape: the verdict is cached per address object.
        if (com.killer560.hub.dungeon.SimHooks.isGuest(client)) return true; // a co-op sim guest (read-only)
        IpVerdict last = lastIpVerdict;
        if (last != null && last.ip == server.ip) return last.dungeon;
        String ip = server.ip.toLowerCase(Locale.US);
        boolean dungeon = ip.contains("hypixel.net") || ip.contains("p3sim.net");
        lastIpVerdict = new IpVerdict(server.ip, dungeon);
        return dungeon;
    }

    private record IpVerdict(String ip, boolean dungeon) {
    }

    /** Read from the render thread and the integrated server's thread alike; the record is immutable. */
    private static volatile IpVerdict lastIpVerdict;

    public static boolean shouldExpandLevers() {
        SecretsConfig cfg = SecretsConfig.getInstance();
        if (!cfg.isMasterEnabled() || !cfg.isLeversEnabled() || !isOnDungeonServer() || !passesDungeonsOnlyGate(cfg)) {
            return false;
        }
        return !cfg.isBossOnly() || DungeonState.isBossPhaseActive();
    }

    public static boolean shouldExpandButtons() {
        SecretsConfig cfg = SecretsConfig.getInstance();
        if (!cfg.isMasterEnabled() || !cfg.isButtonsEnabled() || !isOnDungeonServer() || !passesDungeonsOnlyGate(cfg)) {
            return false;
        }
        return !cfg.isBossOnly() || DungeonState.isBossPhaseActive();
    }

    public static boolean shouldExpandChests() {
        SecretsConfig cfg = SecretsConfig.getInstance();
        return cfg.isMasterEnabled() && cfg.isChestsEnabled() && isOnDungeonServer() && passesDungeonsOnlyGate(cfg);
    }

    public static boolean shouldExpandEssence() {
        SecretsConfig cfg = SecretsConfig.getInstance();
        return cfg.isMasterEnabled() && cfg.isEssenceEnabled() && isOnDungeonServer() && passesDungeonsOnlyGate(cfg);
    }

    public static boolean isRedstoneKey(BlockGetter level, BlockPos pos) { return SecretSkulls.isRedstoneKey(level, pos); }

    public static boolean isWitherEssence(BlockGetter level, BlockPos pos) { return SecretSkulls.isWitherEssence(level, pos); }

    private static boolean passesDungeonsOnlyGate(SecretsConfig cfg) {
        if (!cfg.isDungeonsOnly()) return true;
        boolean inDungeon = DungeonState.isInDungeon();
        return inDungeon;
    }

    // The "Flat" button option: covers the whole attached face but only an eighth of a block deep.
    public static final VoxelShape BUTTON_FLOOR_SHAPE = Shapes.box(0.0, 0.0, 0.0, 1.0, 0.125, 1.0);
    public static final VoxelShape BUTTON_CEILING_SHAPE = Shapes.box(0.0, 0.875, 0.0, 1.0, 1.0, 1.0);
    public static final VoxelShape BUTTON_NORTH_SHAPE = Shapes.box(0.0, 0.0, 0.875, 1.0, 1.0, 1.0);
    public static final VoxelShape BUTTON_SOUTH_SHAPE = Shapes.box(0.0, 0.0, 0.0, 1.0, 1.0, 0.125);
    public static final VoxelShape BUTTON_WEST_SHAPE = Shapes.box(0.875, 0.0, 0.0, 1.0, 1.0, 1.0);
    public static final VoxelShape BUTTON_EAST_SHAPE = Shapes.box(0.0, 0.0, 0.0, 0.125, 1.0, 1.0);

    // Custom shapes: sliders run from vanilla's size (pixels: button 6x4, 2 deep; lever 6x8, 6 deep; chest 14; skull 8) to a full block.
    public static final HitboxSizer BUTTON_SIZER = new HitboxSizer(6, 4, 2);
    public static final HitboxSizer LEVER_SIZER = new HitboxSizer(6, 8, 6);
    public static final HitboxSizer CHEST_SIZER = new HitboxSizer(14, 14, 14);
    public static final HitboxSizer SKULL_SIZER = new HitboxSizer(8, 8, 8);

    /** Minecraft 1.8.9's lever selection box (BlockLever.setBlockBoundsBasedOnState, MCP 9.19: wall 0.375 deep, 0.375 wide, y 0.2-0.8
     *  hugging the block it hangs on; floor 0.5 square, y 0-0.6; ceiling 0.5 square, y 0.4-1). Indexed by wall facing N/E/S/W (0-3), 4 floor, 5 ceiling. */
    private static final VoxelShape[] LEVER_189 = {
            Shapes.box(0.3125, 0.2, 0.625, 0.6875, 0.8, 1.0), Shapes.box(0.0, 0.2, 0.3125, 0.375, 0.8, 0.6875),
            Shapes.box(0.3125, 0.2, 0.0, 0.6875, 0.8, 0.375), Shapes.box(0.625, 0.2, 0.3125, 1.0, 0.8, 0.6875),
            Shapes.box(0.25, 0.0, 0.25, 0.75, 0.6, 0.75), Shapes.box(0.25, 0.4, 0.25, 0.75, 1.0, 0.75)};

    public static VoxelShape lever189(net.minecraft.world.level.block.state.properties.AttachFace face, net.minecraft.core.Direction facing) {
        return switch (face) {
            case FLOOR -> LEVER_189[4];
            case CEILING -> LEVER_189[5];
            case WALL -> switch (facing) { case NORTH -> LEVER_189[0]; case EAST -> LEVER_189[1]; case SOUTH -> LEVER_189[2]; default -> LEVER_189[3]; };
        };
    }

    public static HitboxSizer.Mount mount(net.minecraft.world.level.block.state.properties.AttachFace face) {
        return switch (face) {
            case FLOOR -> HitboxSizer.Mount.FLOOR;
            case CEILING -> HitboxSizer.Mount.CEILING;
            case WALL -> HitboxSizer.Mount.WALL;
        };
    }
}
