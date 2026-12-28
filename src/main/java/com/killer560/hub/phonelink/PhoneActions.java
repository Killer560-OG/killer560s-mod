package com.killer560.hub.phonelink;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.OutgoingChat;
import com.killer560.hub.util.ServerCommands;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.function.Consumer;

/**
 * Everything a phone can make the game do: this list and nothing else. No action takes a command or a key: a warp is picked from
 * {@link #WARPS}, a setting from the Flipper's own, and a chat line goes out behind /ac, /pc or /gc, so no text can become a command.
 * Client thread only.
 */
final class PhoneActions {

    /** Whether this jar has the flippers. */
    static final boolean FLIPPER = BuildVariant.CHEAT_FEATURES_ENABLED;

    /** id, name, command. */
    static final String[][] WARPS = {{"hub", "Hub", "hub"}, {"is", "Your Island", "is"}, {"dungeon_hub", "Dungeon Hub", "warp dungeon_hub"},
            {"dwarves", "Dwarven Mines", "warp dwarves"}, {"basecamp", "Glacite Base Camp", "warp basecamp"}, {"crystals", "Crystal Hollows", "warp crystals"},
            {"gold", "Gold Mine", "warp gold"}, {"deep", "Deep Caverns", "warp deep"}, {"barn", "Farming Islands", "warp barn"},
            {"park", "The Park", "warp park"}, {"moonglade", "Galatea", "warp moonglade"}, {"spider", "Spider's Den", "warp spider"},
            {"end", "The End", "warp end"}, {"isle", "Crimson Isle", "warp isle"}, {"bayou", "Backwater Bayou", "warp bayou"},
            {"lotus", "Lotus Atoll", "warp lotus"}, {"safari", "Safari", "warp safari"}, {"torrhus", "Torrhus Canyon", "warp torrhus"},
            {"jerry", "Jerry's Workshop", "warp jerry"}};

    static final int MAX_CHAT = 100;
    /** How long a command may wait for a free tick before it is refused. */
    private static final int WAIT_TICKS = 20;

    record Result(boolean ok, String code, String text) {
        static Result ok(String text) { return new Result(true, "ok", text); }

        static Result no(String code, String text) { return new Result(false, code, text); }
    }

    /** What an action will do. Without a title it runs at once, with one only after the phone's confirm. */
    record Plan(Result refused, String title, String text, Consumer<Consumer<Result>> run) {
        static Plan no(String code, String text) { return new Plan(Result.no(code, text), null, null, null); }

        static Plan now(java.util.function.Supplier<Result> run) { return new Plan(null, null, null, done -> done.accept(run.get())); }

        static Plan ask(String title, String text, Consumer<Consumer<Result>> run) { return new Plan(null, title, text, run); }
    }

    private static String waiting;
    private static int waited;
    private static Consumer<Result> waitingDone;

    private PhoneActions() {
    }

    /** The actions this PC takes now, as the phone is told. */
    static JsonArray can() {
        PhoneConfig cfg = PhoneConfig.getInstance();
        JsonArray a = new JsonArray();
        List.of("stop", "unpair", "history", "name", "devices", "dev.add", "dev.name", "dev.remove").forEach(a::add);
        if (PhoneRtc.SUPPORTED) {
            a.add("rtc");
            if (cfg.isPlay()) a.add("play");
        }
        if (cfg.isControl()) {
            List.of("warp", "skyblock").forEach(a::add);
            if (FLIPPER) List.of("flip.start", "flip.stop", "flip.set", "ah.relist").forEach(a::add);
            if (BuildVariant.CHEAT_FEATURES_ENABLED && cfg.isChat()) a.add("chat");
        }
        return a;
    }

    /** Checked when it is asked for and again when it is confirmed. */
    static Plan plan(String action, JsonObject args) {
        PhoneConfig cfg = PhoneConfig.getInstance();
        boolean flip = action.startsWith("flip.") || action.equals("ah.relist"), chat = action.equals("chat");
        if (!flip && !chat && !action.equals("warp") && !action.equals("skyblock")) return Plan.no("unknown", "This mod does not know that action.");
        if (chat ? !BuildVariant.CHEAT_FEATURES_ENABLED : flip && !FLIPPER) return Plan.no("build", "This jar does not have that.");
        if (!cfg.isControl()) return Plan.no("off", "Phone Can Control is off in the game.");
        if (chat && !cfg.isChat()) return Plan.no("off", "Phone Can Send Chat is off in the game.");
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            if (chat) return chat(args);
            if (flip) return flip(action, args);
        }
        String no = serverProblem(action.equals("warp"));
        if (no != null) return Plan.no(Minecraft.getInstance().player == null ? "notingame" : "refused", no);
        if (action.equals("skyblock")) {
            return Plan.ask("Rejoin SkyBlock?", "Sends /skyblock." + leaves(), done -> send("skyblock", "Sent /skyblock.", done));
        }
        String to = text(args, "to");
        for (String[] w : WARPS) {
            if (w[0].equals(to)) {
                return Plan.ask("Warp to " + w[1] + "?", "Sends /" + w[2] + "." + leaves(), done -> send(w[2], "Sent /" + w[2] + ".", done));
            }
        }
        return Plan.no("args", "That warp is not in the list.");
    }

    private static Plan chat(JsonObject args) {
        String to = text(args, "to"), cmd = switch (to) {
            case "all" -> "ac ";
            case "party" -> "pc ";
            case "guild" -> "gc ";
            default -> null;
        };
        String typed = text(args, "text"), line = cmd == null ? "" : OutgoingChat.chatSafe(typed.replace("§", ""), cmd);
        if (line.isEmpty() || typed.length() > MAX_CHAT) return Plan.no("args", "A chat line has 1 to " + MAX_CHAT + " characters.");
        String no = serverProblem(false);
        if (no != null) return Plan.no(Minecraft.getInstance().player == null ? "notingame" : "refused", no);
        return Plan.ask("Send to " + to + " chat?", line, done -> send(cmd + line, "Sent.", done));
    }

    private static Plan flip(String action, JsonObject args) {
        // Also what lets javac leave every PhoneFlipper call out of the legit jar, which does not have the class.
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return Plan.no("build", "This jar does not have that.");
        if (action.equals("ah.relist")) {
            if (!PhoneFlipper.relistOn()) return Plan.no("off", "Auto Relist is off.");
            return Plan.ask("Relist now?", "Auto Relist collects and lists your expired and sold auctions again.", done -> {
                if (PhoneFlipper.relistOn()) PhoneFlipper.relist();
                done.accept(PhoneFlipper.relistOn() ? Result.ok("Auto Relist goes next.") : Result.no("off", "Auto Relist is off."));
            });
        }
        if (action.equals("flip.set")) {
            PhoneFlipper.Setting s = PhoneFlipper.setting(text(args, "k"));
            Long v = s == null ? null : s.read(args.get("v"));
            if (v == null) return Plan.no("args", "That setting cannot have that value.");
            return Plan.ask("Change " + s.name() + "?", s.group() + ": " + s.name() + " from " + s.show(s.get().getAsLong()) + " to " + s.show(v) + ".", done -> {
                s.set().accept(v);
                s.save().run();
                done.accept(Result.ok(s.name() + ": " + s.show(s.get().getAsLong())));
            });
        }
        String side = text(args, "side"), name = side.equals("bazaar") ? "Bazaar Flipper" : "AH Flipper";
        if (!side.equals("bazaar") && !side.equals("ah")) return Plan.no("args", "Which flipper?");
        boolean bazaar = side.equals("bazaar");
        if (action.equals("flip.stop")) {
            return Plan.now(() -> {
                PhoneFlipper.stop(bazaar);
                return Result.ok(name + " stopped.");
            });
        }
        if (!action.equals("flip.start")) return Plan.no("unknown", "This mod does not know that action.");
        if (!PhoneFlipper.on(bazaar)) return Plan.no("off", name + " is off in the Flipper settings, or you are not on SkyBlock.");
        return Plan.ask("Start the " + name + "?", "It spends your coins by itself until it stops or you stop it.", done -> {
            if (terminalOpen()) {
                done.accept(Result.no("refused", TERMINAL));
                return;
            }
            String no = PhoneFlipper.start(bazaar);
            if (no == null) MacroStop.release("started from your phone");
            done.accept(no == null ? Result.ok(name + " started.") : Result.no("refused", no));
        });
    }

    /** Always works, with every switch off too. @return what it stopped */
    static List<String> stopEverything() {
        dropWaiting();
        List<String> stopped = MacroStop.stopEverything("Stop Everything on your phone");
        Activities.stopAll();
        return stopped;
    }

    static void dropWaiting() {
        Consumer<Result> done = waitingDone;
        waiting = null;
        waitingDone = null;
        if (done != null) done.accept(Result.no("stopped", "Stopped before it was sent."));
    }

    private static String serverProblem(boolean skyblock) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return "The game is not on a server.";
        if (mc.hasSingleplayerServer()) return null;
        return !AttackCooldown.onHypixel(mc) ? "The game is not on Hypixel."
                : skyblock && !SkyblockGate.isOnSkyblock() ? "The game is not on SkyBlock. Use Rejoin SkyBlock first." : null;
    }

    private static String leaves() {
        List<String> running = MacroStop.runningNames();
        return (DungeonState.isInDungeon() ? " You are in a dungeon: this leaves it." : "")
                + (running.isEmpty() ? "" : " Running now: " + String.join(", ", running) + ".");
    }

    private static final String TERMINAL = "A terminal is open in the game. Nothing was sent.";

    /** A command then would close it: see {@link OutgoingChat}. */
    private static boolean terminalOpen() {
        return HudVisibility.isTerminalMenu(McCompat.screen(Minecraft.getInstance()));
    }

    private static void send(String command, String said, Consumer<Result> done) {
        if (waiting != null) {
            done.accept(Result.no("refused", "Another command is still waiting."));
            return;
        }
        waiting = command;
        waited = 0;
        waitingDone = r -> done.accept(r == null ? Result.ok(said) : r);
    }

    /** Start of a client tick: the waiting command goes when the tick is free and he stands still (a command in a walk flags ChatC). */
    static void tick(Minecraft mc) {
        if (waiting == null) return;
        Result r;
        if (serverProblem(false) != null) {
            r = Result.no("notingame", "The game left the server.");
        } else if (terminalOpen()) {
            r = Result.no("refused", TERMINAL);
        } else if (OutgoingChat.standingStill() && ActionGate.tryAct(ActionGate.Actor.PHONE_CMD)) {
            r = ServerCommands.toServer(waiting) ? null : Result.no("refused", "The mod did not let that command out.");
        } else if (++waited < WAIT_TICKS) {
            return;
        } else {
            r = Result.no("refused", OutgoingChat.standingStill() ? "The game was busy. Nothing was sent." : "You are moving in the game. Nothing was sent.");
        }
        Consumer<Result> done = waitingDone;
        waiting = null;
        waitingDone = null;
        done.accept(r);
    }

    static String text(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }
}
