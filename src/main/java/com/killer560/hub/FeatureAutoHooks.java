package com.killer560.hub;

import com.killer560.hub.bugreport.ReportSnapshot;
import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.profiles.BlankProfile;
import com.killer560.hub.util.AutoHooks;
import com.killer560.hub.util.ServerCommands;
import com.killer560.hub.util.ViewAim;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * The features' answers to core's automation hooks (ActionGate, RightClick, HandDigAim, StillHold, ViewAim,
 * ServerCommands), the folded-in toggle keys, the blank profile's extra switch and the bug report's lines. No feature
 * class loads here. A feature that becomes a module takes its lines with it.
 */
final class FeatureAutoHooks {

    private FeatureAutoHooks() {
    }

    static void install() {
        if (com.killer560.hub.modules.Modules.installed("streamer")) AutoHooks.cheatsDisabled = () -> com.killer560.hub.streamer.StreamerMode.disablesCheats();
        if (com.killer560.hub.modules.Modules.installed("lib-movement")) {
            movementHooks();
        }
        ServerCommands.blocker(command -> com.killer560.hub.modules.Modules.installed("creationcooldown")
                && com.killer560.hub.creationcooldown.CreationCooldownFeature.blocks(command));
        cheatKeys();
        reportLines();
    }

    private static void movementHooks() {
        AutoHooks.blink = new AutoHooks.Blink() {
            @Override
            public boolean shotPaused() {
                return com.killer560.hub.blink.BlinkCharge.shotPaused();
            }

            @Override
            public boolean useCarriesLook() {
                return com.killer560.hub.blink.BlinkCharge.inNoBlink();
            }

            @Override
            public boolean lookOwed() {
                return com.killer560.hub.blink.BlinkCharge.lookOwed();
            }

            @Override
            public float[] wireLook() {
                return com.killer560.hub.blink.BlinkCharge.wireLook();
            }
        };
        AutoHooks.etherRays = new AutoHooks.EtherRays() {
            @Override
            public float[] direction(Vec3 eye, Vec3 point) {
                var r = com.killer560.hub.livemap.autoclear.TeleportUtils.getDirection(eye, point);
                return r == null ? null : new float[]{r.yaw(), r.pitch()};
            }

            @Override
            public BlockPos landing(Vec3 eye, float yaw, float pitch, double dist) {
                var land = com.killer560.hub.livemap.autoclear.TeleportUtils.getEtherPos(eye, yaw, pitch, dist);
                return land == null || !land.succeeded() ? null : land.pos();
            }

            @Override
            public boolean landsOn(Vec3 eye, float yaw, float pitch, double dist, BlockPos target) {
                return com.killer560.hub.livemap.autoclear.TeleportUtils.landsOn(eye, yaw, pitch, dist, target);
            }

            @Override
            public boolean holdsOn(Vec3 eye, float yaw, float pitch, double dist, BlockPos target) {
                return com.killer560.hub.livemap.autoclear.TeleportUtils.holdsOn(eye, yaw, pitch, dist, target);
            }

            @Override
            public double sneakEyeHeight() {
                return com.killer560.hub.livemap.autoclear.TeleportUtils.eyeHeight(true);
            }
        };
        AutoHooks.bodyTurned = player -> com.killer560.hub.pathfinding.ShortWalk.rekey(player);

        ViewAim.engine = new ViewAim.Engine() {
            @Override
            public void beginApproach(float yaw, float pitch, boolean hasNext, float nextYaw, float nextPitch) {
                com.killer560.hub.autoroutes.RouteRotation.beginApproach(yaw, pitch, hasNext, nextYaw, nextPitch);
            }

            @Override
            public void follow(float yaw, float pitch) {
                com.killer560.hub.autoroutes.RouteRotation.follow(yaw, pitch);
            }

            @Override
            public void clear() {
                com.killer560.hub.autoroutes.RouteRotation.clear();
            }

            @Override
            public boolean isActive() {
                return com.killer560.hub.autoroutes.RouteRotation.isActive();
            }

            @Override
            public boolean settled(float degrees) {
                return com.killer560.hub.autoroutes.RouteRotation.settled(degrees);
            }

            @Override
            public boolean userMovedCamera(LocalPlayer player) {
                return com.killer560.hub.autoroutes.RouteRotation.userMovedCamera(player);
            }

            @Override
            public void clearUserMoved() {
                com.killer560.hub.autoroutes.RouteRotation.clearUserMoved();
            }

            @Override
            public void frame() {
                com.killer560.hub.autoroutes.RouteRotation.frame();
            }
        };
    }

    private static void cheatKeys() {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            // Each config is looked up on every press: a profile apply reloads it.
            if (com.killer560.hub.modules.Modules.installed("thorn")) {
                ModuleKeybinds.addExtra(ModuleKeybinds.THORN_TRIGGERBOT_ID, "Thorn Triggerbot", ModuleKeybinds.THORN_TRIGGERBOT_LABEL,
                        () -> com.killer560.hub.thorn.ThornConfig.getInstance().isTriggerbotRaw(),
                        v -> com.killer560.hub.thorn.ThornConfig.getInstance().setTriggerbot(v),
                        () -> com.killer560.hub.thorn.ThornConfig.getInstance().save());
            }
            if (com.killer560.hub.modules.Modules.installed("secretaura")) {
                ModuleKeybinds.addExtra(ModuleKeybinds.SECRET_TRIGGERBOT_ID, "Secret Triggerbot", ModuleKeybinds.SECRET_TRIGGERBOT_LABEL,
                        () -> com.killer560.hub.secrettrigger.SecretTriggerbotConfig.getInstance().isEnabled(),
                        v -> com.killer560.hub.secrettrigger.SecretTriggerbotConfig.getInstance().setEnabled(v),
                        () -> com.killer560.hub.secrettrigger.SecretTriggerbotConfig.getInstance().save());
            }
            if (com.killer560.hub.modules.Modules.installed("lib-auto")) ModuleKeybinds.oldBind = () -> com.killer560.hub.autoclear.ClearHooks.takeOldBind == null
                    ? com.killer560.hub.util.KeyUtil.NONE : com.killer560.hub.autoclear.ClearHooks.takeOldBind.getAsInt();
        }
    }

    /** automation.txt of a bug report; core's own lines sit at 20 and 40. */
    private static void reportLines() {
        boolean dungeon = com.killer560.hub.modules.Modules.installed("lib-dungeon");
        if (dungeon) ReportSnapshot.line(10, "In a dungeon", () -> com.killer560.hub.secrets.DungeonState.isInDungeon());
        if (dungeon) ReportSnapshot.line(10, "Dungeon floor", () -> com.killer560.hub.secrets.DungeonState.getFloor());
        if (dungeon) ReportSnapshot.line(10, "F7/M7 boss phase", () -> com.killer560.hub.secrets.DungeonState.isBossPhaseActive());
        if (dungeon) ReportSnapshot.line(10, "Dungeon run", () -> com.killer560.hub.secrets.DungeonRun.describe());
        if (dungeon) ReportSnapshot.line(50, "Sim active", () -> com.killer560.hub.dungeon.SimHooks.isActive());
        if (BuildVariant.CHEAT_FEATURES_ENABLED && com.killer560.hub.modules.Modules.installed("lib-movement")) {
            if (com.killer560.hub.modules.Modules.installed("lib-auto")) ReportSnapshot.line(62, "Auto Clear", () -> com.killer560.hub.autoclear.ClearHooks.status.get());
            ReportSnapshot.line(62, "Blink holding", () -> com.killer560.hub.pathfinding.MoveHooks.blinkHolding.getAsBoolean());
            ReportSnapshot.line(62, "Blink Charge active", () -> com.killer560.hub.blink.BlinkCharge.isActive());
        }
    }
}
