package com.killer560.hub.macrostop;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.Keys;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * What stops a macro. Every macro registers once as a {@link Kind#CLICK} macro (clicks in menus), a {@link Kind#MOVEMENT}
 * macro (moves him) or an {@link Kind#EMERGENCY} one (own stop rules). {@code MacroStopKeyMixin} / {@code MacroStopMouseMixin}
 * hand every fresh raw press here, ahead of every screen, so Block Input or a menu cannot hide it.
 * <ul>
 *   <li>Escape and the Emergency Cancel Key ({@link MacroStopConfig}) stop CLICK and MOVEMENT macros, with no screen, a container or a sign open.</li>
 *   <li>A movement key or the chat / command key, with no screen open, stops a movement macro.</li>
 *   <li>Nothing else does; keys typed into a non-container screen (chat, this mod's menu) never count.</li>
 * </ul>
 * A macro's own Start/Stop key is its own business. Only presses count, never releases or repeats.
 * <p>
 * The Emergency Cancel Key stops everything automatic: EMERGENCY macros stop only on it, and automation with nothing to
 * stop (auras, triggerbots, auto puzzles, Auto I4...) is held: {@code util/ActionGate} refuses every automated
 * interaction (his own binds excepted), Zero Ping Etherwarp's own warps are not sent, Auto Routes and AP3 start no node.
 * The hold ends on a second press with nothing running, a world change, or when he starts a click or movement macro.
 * A hold set from his phone outlives world changes: he is not there to see automation come back. A macro that starts by
 * itself must check {@link #emergencyHeld} first, or its start reads as his and ends the hold.
 */
public final class MacroStop {

    public enum Kind {
        /** Clicks in menus: Escape or the Emergency Cancel Key. */
        CLICK,
        /** Moves him: also a movement key or the chat key, with no screen open. */
        MOVEMENT,
        /** Has stop rules of its own (Auto Routes, AP3...): only the Emergency Cancel Key, here. */
        EMERGENCY
    }

    /** What a macro wants done with a press: the stop decision is made here; the macro says whether the press still reaches the game. */
    @FunctionalInterface
    public interface Swallow {
        /** @param stopped whether this press just stopped the macro
         *  @return true to cancel the press */
        boolean swallow(int code, boolean stopped, Screen screen);
    }

    private record Macro(String name, Kind kind, BooleanSupplier running, Consumer<String> stop, Swallow swallow) {
    }

    private static final List<Macro> MACROS = new CopyOnWriteArrayList<>();
    /** Run when an emergency hold starts (the auto puzzles reset themselves). */
    private static final List<Runnable> ON_EMERGENCY = new CopyOnWriteArrayList<>();
    private static volatile boolean emergencyHold = false;
    /** The hold was set from his phone. */
    private static volatile boolean remoteHold = false;
    /** Whether a CLICK or MOVEMENT macro was running last tick: one starting releases the hold (he started it). */
    private static boolean userMacroWasRunning = false;
    private static volatile int emergencies = 0;

    static {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("MacroStop.watch", client -> {
            boolean running = false;
            for (Macro m : MACROS) {
                if (m.kind() != Kind.EMERGENCY && running(m)) {
                    running = true;
                    break;
                }
            }
            if (running && !userMacroWasRunning && emergencyHold) {
                release("a macro was started");
            }
            userMacroWasRunning = running;
        }));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register(
                (client, level) -> {
                    if (emergencyHold && !remoteHold) {
                        release("the world changed");
                    }
                });
    }

    /** The last stop (macro name and reason) and how many macros it has stopped - testkit evidence. */
    private static volatile String lastStop = "";
    private static volatile int stops = 0;

    private MacroStop() {
    }

    /** Never swallows: the press does what it always does. */
    public static final Swallow PASS = (code, stopped, screen) -> false;
    /** Swallows the press that stopped it, so it lands on nothing (Auto E-Table: "just stop the script"). */
    public static final Swallow SWALLOW_STOP = (code, stopped, screen) -> stopped;
    /** Swallows the Emergency Cancel Key press that stopped it; Escape still closes the menu as it always did. */
    public static final Swallow SWALLOW_CANCEL_KEY = (code, stopped, screen) -> stopped && code != Keys.ESCAPE;

    public static void register(String name, Kind kind, BooleanSupplier running, Consumer<String> stop) {
        register(name, kind, running, stop, kind == Kind.MOVEMENT ? PASS : SWALLOW_CANCEL_KEY);
    }

    public static void register(String name, Kind kind, BooleanSupplier running, Consumer<String> stop, Swallow swallow) {
        MACROS.add(new Macro(name, kind, running, stop, swallow));
    }

    /** From {@code MacroStopKeyMixin}: a fresh key press (action 1). @return true to cancel it. */
    public static boolean onKey(KeyEvent event, int code) {
        if (!isCancelKey(code) && (MACROS.isEmpty() || !anyRunning())) return false;
        Options o = Minecraft.getInstance().options;
        boolean movement = o.keyUp.matches(event) || o.keyDown.matches(event) || o.keyLeft.matches(event)
                || o.keyRight.matches(event) || o.keyJump.matches(event);
        boolean chat = o.keyChat.matches(event) || o.keyCommand.matches(event);
        return onPress(code, KeyUtil.keyName(code), movement, chat);
    }

    /** From {@code MacroStopMouseMixin}: a fresh mouse button press. Only the Emergency Cancel Key can be one. */
    public static boolean onMouseButton(int button) {
        int code = KeyUtil.codeForMouseButton(button);
        if (!isCancelKey(code) && (MACROS.isEmpty() || !anyRunning())) return false;
        return onPress(code, KeyUtil.bindDisplayName(code), false, false);
    }

    /** Something to do the moment an emergency hold starts (it runs on the render thread, from the key press). */
    public static void onEmergency(Runnable action) { ON_EMERGENCY.add(action); }

    /** True while the Emergency Cancel Key's hold is on: automation acting by itself must not act. */
    public static boolean emergencyHeld() { return emergencyHold; }

    private static BooleanSupplier movementHold = () -> false;

    /** A feature that holds off all automated movement, turning and warping while it works (Map Cycler). */
    public static void setMovementHold(BooleanSupplier held) { movementHold = held; }

    /** True while such a feature works: automation must not start moving him. His own input is never held. */
    public static boolean movementHeld() { return movementHold.getAsBoolean(); }

    /** {@link #emergencyHeld} or {@link #movementHeld}: what automation that moves or turns him asks. */
    public static boolean automationHeld() { return emergencyHold || movementHeld(); }

    /** Stops every running macro that moves him, but {@code except}. */
    public static void stopMovement(String why, String except) {
        ON_EMERGENCY.forEach(Runnable::run); // automation with no macro of its own (puzzles, extra warps) lets go too
        for (Macro m : MACROS) {
            if (m.kind() != Kind.CLICK && !m.name().equals(except) && running(m)) {
                lastStop = m.name() + ": " + why;
                stops++;
                m.stop().accept(why);
            }
        }
    }

    /** Emergency Cancel Key presses that started a hold (testkit). */
    public static int emergencies() { return emergencies; }

    /** Ends the hold (testkit, and the release rules). */
    public static void release(String why) {
        if (!emergencyHold) return;
        emergencyHold = false;
        remoteHold = false;
        com.killer560.hub.util.ModLog.get("killer560smod-macrostop").info("[MacroStop] emergency hold released: {}", why);
        com.killer560.hub.util.ModChat.send("Emergency Cancel", com.killer560.hub.util.ModChat.text("Automation released ("
                + why + ")."));
    }

    private static void startHold(List<String> stopped) {
        emergencyHold = true;
        emergencies++;
        for (Runnable r : ON_EMERGENCY) {
            try {
                r.run();
            } catch (RuntimeException e) {
                com.killer560.hub.util.ModLog.get("killer560smod-macrostop").error("[MacroStop] emergency action failed", e);
            }
        }
        com.killer560.hub.util.ModLog.get("killer560smod-macrostop").info("[MacroStop] emergency hold: stopped {}",
                stopped.isEmpty() ? "nothing running" : stopped);
        com.killer560.hub.util.ModChat.send("Emergency Cancel", com.killer560.hub.util.ModChat.bad("All automation stopped"),
                com.killer560.hub.util.ModChat.text(stopped.isEmpty() ? "" : " (" + String.join(", ", stopped) + ")"),
                com.killer560.hub.util.ModChat.dim(remoteHold ? " - press the Emergency Cancel Key or start a macro to release it."
                        : " - press the key again, change worlds or start a macro to release it."));
    }

    private static void stop(Macro m, String why) {
        lastStop = m.name() + ": " + why;
        stops++;
        try {
            m.stop().accept(why);
        } catch (RuntimeException e) {
            com.killer560.hub.util.ModLog.get("killer560smod-macrostop").error("[MacroStop] stopping {} failed", m.name(), e);
        }
    }

    /** What the Emergency Cancel Key does, but it never releases a hold: a stop from the phone (client thread). @return what it stopped */
    public static List<String> stopEverything(String why) {
        List<String> stopped = runningNames();
        for (Macro m : MACROS) {
            if (running(m)) stop(m, why);
        }
        remoteHold = true;
        startHold(stopped);
        return stopped;
    }

    /** The macros running now. */
    public static List<String> runningNames() {
        List<String> names = new java.util.ArrayList<>();
        for (Macro m : MACROS) {
            if (running(m)) names.add(m.name());
        }
        return names;
    }

    private static boolean isCancelKey(int code) {
        int cancelKey = MacroStopConfig.getInstance().getEmergencyCancelKeyCode();
        return cancelKey != KeyUtil.NONE && code == cancelKey;
    }

    /** True while a registered macro not named in {@code except} runs: a menu macro waits instead of opening over it. */
    public static boolean otherRunning(String... except) {
        for (Macro m : MACROS) {
            if (running(m) && !java.util.Arrays.asList(except).contains(m.name())) return true;
        }
        return false;
    }

    private static boolean anyRunning() {
        for (Macro m : MACROS) {
            if (running(m)) return true;
        }
        return false;
    }

    private static boolean running(Macro m) {
        try {
            return m.running().getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The rule itself, without the game (the testkit drives it directly too).
     * @return true to cancel the press
     */
    public static boolean onPress(int code, String keyName, boolean movementKey, boolean chatKey) {
        Screen screen = McCompat.screen(Minecraft.getInstance());
        // A sign is not typing here: the only sign open during a macro is Bazaar Flip's amount sign, which Escape / the
        // Emergency Cancel Key must still stop.
        boolean typing = screen != null && !(screen instanceof AbstractContainerScreen<?>)
                && !(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen);
        int cancelKey = MacroStopConfig.getInstance().getEmergencyCancelKeyCode();
        boolean escape = !typing && code == Keys.ESCAPE;
        boolean emergency = !typing && cancelKey != KeyUtil.NONE && code == cancelKey;
        boolean worldKey = screen == null && (movementKey || chatKey);
        String why = emergency ? "the Emergency Cancel Key (" + keyName + ")"
                : escape ? "Escape" : chatKey ? "opening chat (" + keyName + ")" : "the " + keyName + " key";
        boolean cancel = false;
        List<String> stopped = new java.util.ArrayList<>();
        for (Macro m : MACROS) {
            if (!running(m)) continue;
            boolean stop = emergency || (m.kind() != Kind.EMERGENCY && escape)
                    || (m.kind() == Kind.MOVEMENT && worldKey);
            if (stop) {
                stopped.add(m.name());
                stop(m, why);
            }
            if (m.swallow().swallow(code, stop, screen)) {
                cancel = true;
            }
        }
        if (emergency) {
            if (emergencyHold && stopped.isEmpty()) {
                release("the Emergency Cancel Key again");
            } else {
                startHold(stopped);
            }
            cancel = true; // the panic button lands on nothing else
        }
        return cancel;
    }

    /** "Auto E-Table: Escape" - the last macro this stopped and why (testkit). */
    public static String lastStop() { return lastStop; }

    public static int stops() { return stops; }

    /** The names of the registered macros (testkit). */
    public static List<String> registered() { return MACROS.stream().map(m -> m.kind() + " " + m.name()).toList(); }
}
