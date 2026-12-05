package com.killer560.hub.secrets;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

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
        ServerData server = client.getCurrentServer();
        // The mod's own dungeon sim counts.
        if (server == null || server.ip == null) return com.killer560.hub.roomsim.SimState.canAct(client);
        // Called by every getShape: the verdict is cached per address object.
        if (com.killer560.hub.roomsim.SimState.isGuest(client)) return true; // a co-op sim guest (read-only)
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

    // Wither Essence is a vanilla skull with a custom skin; the profile id is the only way to tell it from decorative heads.
    private static final Set<UUID> WITHER_ESSENCE_PROFILE_IDS = Set.of(
            UUID.fromString("2865274b-3097-394e-8149-ec629c72d850"),
            UUID.fromString("e0f3e929-869e-3dca-9504-54c666ee6f23")
    );

    /** The Redstone Key's skin profile id. */
    private static final UUID REDSTONE_KEY_PROFILE_ID = UUID.fromString("fed95410-aba1-39df-9b95-1d4f361eb66e");

    /** A skull wearing the Redstone Key's skin - by profile id, like {@link #isWitherEssence}, so no decorative head counts. */
    public static boolean isRedstoneKey(BlockGetter level, BlockPos pos) {
        BlockEntity entity = level.getBlockEntity(pos);
        if (!(entity instanceof SkullBlockEntity skull)) return false;
        ResolvableProfile owner = skull.getOwnerProfile();
        GameProfile partial = owner == null ? null : owner.partialProfile();
        return partial != null && REDSTONE_KEY_PROFILE_ID.equals(partial.id());
    }

    public static boolean isWitherEssence(BlockGetter level, BlockPos pos) {
        BlockEntity entity = level.getBlockEntity(pos);
        if (!(entity instanceof SkullBlockEntity skull)) return false;
        ResolvableProfile owner = skull.getOwnerProfile();
        if (owner == null) return false;
        GameProfile partial = owner.partialProfile();
        return partial != null && partial.id() != null && WITHER_ESSENCE_PROFILE_IDS.contains(partial.id());
    }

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

    public static HitboxSizer.Mount mount(net.minecraft.world.level.block.state.properties.AttachFace face) {
        return switch (face) {
            case FLOOR -> HitboxSizer.Mount.FLOOR;
            case CEILING -> HitboxSizer.Mount.CEILING;
            case WALL -> HitboxSizer.Mount.WALL;
        };
    }
}
