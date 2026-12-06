package com.killer560.hub;

import com.killer560.hub.bugreport.ReportSnapshot;
import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.profiles.BlankProfile;
import com.killer560.hub.util.AutoHooks;
import com.killer560.hub.util.RemoveFor20;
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
final class LegacyAutoHooks {

    private LegacyAutoHooks() {
    }

    static void install() {
        AutoHooks.cheatsDisabled = () -> com.killer560.hub.streamer.StreamerMode.disablesCheats();
        AutoHooks.serverStill = () -> com.killer560.hub.invwalk.InventoryWalkFeature.serverHasStillInput();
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
        AutoHooks.useSent = (player, hand) -> com.killer560.hub.miningqol.FiestaFlask.onUse(player, hand);

        ServerCommands.blocker(command -> com.killer560.hub.creationcooldown.CreationCooldownFeature.blocks(command));
        ServerCommands.localServer = command -> com.killer560.hub.roomsim.SimCommandRoots.answers(command);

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

        com.killer560.hub.util.aimbank.TurnBank.assets = new com.killer560.hub.util.aimbank.TurnBank.Assets() {
            @Override
            public void request(String name) {
                com.killer560.hub.mainmenu.ThemeAssets.request(name);
            }

            @Override
            public void runInBackground(Runnable task) {
                com.killer560.hub.mainmenu.ThemeAssets.runInBackground(task);
            }

            @Override
            public java.nio.file.Path cachedNow(String name) {
                return com.killer560.hub.mainmenu.ThemeAssets.cachedNow(name);
            }
        };

        BlankProfile.extraSwitch("Auto Trap", () -> com.killer560.hub.autotrap.AutoTrap.setEnabled(false));

        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            // Each config is looked up on every press: a profile apply reloads it.
            ModuleKeybinds.addExtra(ModuleKeybinds.THORN_TRIGGERBOT_ID, "Thorn Triggerbot", ModuleKeybinds.THORN_TRIGGERBOT_LABEL,
                    () -> com.killer560.hub.thorn.ThornConfig.getInstance().isTriggerbotRaw(),
                    v -> com.killer560.hub.thorn.ThornConfig.getInstance().setTriggerbot(v),
                    () -> com.killer560.hub.thorn.ThornConfig.getInstance().save());
            ModuleKeybinds.addExtra(ModuleKeybinds.SECRET_TRIGGERBOT_ID, "Secret Triggerbot", ModuleKeybinds.SECRET_TRIGGERBOT_LABEL,
                    () -> com.killer560.hub.secrettrigger.SecretTriggerbotConfig.getInstance().isEnabled(),
                    v -> com.killer560.hub.secrettrigger.SecretTriggerbotConfig.getInstance().setEnabled(v),
                    () -> com.killer560.hub.secrettrigger.SecretTriggerbotConfig.getInstance().save());
            if (RemoveFor20.ACTIVE) {
                ModuleKeybinds.addExtra(ModuleKeybinds.STRUCTURE_SCANNER_ID, "Structure Scanner", ModuleKeybinds.STRUCTURE_SCANNER_LABEL,
                        () -> com.killer560.hub.mining.scanner.StructureScannerConfig.getInstance().isEnabled(),
                        v -> com.killer560.hub.mining.scanner.StructureScannerConfig.getInstance().setEnabled(v),
                        () -> com.killer560.hub.mining.scanner.StructureScannerConfig.getInstance().save());
            }
            ModuleKeybinds.addExtra(ModuleKeybinds.MAP_CYCLER_RUN_ID, "Map Cycler", "Cycle Keybind",
                    () -> com.killer560.hub.mapcycler.MapCyclerFeature.isRunning(),
                    v -> com.killer560.hub.mapcycler.MapCyclerFeature.setRunning(v), () -> { });
            ModuleKeybinds.oldBind = () -> com.killer560.hub.autosecret.DungeonsAutopilot.takeOldBind();
        }

        reportLines();
    }

    /** automation.txt of a bug report; core's own lines sit at 20 and 40. */
    private static void reportLines() {
        ReportSnapshot.line(10, "In a dungeon", () -> com.killer560.hub.secrets.DungeonState.isInDungeon());
        ReportSnapshot.line(10, "Dungeon floor", () -> com.killer560.hub.secrets.DungeonState.getFloor());
        ReportSnapshot.line(10, "F7/M7 boss phase", () -> com.killer560.hub.secrets.DungeonState.isBossPhaseActive());
        ReportSnapshot.line(10, "Dungeon run", () -> com.killer560.hub.secrets.DungeonRun.describe());
        ReportSnapshot.line(30, "Server TPS estimate (-1 = unknown)", () -> String.format(java.util.Locale.US, "%.1f",
                com.killer560.hub.lagdisplay.LagDisplayFeature.tps()));
        ReportSnapshot.line(50, "Sim active", () -> com.killer560.hub.roomsim.SimState.isActive());
        ReportSnapshot.line(50, "Sim run running", () -> com.killer560.hub.roomsim.SimRun.isRunning());
        ReportSnapshot.line(50, "Sim co-op host", () -> com.killer560.hub.roomsim.SimHost.status());
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ReportSnapshot.line(60, "Auto Routes running", () -> com.killer560.hub.autoroutes.RouteExecutor.isRunning());
            ReportSnapshot.line(60, "Auto Routes room", () -> com.killer560.hub.autoroutes.RouteExecutor.runningRoom());
            ReportSnapshot.line(60, "Auto Routes last stop", () -> com.killer560.hub.autoroutes.RouteExecutor.stopReason());
            ReportSnapshot.line(60, "Auto Routes last completed room",
                    () -> com.killer560.hub.autoroutes.RouteExecutor.lastCompletedRoom());
            ReportSnapshot.line(60, "AP3 running", () -> com.killer560.hub.ap3.Ap3Executor.isRunning());
            ReportSnapshot.line(60, "AP3 active node", () -> {
                var n = com.killer560.hub.ap3.Ap3Executor.activeNode();
                return n == null ? "none" : String.format(java.util.Locale.US, "%s at %.2f, %.2f, %.2f yaw %.1f pitch %.1f",
                        n.type(), n.x(), n.y(), n.z(), n.yaw(), n.pitch());
            });
            ReportSnapshot.line(60, "AP3 last stop", () -> com.killer560.hub.ap3.Ap3Executor.stopReason());
            ReportSnapshot.line(60, "Auto Clear", () -> com.killer560.hub.autoclear.AutoClearFeature.status());
            ReportSnapshot.line(60, "Blink holding", () -> com.killer560.hub.blink.BlinkFeature.isHolding());
            ReportSnapshot.line(60, "Blink Charge active", () -> com.killer560.hub.blink.BlinkCharge.isActive());
        }
    }
}
