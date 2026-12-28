package com.killer560.hub.util;

import com.killer560.hub.modules.Modules;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stops one broken feature from taking the whole game down.
 *
 * <p>An exception thrown out of a tick handler reaches Minecraft's game loop and crashes the client, and a stranger
 * cannot tell which of a hundred features threw. A guarded handler catches, logs with the feature's name, and after
 * {@link #MAX_FAILURES} failures stops calling that handler and says so in chat. It is called again once its card's
 * switch is flipped ({@link #switched}), and once a session by itself in a new world ({@link #off}).
 *
 * <p><b>It deliberately does not fail quietly.</b> Every throw is logged at ERROR with a stack trace, and the first
 * one is announced in chat as well as the disable, so the failure is easy to report.
 */
public final class FeatureGuard {

    private static final Logger LOGGER = ModLog.get("killer560smod-guard");

    /** Three, not one: a throw on a world boundary or a null player recovers; three means it keeps throwing. */
    private static final int MAX_FAILURES = 3;

    private static final Map<String, Integer> FAILURES = new ConcurrentHashMap<>();
    /** Each switched-off handler and the world that happened in (weakly, so a left world can be freed). */
    private static final Map<String, WeakReference<ClientLevel>> DISABLED = new ConcurrentHashMap<>();
    /** Handlers a new world has already brought back this session. */
    private static final Set<String> RETRIED = ConcurrentHashMap.newKeySet();
    /** The module that registered each handler, "" for core. */
    private static final Map<String, String> OWNERS = new ConcurrentHashMap<>();
    /** The module whose registration is running, "" outside one. */
    private static String registering = "";
    /** Set once anything is ever disabled, so the per-tick check is a field read until then. Never cleared by
     *  {@link #reset}: a stale true only costs the lookup it replaced. */
    private static volatile boolean anyDisabled;
    /** Parts whose {@link #module} body threw at start-up, so they never ran. */
    private static final Set<String> NOT_STARTED = ConcurrentHashMap.newKeySet();
    private static boolean toldNotStarted;
    private static final Set<String> READERS_OFF = ConcurrentHashMap.newKeySet();
    /** Part, exception class and throwing line -> how often {@link #worthLogging} saw it. */
    private static final Map<String, Integer> FAULTS = new ConcurrentHashMap<>();

    private FeatureGuard() {
    }

    /** A handler's timing slot; also notes which module it is from. */
    private static int slot(String name) {
        OWNERS.put(name, registering);
        return ModCallbackTimes.slot(name);
    }

    /**
     * Whether {@code name} is switched off. The first new world after that brings it back, once a session only: a feature
     * that fails in every world must not say so in every world.
     */
    private static boolean off(String name, Minecraft client) {
        WeakReference<ClientLevel> in = DISABLED.get(name);
        if (in == null) return false;
        if (client.level == null || client.level == in.get() || !RETRIED.add(name)) return true;
        LOGGER.info("[{}] runs again in a new world", name);
        reset(name);
        return false;
    }

    /** Wraps a START_CLIENT_TICK handler. {@code name} is what the user will see if it has to be disabled. */
    public static ClientTickEvents.StartTick start(String name, ClientTickEvents.StartTick guarded) {
        // Debug-only: the probe (perfprobe/PerfProbe) times the feature's own handler, not this shared wrapper.
        ClientTickEvents.StartTick handler = com.killer560.hub.perfprobe.PerfProbe.wrapListener(ClientTickEvents.StartTick.class, guarded);
        // The try is written out here, not a shared run(Runnable): that allocated a lambda per handler per tick and
        // added a megamorphic call in front of every guarded handler.
        int slot = slot(name);
        return client -> {
            if (anyDisabled && off(name, client)) return;
            long t0 = com.killer560.hub.util.ModCallbackTimes.active ? System.nanoTime() : 0L;
            try {
                handler.onStartTick(client);
            } catch (Throwable t) {
                failed(name, t);
            }
            if (t0 != 0L) {
                com.killer560.hub.util.ModCallbackTimes.add(slot, t0);
            }
        };
    }

    /** Wraps an END_CLIENT_TICK handler. */
    public static ClientTickEvents.EndTick end(String name, ClientTickEvents.EndTick guarded) {
        ClientTickEvents.EndTick handler = com.killer560.hub.perfprobe.PerfProbe.wrapListener(ClientTickEvents.EndTick.class, guarded);
        int slot = slot(name);
        return client -> {
            if (anyDisabled && off(name, client)) return;
            long t0 = com.killer560.hub.util.ModCallbackTimes.active ? System.nanoTime() : 0L;
            try {
                handler.onEndTick(client);
            } catch (Throwable t) {
                failed(name, t);
            }
            if (t0 != 0L) {
                com.killer560.hub.util.ModCallbackTimes.add(slot, t0);
            }
        };
    }

    // ---- gated: skip a switched-off feature with one boolean read (FeatureBits) -----------------------------------

    /**
     * {@link #start} that calls {@code guarded} only while {@link FeatureBits bit} {@code bit} is on - and once more on the
     * first tick it is off (after it was on, and at start-up), so a handler whose switched-off branch clears its state
     * still does that exactly once, on the same tick it did before. Use only when every later switched-off tick of the
     * handler would do nothing (its off branch is a bare return, or a reset of state nothing else writes while off).
     */
    public static ClientTickEvents.StartTick start(String name, int bit, ClientTickEvents.StartTick guarded) {
        ClientTickEvents.StartTick handler = com.killer560.hub.perfprobe.PerfProbe.wrapListener(ClientTickEvents.StartTick.class, guarded);
        boolean[] ranOn = {true};
        int slot = slot(name);
        return client -> {
            if (!FeatureBits.on(bit)) {
                if (!ranOn[0]) {
                    FeatureBits.skipped(bit);
                    return;
                }
                ranOn[0] = false; // the one switched-off call, then skip
            } else {
                ranOn[0] = true;
            }
            if (anyDisabled && off(name, client)) return;
            long t0 = com.killer560.hub.util.ModCallbackTimes.active ? System.nanoTime() : 0L;
            try {
                handler.onStartTick(client);
            } catch (Throwable t) {
                failed(name, t);
            }
            if (t0 != 0L) {
                com.killer560.hub.util.ModCallbackTimes.add(slot, t0);
            }
        };
    }

    /** {@link #end} that calls {@code guarded} only while bit {@code bit} is on, plus its first switched-off tick (see
     *  {@link #start(String, int, ClientTickEvents.StartTick)}). */
    public static ClientTickEvents.EndTick end(String name, int bit, ClientTickEvents.EndTick guarded) {
        ClientTickEvents.EndTick handler = com.killer560.hub.perfprobe.PerfProbe.wrapListener(ClientTickEvents.EndTick.class, guarded);
        boolean[] ranOn = {true};
        int slot = slot(name);
        return client -> {
            if (!FeatureBits.on(bit)) {
                if (!ranOn[0]) {
                    FeatureBits.skipped(bit);
                    return;
                }
                ranOn[0] = false;
            } else {
                ranOn[0] = true;
            }
            if (anyDisabled && off(name, client)) return;
            long t0 = com.killer560.hub.util.ModCallbackTimes.active ? System.nanoTime() : 0L;
            try {
                handler.onEndTick(client);
            } catch (Throwable t) {
                failed(name, t);
            }
            if (t0 != 0L) {
                com.killer560.hub.util.ModCallbackTimes.add(slot, t0);
            }
        };
    }

    /** A level-render listener called only while bit {@code bit} is on. No try/catch is added (as before). */
    public static net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures afterFeatures(
            int bit, net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures listener) {
        var inner = com.killer560.hub.perfprobe.PerfProbe.wrapListener(
                net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures.class, listener);
        boolean kept = HighlightSuppression.isKept(FeatureBits.name(bit));
        return context -> {
            if (!FeatureBits.on(bit)) {
                FeatureBits.skipped(bit);
                return;
            }
            if (kept) HighlightSuppression.keep(true);
            try {
                inner.afterTranslucentFeatures(context);
            } finally {
                if (kept) HighlightSuppression.keep(false);
            }
        };
    }

    /** {@link #afterFeatures} that still calls the listener on its first frame with the bit off, like the gated tick
     *  wrappers, for a listener whose switched-off branch clears what it drew last (once). */
    public static net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures afterFeaturesFlush(
            int bit, net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures listener) {
        var inner = com.killer560.hub.perfprobe.PerfProbe.wrapListener(
                net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures.class, listener);
        boolean[] ranOn = {true};
        boolean kept = HighlightSuppression.isKept(FeatureBits.name(bit));
        return context -> {
            if (!FeatureBits.on(bit)) {
                if (!ranOn[0]) {
                    FeatureBits.skipped(bit);
                    return;
                }
                ranOn[0] = false;
            } else {
                ranOn[0] = true;
            }
            if (kept) HighlightSuppression.keep(true);
            try {
                inner.afterTranslucentFeatures(context);
            } finally {
                if (kept) HighlightSuppression.keep(false);
            }
        };
    }

    /**
     * {@link #afterFeatures} for a highlight that registers on COLLECT_SUBMITS (docs/LESSONS-GUI.md: geometry submitted from
     * AFTER_TRANSLUCENT_FEATURES is dropped or drawn from another frame's camera on some frames).
     */
    public static net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.CollectSubmits collectFeatures(
            int bit, net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures listener) {
        var guarded = afterFeatures(bit, listener);
        return guarded::afterTranslucentFeatures;
    }

    /** {@link #afterFeaturesFlush} for COLLECT_SUBMITS. */
    public static net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.CollectSubmits collectFeaturesFlush(
            int bit, net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentFeatures listener) {
        var guarded = afterFeaturesFlush(bit, listener);
        return guarded::afterTranslucentFeatures;
    }

    /** {@link #afterTerrain} for COLLECT_SUBMITS. */
    public static net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.CollectSubmits collectTerrain(
            int bit, net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentTerrain listener) {
        var guarded = afterTerrain(bit, listener);
        return guarded::afterTranslucentTerrain;
    }

    /** As {@link #afterFeatures}, for AFTER_TRANSLUCENT_TERRAIN. */
    public static net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentTerrain afterTerrain(
            int bit, net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentTerrain listener) {
        var inner = com.killer560.hub.perfprobe.PerfProbe.wrapListener(
                net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AfterTranslucentTerrain.class, listener);
        boolean kept = HighlightSuppression.isKept(FeatureBits.name(bit));
        return context -> {
            if (!FeatureBits.on(bit)) {
                FeatureBits.skipped(bit);
                return;
            }
            if (kept) HighlightSuppression.keep(true);
            try {
                inner.afterTranslucentTerrain(context);
            } finally {
                if (kept) HighlightSuppression.keep(false);
            }
        };
    }

    /**
     * Several END_CLIENT_TICK handlers that are registered back to back, as ONE Fabric listener that runs them in the
     * same order, each guarded under its own name exactly as {@link #end} would. A shared listener saves the
     * per-listener dispatch and wrapper for each one after the first. Only for handlers that would have been registered
     * consecutively, so the order relative to every other listener is unchanged.
     */
    public static ClientTickEvents.EndTick endAll(String[] names, ClientTickEvents.EndTick... guarded) {
        if (names.length != guarded.length) throw new IllegalArgumentException("one name per handler");
        ClientTickEvents.EndTick[] handlers = new ClientTickEvents.EndTick[guarded.length];
        for (int i = 0; i < guarded.length; i++) {
            handlers[i] = com.killer560.hub.perfprobe.PerfProbe.wrapListener(ClientTickEvents.EndTick.class, guarded[i]);
        }
        String[] ns = names.clone();
        int[] slots = new int[ns.length];
        for (int i = 0; i < ns.length; i++) {
            slots[i] = slot(ns[i]);
        }
        return client -> {
            for (int i = 0; i < handlers.length; i++) {
                if (anyDisabled && off(ns[i], client)) continue;
                long t0 = com.killer560.hub.util.ModCallbackTimes.active ? System.nanoTime() : 0L;
                try {
                    handlers[i].onEndTick(client);
                } catch (Throwable t) {
                    failed(ns[i], t);
                }
                if (t0 != 0L) {
                    com.killer560.hub.util.ModCallbackTimes.add(slots[i], t0);
                }
            }
        };
    }

    /**
     * Guards a handler that must NEVER be switched off, however often it throws.
     *
     * <p>For the {@link ActionGate}, and anything else where not running is more dangerous than crashing: the gate holds
     * the mod to one automated interaction per tick, and without it several features could interact on the same tick.
     * So this one keeps being called and keeps catching; only the log volume is held down.
     */
    public static ClientTickEvents.StartTick criticalStart(String name, ClientTickEvents.StartTick guarded) {
        ClientTickEvents.StartTick handler = com.killer560.hub.perfprobe.PerfProbe.wrapListener(ClientTickEvents.StartTick.class, guarded);
        int slot = com.killer560.hub.util.ModCallbackTimes.slot(name);
        return client -> {
            long t0 = com.killer560.hub.util.ModCallbackTimes.active ? System.nanoTime() : 0L;
            try {
                handler.onStartTick(client);
            } catch (Throwable t) {
                int count = countFailure(name);
                if (worthLogging(count)) {
                    LOGGER.error("[{}] threw on tick (failure {}) - NOT disabled, it is load-bearing", name, count, t);
                }
                if (count == 3) {
                    tellPlayer("§c" + name + " is erroring every tick. Automation is not safe right now - "
                            + "turn the cheat features off and send a bug report.");
                }
            }
            if (t0 != 0L) {
                com.killer560.hub.util.ModCallbackTimes.add(slot, t0);
            }
        };
    }

    /** Everything the guard has switched off, every part that never started, and every chat reader taken out. */
    public static Set<String> disabled() {
        Set<String> all = new TreeSet<>(DISABLED.keySet());
        all.addAll(NOT_STARTED);
        all.addAll(READERS_OFF);
        return all;
    }

    /**
     * A switch of a card of {@code module} ("" for core) was flipped: its handlers run again, and so do those of modules
     * without a card, which no switch of their own could bring back. OFF counts as well as ON, so the handler's own
     * switched-off branch drops what it held when it threw and ON starts clean.
     */
    public static void switched(String module) {
        if (!anyDisabled) return;
        for (String name : DISABLED.keySet()) {
            String owner = OWNERS.get(name);
            if (owner.equals(module) || !Modules.hasCard(owner)) {
                LOGGER.info("[{}] runs again: a switch was flipped", name);
                reset(name);
            }
        }
    }

    /** Clears the guard's memory of a handler, so it runs again. */
    private static void reset(String name) {
        DISABLED.remove(name);
        FAILURES.remove(name);
        LAST_FAILURE.remove(name);
    }

    /**
     * How long a failure counts against a feature: five minutes. Three failures inside that really is broken; three
     * unrelated one-offs across an evening must not switch a feature off.
     */
    private static final long FAILURE_WINDOW_MS = 5 * 60 * 1000L;

    /** When each feature last threw, for the window above. */
    private static final java.util.Map<String, Long> LAST_FAILURE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Counts one failure against {@code name}, forgetting a tally that has gone stale. */
    private static int countFailure(String name) {
        long now = System.currentTimeMillis();
        Long last = LAST_FAILURE.put(name, now);
        if (last != null && now - last > FAILURE_WINDOW_MS) {
            // Too long ago to be the same fault: start again from this one.
            FAILURES.remove(name);
        }
        return FAILURES.merge(name, 1, Integer::sum);
    }

    /** Logs, announces and (at {@link #MAX_FAILURES}) disables a guarded handler that threw. */
    private static void failed(String name, Throwable t) {
        int count = countFailure(name);
        LOGGER.error("[{}] threw on tick (failure {} of {})", name, count, MAX_FAILURES, t);
        if (count == 1) {
            tellPlayer("§e" + name + " just errored - it will be switched off if it keeps happening. "
                    + "Please send a bug report.");
        }
        if (count >= MAX_FAILURES) {
            DISABLED.put(name, new WeakReference<>(Minecraft.getInstance().level));
            anyDisabled = true;
            tellPlayer("§c" + name + " has been switched off after " + MAX_FAILURES
                    + " errors, so it cannot crash your game. Everything else is still running. To bring it back, turn "
                    + (Modules.hasCard(OWNERS.get(name)) ? "it" : "any feature") + " off and on in the menu"
                    + (RETRIED.contains(name) ? "." : " or change worlds."));
            LOGGER.error("[{}] switched off after {} failures", name, MAX_FAILURES);
        }
    }

    /** A part with no handler to bring back (a chat reader taken out of its list): off until the game restarts. */
    static void switchedOff(String name, int errors) {
        READERS_OFF.add(name);
        LOGGER.error("[{}] disabled for this session after {} failures", name, errors);
        tellPlayer("§c" + name + " has been switched off for this session after " + errors
                + " errors, so it cannot crash your game. Everything else is still running.");
    }

    /** The first three, then powers of ten: something that throws every tick or frame would bury the log. */
    private static boolean worthLogging(int count) {
        return count <= 3 || Integer.toString(count).matches("10*");
    }

    /** {@link #worthLogging(int)} for each fault of {@code what} by itself, so a new one is never hidden behind an old one. */
    static boolean worthLogging(String what, Throwable t) {
        StackTraceElement[] at = t.getStackTrace();
        return worthLogging(FAULTS.merge(what + " " + t.getClass().getName() + " " + (at.length > 0 ? at[0] : ""), 1, Integer::sum));
    }

    /** For a catch that goes on without {@code what} (a drawing, a reader): the throw reaches the log, not every repeat of it. */
    public static void caught(String what, Throwable t) {
        if (worthLogging(what, t)) {
            LOGGER.error("[{}] threw and was skipped", what, t);
        }
    }

    /** Runs one module's registration; a throw is logged and the module skipped, never the game. Returns whether it ran clean. */
    public static boolean module(String id, Runnable body) {
        String outer = registering;
        registering = id.split("\\.", 2)[0]; // a later step of a module is "id.step"
        try {
            body.run();
            NOT_STARTED.remove(id);
            return true;
        } catch (Throwable t) {
            NOT_STARTED.add(id);
            LOGGER.error("[module {}] failed to register and was skipped", id, t);
            return false;
        } finally {
            registering = outer;
        }
    }

    /** On the first join, the first time there is a chat to say it in: names the parts that did not start. */
    public static void tellNotStarted() {
        if (toldNotStarted || NOT_STARTED.isEmpty()) return;
        toldNotStarted = true;
        List<String> names = NOT_STARTED.stream().sorted().limit(8).toList();
        tellPlayer("§c" + NOT_STARTED.size() + " parts of the mod did not start: " + String.join(", ", names)
                + (names.size() < NOT_STARTED.size() ? ", ..." : "") + ". Everything else is running. Please send a bug report.");
    }

    /** Best-effort chat notice. Never throws. */
    public static void tellPlayer(String message) {
        try {
            ModChat.send("Killer560's Mod", ModChat.text(message));
        } catch (Throwable ignored) {
            // no player yet, or chat unavailable: the log line above is still there
        }
    }
}
