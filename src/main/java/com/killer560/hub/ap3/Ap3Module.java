package com.killer560.hub.ap3;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.bugreport.BugReportFeature;
import com.killer560.hub.gui.tab.Ap3Tab;
import com.killer560.hub.gui.tab.FreezeStateTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.pathfinding.MoveHooks;
import com.killer560.hub.pathfinding.TrapWalk;
import com.killer560.hub.profiles.ProfileManager;
import com.killer560.hub.bugreport.ReportSnapshot;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntFunction;

/**
 * AP3 and Freeze State as one module (cards in the cheat build only). ModBoot loads it at AP3's old place in the boot
 * ({@code Modules.loadHere("ap3")}), so its event handlers keep their order against every feature's.
 */
public final class Ap3Module implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        MoveHooks.ap3 = new Reads();
        TrapWalk.impl = new Walker();
        Ap3Feature.register();
        HudElementRegistry.register(Ap3Feature.STOPWATCH_HUD);
        Ap3EditInput.register();
        Ap3Commands.register();
        Ap3Keybinds.register();

        Activities.register("ap3", Ap3Executor::isRunning, Ap3Executor::isDriving, () -> "AP3", Ap3Executor::stop);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ChatObserver.subscribe(line -> Ap3TrapWalk.onChat(ChatObserver.strip(line)));
            ReportSnapshot.line(61, "AP3 running", Ap3Executor::isRunning);
            ReportSnapshot.line(61, "AP3 active node", () -> {
                var n = Ap3Executor.activeNode();
                return n == null ? "none" : String.format(Locale.US, "%s at %.2f, %.2f, %.2f yaw %.1f pitch %.1f",
                        n.type(), n.x(), n.y(), n.z(), n.yaw(), n.pitch());
            });
            ReportSnapshot.line(61, "AP3 last stop", Ap3Executor::stopReason);
        }
        BugReportFeature.CONTENT.add(Ap3Store::file);
        ProfileManager.SHARED_STORES.add(Ap3Store::reload);

        ctx.menuFile();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", Ap3Tab::new);
            ctx.card("Dungeons", FreezeStateTab::new);
        }
        ctx.searchCommand("ap3", "Ap3Tab");
        ctx.config(Ap3Config::load);
        ctx.config(Ap3Store::reloadIfSwitched);
    }

    /** Auto Routes' path walker and aligner, answered by AP3's planner. */
    private static final class Walker implements TrapWalk.Impl {
        @Override
        public void begin(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what,
                          TrapWalk.SavedWalk saved, Consumer<TrapWalk.SavedWalk> planned,
                          IntFunction<TrapWalk.SavedWalk> bySpeed, boolean passThrough, double[][] viaReal) {
            Ap3TrapWalk.begin(client, player, to, halfX, halfZ, what, saved, planned, bySpeed, passThrough, viaReal);
        }

        @Override
        public void beginAlign(Minecraft client, LocalPlayer player, Vec3 to, double halfX, double halfZ, String what, boolean rewalk) {
            Ap3TrapWalk.beginAlign(client, player, to, halfX, halfZ, what, rewalk);
        }

        @Override
        public void cancel(String why) {
            Ap3TrapWalk.cancel(why);
        }

        @Override
        public void onCorrection(Minecraft client, LocalPlayer player) {
            Ap3TrapWalk.onCorrection(client, player);
        }

        @Override
        public TrapWalk.Drive tick(Minecraft client, LocalPlayer player) {
            return Ap3TrapWalk.tick(client, player);
        }

        @Override
        public TrapWalk.Phase phase() {
            return Ap3TrapWalk.phase();
        }

        @Override
        public String refusal() {
            return Ap3TrapWalk.refusal();
        }

        @Override
        public void runOut() {
            Ap3TrapWalk.runOut();
        }

        @Override
        public int ticksToOut() {
            return Ap3TrapWalk.ticksToOut();
        }

        @Override
        public boolean sneakOut() {
            return Ap3TrapWalk.sneakOut();
        }

        @Override
        public boolean endsShort(LocalPlayer player, TrapWalk.SavedWalk w, Vec3 to) {
            return Ap3TrapWalk.endsShort(player, w, to);
        }

        @Override
        public boolean prePlanning() {
            return Ap3TrapWalk.prePlanning();
        }

        @Override
        public boolean prePlan(Minecraft client, LocalPlayer player, Vec3 from, Vec3 to, double half, String what,
                               Consumer<TrapWalk.SavedWalk> done) {
            return Ap3TrapWalk.prePlan(client, player, from, to, half, what, done);
        }
    }

    /** What the other features read from AP3 (movement library hook). */
    private static final class Reads implements MoveHooks.Ap3Reads {
        @Override
        public boolean frozen() {
            return Ap3FreezeState.isFrozen();
        }

        @Override
        public boolean owns() {
            return Ap3FreezeState.isFrozen() || Ap3Executor.isSessionActive();
        }

        @Override
        public boolean driving() {
            return Ap3Executor.isSessionActive() && (Ap3Executor.isDriving() || Ap3Executor.isInputOverridden());
        }

        @Override
        public boolean holdsHand() {
            return Ap3Executor.holdsHisHand();
        }

        @Override
        public float freezeYaw() {
            return Ap3FreezeState.viewYaw();
        }

        @Override
        public float freezePitch() {
            return Ap3FreezeState.viewPitch();
        }

        @Override
        public float walkYaw() {
            return Ap3Executor.frozenViewYaw();
        }

        @Override
        public float walkPitch() {
            return Ap3Executor.frozenViewPitch();
        }

        @Override
        public boolean keeps(Level level, BlockPos pos) {
            return Ap3RouteLean.keeps(level, pos);
        }
    }
}
