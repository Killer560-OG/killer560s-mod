package com.killer560.hub.autoroutes;

import com.google.gson.JsonParser;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.util.ModChat;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * The whole {@code /ar} (and {@code /autoroutes}) command tree. Every action is an {@link Action} constant with a stable id that
 * {@link AutoRoutesKeybinds} and the tab also run; {@code /ar add <type> [start] [await:<n>]} takes its modifiers as in {@code Ap3Commands}.
 * Cheat build only; every refusal says why in chat.
 */
public final class AutoRoutesCommands {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");

    /** Chat prefix - "[Auto Routes]" in the mod's orange. */
    public static final String FEATURE = "Auto Routes";

    /**
     * Every {@code /ar} action. {@code id} is the key the config stores the keybind under and never changes once
     * shipped (it's in people's config files); {@code label} is what the settings tab shows; {@code command} is
     * the chat syntax, shown in {@code /ar} help and next to the keybind row.
     */
    public enum Action {
        START_RECORD("start_record", "Start Recording", "/ar start record"),
        STOP_RECORD("stop_record", "Stop Recording", "/ar stop record"),
        ADD_ETHERWARP("add_ew", "Add Etherwarp Node", "/ar add ew"),
        ADD_BREAKER("add_breaker", "Add Dungeon Breaker Node", "/ar add breaker"),
        ADD_USE_ITEM("add_use", "Add Use Item Node", "/ar add use"),
        ADD_WALK("add_walk", "Add Walk Node", "/ar add walk"),
        ADD_BOOM("add_boom", "Add Superboom Node", "/ar add boom"),
        /** Two path nodes; it etherwarps from the first to the second as the Interactive Map does (see RoutePathPlanner). */
        ADD_PATH("add_path", "Add Path Node", "/ar add path"),
        /** A node that kills the crypt it looks at with the Crypt Weapon setting's item. */
        ADD_CRYPT("add_crypt", "Add Crypt Node", "/ar add crypt"),
        ADD_BAT("add_bat", "Add Bat Node", "/ar add bat"),
        /** A node that jumps once. */
        ADD_JUMP("add_jump", "Add Jump Node", "/ar add jump <n>"),
        /** AP3's align, its box W x L blocks. */
        ADD_ALIGN("add_align", "Add Align Node", "/ar add align w<n> l<n>"),
        /** A node that lets go of the sneak a route is holding. */
        ADD_UNSNEAK("add_unsneak", "Add Unsneak Node", "/ar add unsneak"),
        EDIT_BREAKER("edit_db", "Edit Breaker Blocks", "/ar edit db"),
        CLEAR("clear", "Clear Room Route", "/ar clear"),
        LIST("list", "List Nodes", "/ar list"),
        /** AP3's UNDO: the most recent add / remove / breaker edit / clear, see {@link RouteHistory}. */
        UNDO("undo", "Undo Last Node", "/ar undo"),
        /** The opposite of UNDO: restores what was just deleted or undone. See {@link RouteHistory}. */
        REDO("redo", "Redo Last Change", "/ar redo"),
        /** AP3's DELETE_NEAREST, id unchanged so an existing binding keeps working. The command takes an optional number; the key
         *  and the bare command delete the node you stand clearly nearest. Label has no ':' (SettingTooltips.key() cuts at the first). */
        DELETE_NEAREST("delete", "Delete Nearest Node", "/ar delete|remove [n]"),
        RELOAD("reload", "Reload Routes File", "/ar reload"),
        /** AP3's {@code /ap3 stop}: ends the running route and releases every key. Counts as the player taking over, so the node
         *  he stands in will not fire again until he steps off it. */
        STOP("stop", "Stop Route", "/ar stop");

        public final String id;
        public final String label;
        public final String command;

        Action(String id, String label, String command) {
            this.id = id;
            this.label = label;
            this.command = command;
        }

        /** Runs this action exactly as its command would - keybinds and tab buttons go through here. */
        public void run() {
            AutoRoutesCommands.run(this);
        }
    }

    private AutoRoutesCommands() {
    }

    // ---- tab completion (same shape as Ap3Commands) ----

    /** Every word {@code /ar add <type>} accepts, and the only ones. A walk node sprints (see {@code RouteExecutor}'s walk hold). */
    private static final java.util.Map<String, RouteNode.Type> ADD_TYPES = java.util.Map.ofEntries(
            java.util.Map.entry("boom", RouteNode.Type.BOOM),
            java.util.Map.entry("breaker", RouteNode.Type.DUNGEON_BREAKER),
            java.util.Map.entry("dungeonbreaker", RouteNode.Type.DUNGEON_BREAKER),
            java.util.Map.entry("ew", RouteNode.Type.ETHERWARP),
            java.util.Map.entry("etherwarp", RouteNode.Type.ETHERWARP),
            java.util.Map.entry("use", RouteNode.Type.USE_ITEM),
            java.util.Map.entry("walk", RouteNode.Type.WALK),
            java.util.Map.entry("path", RouteNode.Type.PATH),
            java.util.Map.entry("crypt", RouteNode.Type.CRYPT),
            java.util.Map.entry("bat", RouteNode.Type.BAT),
            java.util.Map.entry("jump", RouteNode.Type.JUMP),
            java.util.Map.entry("align", RouteNode.Type.ALIGN),
            java.util.Map.entry("unsneak", RouteNode.Type.UNSNEAK),
            java.util.Map.entry("unshift", RouteNode.Type.UNSNEAK));
    private static final List<String> TYPE_WORDS = List.of("boom", "breaker", "dungeonbreaker", "ew", "etherwarp", "use", "walk", "path",
            "crypt", "bat", "jump", "align", "unsneak", "unshift");
    /** Modifiers offered after any {@code /ar add <type>}. {@code await:} completes to just that, so the number is typed after it. */
    private static final List<String> MOD_WORDS = List.of("await:", "start");
    /** Bounded so a typed number can never overflow parseInt; a room never holds anywhere near this many secrets. */
    private static final java.util.regex.Pattern AWAIT_ARG = java.util.regex.Pattern.compile("await:(\\d{1,3})");

    private static final SuggestionProvider<FabricClientCommandSource> TYPE_SUGGEST =
            (ctx, b) -> suggestTokens(b, TYPE_WORDS);
    private static final SuggestionProvider<FabricClientCommandSource> MOD_SUGGEST = (ctx, b) -> {
        // Each modifier once; only the finished words count, not the one being typed.
        String remaining = b.getRemaining().toLowerCase(Locale.ROOT);
        int lastSpace = remaining.lastIndexOf(' ');
        boolean hasStart = false;
        boolean hasAwait = false;
        if (lastSpace > 0) {
            for (String t : remaining.substring(0, lastSpace).trim().split("\\s+")) {
                hasStart |= t.equals("start");
                hasAwait |= t.startsWith("await");
            }
        }
        List<String> left = new java.util.ArrayList<>();
        for (String m : MOD_WORDS) {
            if (m.startsWith("await:") ? !hasAwait : !hasStart) {
                left.add(m);
            }
        }
        return suggestTokens(b, left);
    };

    /** Suggests {@code options} for the LAST whitespace-separated token of the argument's input. */
    private static CompletableFuture<Suggestions> suggestTokens(SuggestionsBuilder b, List<String> options) {
        String remaining = b.getRemaining();
        int lastSpace = remaining.lastIndexOf(' ');
        String token = lastSpace < 0 ? remaining : remaining.substring(lastSpace + 1);
        SuggestionsBuilder offset = b.createOffset(b.getStart() + lastSpace + 1);
        String low = token.toLowerCase(Locale.ROOT);
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(low)) {
                offset.suggest(o);
            }
        }
        return offset.buildFuture();
    }

    /** Call once from {@code ModBoot#onInitializeClient} (see INTEGRATION.md). */
    public static void register() {
        for (String root : new String[]{"ar", "autoroutes"}) {
            com.killer560.hub.util.OffCommands.gate(root, FEATURE, () -> AutoRoutesConfig.getInstance().isEnabledRaw());
        }
        // The same tree is BUILT TWICE under the two names: a Brigadier redirect forwards children but not the root's own executes.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(root("ar"));
            dispatcher.register(root("autoroutes"));
        });
    }

    /** The whole command tree under {@code name} - {@code ar} or {@code autoroutes}, identical in every branch. */
    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> root(String name) {
        return com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal(name)
                        // The refusal below covers it being turned off mid-command.
                        .executes(context -> {
                            help();
                            return 1;
                        })
                        .then(ClientCommands.literal("start")
                                .then(ClientCommands.literal("record")
                                        .executes(context -> exec(Action.START_RECORD))))
                        .then(ClientCommands.literal("stop")
                                .executes(context -> exec(Action.STOP))
                                .then(ClientCommands.literal("record")
                                        .executes(context -> exec(Action.STOP_RECORD))))
                        // Short forms of "/ar edit db".
                        .then(ClientCommands.literal("db").executes(context -> exec(Action.EDIT_BREAKER)))
                        .then(ClientCommands.literal("editdb").executes(context -> exec(Action.EDIT_BREAKER)))
                        // "/ar add <type> [modifiers...]": one type word, the rest free-form modifiers; a bare "/ar add <type>" still works (see addCommand).
                        .then(ClientCommands.literal("add")
                                .then(ClientCommands.argument("type", StringArgumentType.word())
                                        .suggests(TYPE_SUGGEST)
                                        .executes(context -> {
                                            addCommand(StringArgumentType.getString(context, "type"), "");
                                            return 1;
                                        })
                                        .then(ClientCommands.argument("mods", StringArgumentType.greedyString())
                                                .suggests(MOD_SUGGEST)
                                                .executes(context -> {
                                                    addCommand(StringArgumentType.getString(context, "type"),
                                                            StringArgumentType.getString(context, "mods"));
                                                    return 1;
                                                }))))
                        // "/ar edit <n>" opens the node editor; the literals win over the number argument.
                        .then(ClientCommands.literal("edit")
                                .then(ClientCommands.literal("db").executes(context -> exec(Action.EDIT_BREAKER)))
                                .then(ClientCommands.literal("dungeonbreaker").executes(context -> exec(Action.EDIT_BREAKER)))
                                .then(ClientCommands.argument("n", IntegerArgumentType.integer(1))
                                        .suggests(NODE_NUMBER_SUGGEST)
                                        .executes(context -> {
                                            int n = IntegerArgumentType.getInteger(context, "n");
                                            return guarded(() -> openEditor(n - 1)) ? 1 : 0;
                                        })))
                        .then(ClientCommands.literal("clear").executes(context -> exec(Action.CLEAR)))
                        .then(ClientCommands.literal("list").executes(context -> exec(Action.LIST)))
                        .then(ClientCommands.literal("reload").executes(context -> exec(Action.RELOAD)))
                        // Re-plans every saved path pair with the exact (fewest-warps) planner - see replan().
                        .then(ClientCommands.literal("replan").executes(context -> guarded(AutoRoutesCommands::replan)
                                ? 1 : 0))
                        .then(ClientCommands.literal("undo").executes(context -> exec(Action.UNDO)))
                        .then(ClientCommands.literal("redo").executes(context -> exec(Action.REDO)))
                        // "/ar delete [n]" and "/ar remove [n]" are the same: <n> is the 1-based number "/ar list" shows; none deletes the node you stand nearest.
                        .then(deleteBranch("delete"))
                        .then(deleteBranch("remove")), () -> AutoRoutesConfig.getInstance().isEnabledRaw());
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<FabricClientCommandSource> deleteBranch(String word) {
        return ClientCommands.literal(word)
                .executes(context -> exec(Action.DELETE_NEAREST))
                .then(ClientCommands.argument("n", IntegerArgumentType.integer(1))
                        .suggests(NODE_NUMBER_SUGGEST)
                        .executes(context -> {
                            int n = IntegerArgumentType.getInteger(context, "n");
                            return guarded(() -> delete(n - 1)) ? 1 : 0;
                        }));
    }

    /** Offers the numbers this room's nodes have right now, 1..size - the numbers on the world labels. */
    private static final SuggestionProvider<FabricClientCommandSource> NODE_NUMBER_SUGGEST = (ctx, b) -> {
        int size;
        try {
            size = AutoRoutesFeature.currentRouteNodes().size();
        } catch (Exception e) {
            size = 0;
        }
        String typed = b.getRemaining();
        for (int i = 1; i <= size; i++) {
            String n = Integer.toString(i);
            if (n.startsWith(typed)) {
                b.suggest(n);
            }
        }
        return b.buildFuture();
    };

    private static int exec(Action action) {
        run(action);
        return 1;
    }

    // ---- the single code path commands, keybinds and tab buttons all share ----

    /** Runs {@code action} with the shared gating ({@link #ready()}) and exception fence. Never throws. */
    public static void run(Action action) {
        guarded(() -> dispatch(action));
    }

    /** @return false if the action was refused by {@link #ready()} or threw. */
    private static boolean guarded(Runnable body) {
        if (!ready()) {
            return false;
        }
        try {
            body.run();
            return true;
        } catch (Exception e) {
            // A bad state inside the engine must never surface as a command exception in chat or kill a keybind tick.
            LOGGER.warn("[AutoRoutes] action failed", e);
            ModChat.send(FEATURE, ModChat.bad("That failed: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + e.getMessage())));
            return false;
        }
    }

    /** The text the Add Jump Node key leaves in chat, cursor at the end, for him to finish with the count. */
    public static final String JUMP_PROMPT = "/ar add jump ";

    /** Opens chat prefilled with {@link #JUMP_PROMPT}. Queued like {@link #openEditor}: a screen set inside a key handler can close again the same tick. */
    private static void openJumpPrompt() {
        openPrompt(JUMP_PROMPT);
    }

    /** The text the Add Align Node key leaves in chat, for him to finish with the box (w2 l2). */
    public static final String ALIGN_PROMPT = "/ar add align ";

    private static void openPrompt(String text) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> com.killer560.hub.compat.McCompat.setScreen(client,
                new net.minecraft.client.gui.screens.ChatScreen(text, false)));
    }

    private static void dispatch(Action action) {
        LOGGER.info("[AutoRoutes] command {}: room {}, running={} recording={} editMode={}", action, roomName(),
                RouteExecutor.isRunning(), RouteRecorder.isRecording(), AutoRoutesFeature.isEditMode());
        switch (action) {
            case START_RECORD -> startRecord();
            case STOP_RECORD -> stopRecord();
            case ADD_ETHERWARP -> add(RouteNode.Type.ETHERWARP);
            case ADD_BREAKER -> add(RouteNode.Type.DUNGEON_BREAKER);
            case ADD_USE_ITEM -> add(RouteNode.Type.USE_ITEM);
            case ADD_WALK -> add(RouteNode.Type.WALK);
            case ADD_BOOM -> add(RouteNode.Type.BOOM);
            case ADD_PATH -> add(RouteNode.Type.PATH);
            case ADD_CRYPT -> add(RouteNode.Type.CRYPT);
            case ADD_BAT -> add(RouteNode.Type.BAT);
            // A key cannot type the count: it opens chat holding "/ar add jump " and sends nothing.
            case ADD_JUMP -> openJumpPrompt();
            // The same for an align: chat opens holding "/ar add align ".
            case ADD_ALIGN -> openPrompt(ALIGN_PROMPT);
            case ADD_UNSNEAK -> add(RouteNode.Type.UNSNEAK);
            case EDIT_BREAKER -> toggleEditMode();
            case CLEAR -> clear();
            case LIST -> list();
            case UNDO -> AutoRoutesFeature.undo();
            case REDO -> AutoRoutesFeature.redo();
            case DELETE_NEAREST -> deleteNearest();
            case RELOAD -> reload();
            case STOP -> stopRoute();
        }
    }

    /**
     * Shared gate: cheat jar only (the legit jar keeps the command so a shared config can't crash it), Skyblock/p3sim only,
     * and the master toggle on.
     */
    private static boolean ready() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            LOGGER.info("[AutoRoutes] command refused: not a cheat build");
            ModChat.send(FEATURE, ModChat.bad("Not available in this build."));
            return false;
        }
        if (!com.killer560.hub.util.SkyblockGate.allows()) {
            LOGGER.info("[AutoRoutes] command refused: Skyblock gate closed");
            ModChat.send(FEATURE, ModChat.bad("Mods are paused outside Skyblock / p3sim."));
            return false;
        }
        if (!AutoRoutesConfig.getInstance().isEnabledRaw()) {
            LOGGER.info("[AutoRoutes] command refused: Auto Routes is off");
            ModChat.send(FEATURE, ModChat.bad("Auto Routes is OFF - turn it on in the Dungeon tab first."));
            return false;
        }
        if (Minecraft.getInstance().player == null) {
            LOGGER.info("[AutoRoutes] command refused: no player yet");
            // Only reachable while the world isn't fully loaded; every other refusal above already prints a reason.
            ModChat.send(FEATURE, ModChat.bad("Not fully loaded into the world yet - try again in a moment."));
            return false;
        }
        return true;
    }

    private static void help() {
        ModChat.send(FEATURE, ModChat.text("Commands:"));
        for (Action a : Action.values()) {
            ModChat.send(FEATURE, ModChat.value(a.command), ModChat.dim(" - " + a.label));
        }
        ModChat.send(FEATURE, ModChat.value("/ar edit <n>"), ModChat.dim(" - Node Editor (type, start, await, position, look, item, Go To)"));
        ModChat.send(FEATURE, ModChat.value("/ar replan"), ModChat.dim(" - Re-plan every saved path pair (fewest warps)"));
        ModChat.send(FEATURE, ModChat.dim("/autoroutes works everywhere /ar does."));
        ModChat.send(FEATURE, ModChat.dim("Types: boom, breaker, ew (or etherwarp), use, walk, path, crypt, bat, unsneak (or unshift), jump <number of jumps>, align w<width> l<length> (AP3's align box, e.g. align w2 l2). After the type (and a jump's number), any order: "),
                ModChat.value("start"), ModChat.dim(" (this room's start node), "), ModChat.value("await:<number>"),
                ModChat.dim(" (wait for that many secrets first) - e.g. "), ModChat.value("/ar add ew start await:2"),
                ModChat.dim("."));
    }

    /**
     * {@code /ar edit <n>}: opens {@link AutoRoutesEditScreen} on node {@code index} (0-based). Opened through
     * {@code client.execute} like {@code /ap3 edit}: setting a screen inside a client command closes it again that tick.
     */
    private static void openEditor(int index) {
        Route route = AutoRoutesFeature.editRouteForEditor();
        List<RouteNode> nodes = route == null ? List.of() : route.nodes();
        if (index < 0 || index >= nodes.size()) {
            ModChat.send(FEATURE, ModChat.bad("No node #" + (index + 1)),
                    ModChat.text(nodes.isEmpty() ? " - " + roomName() + " has no route." : " - there are " + nodes.size() + "."));
            return;
        }
        RouteNode node = nodes.get(index);
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> com.killer560.hub.compat.McCompat.setScreen(client, new AutoRoutesEditScreen(route, node)));
    }

    /** {@code /ar replan}: every saved path plan is thrown away and planned again with the exact planner (other rooms when next fired or edited). */
    private static void replan() {
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("re-planning paths");
        }
        int[] done = RoutePathPlanner.invalidateAll();
        ModChat.send(FEATURE, ModChat.text("Cleared "), ModChat.value(done[0] + " saved path plan" + (done[0] == 1 ? "" : "s")),
                ModChat.text(" in "), ModChat.value(done[1] + " room" + (done[1] == 1 ? "" : "s")),
                ModChat.dim(" - this room's re-plan now, the rest the next time their route runs or is edited."));
        RoutePathPlanner.refreshStale(AutoRoutesFeature.editableRoute(), AutoRoutesFeature.editableFrame());
    }

    private static void startRecord() {
        String status = RouteRecorder.startRecording();
        if (status == null) {
            return;
        }
        ModChat.send(FEATURE, ModChat.text(status));
    }

    private static void stopRecord() {
        if (!RouteRecorder.isRecording()) {
            ModChat.send(FEATURE, ModChat.text("Not recording. "), ModChat.dim("/ar start record"), ModChat.text(" to begin."));
            return;
        }
        String status = RouteRecorder.stopRecording();
        ModChat.send(FEATURE, ModChat.text(status == null ? "Recording stopped." : status));
    }

    private static void add(RouteNode.Type type) {
        add(type, RouteRecorder.NodeModifiers.NONE);
    }

    private static void add(RouteNode.Type type, RouteRecorder.NodeModifiers modifiers) {
        add(type, modifiers, null);
    }

    private static void add(RouteNode.Type type, RouteRecorder.NodeModifiers modifiers, String argument) {
        add(type, modifiers, argument, null);
    }

    private static void add(RouteNode.Type type, RouteRecorder.NodeModifiers modifiers, String argument, double[] trapBox) {
        // The recorder owns where the node lands and returns null having already said why when it refuses.
        String status = RouteRecorder.addNode(type, modifiers, argument, trapBox);
        if (status == null) {
            return;
        }
        Component tail = switch (type) {
            case DUNGEON_BREAKER -> ModChat.dim(" - /ar db, then right-click its blocks.");
            case USE_ITEM -> ModChat.dim(status.contains("(empty hand)") ? " - right-clicks the block it looks at, by hand."
                    : " - matched on the item, not the slot.");
            case PATH -> ModChat.dim(" - path nodes pair up in number order; the first warps to the second (in a trap room it walks there, planned by AP3).");
            case CRYPT -> ModChat.dim(" - place it at the crypt; uses the Crypt Weapon straight down until a crypt or prince dies (a Spirit Sceptre then aims at each crypt mob, two uses each).");
            case BAT -> ModChat.dim(" - place it where the bat flies; uses the Bat Weapon straight down until a secret bat dies.");
            case JUMP -> ModChat.dim(" - presses jump that many times when it fires.");
            case ALIGN -> ModChat.dim(" - walking into its box lines you up on the block center, as an AP3 align does.");
            case UNSNEAK -> ModChat.dim(" - stands you up there; an etherwarp after it sneaks again by itself.");
            default -> ModChat.text("");
        };
        ModChat.send(FEATURE, ModChat.text(status), tail);
    }

    /** {@code /ar add <type> [start] [await:<n>]} from chat; {@code type}/{@code mods} come from Brigadier's word / greedy arguments. */
    private static void addCommand(String typeWord, String mods) {
        guarded(() -> {
            String key = typeWord.trim().toLowerCase(Locale.ROOT);
            RouteNode.Type type = ADD_TYPES.get(key);
            LOGGER.info("[AutoRoutes] command /ar add {} {}: type {}", typeWord, mods == null ? "" : mods, type);
            if (type == null) {
                ModChat.send(FEATURE, ModChat.bad("Unknown node type "), ModChat.value(typeWord),
                        ModChat.dim(" - boom, breaker, ew (or etherwarp), use, walk, path, crypt, bat, unsneak (or unshift), jump <number> or align w<n> l<n>. start and await:<number> go after it, e.g. "),
                        ModChat.value("/ar add ew start await:2"), ModChat.dim("."));
                return;
            }
            String rest = mods;
            String argument = null;
            if (type == RouteNode.Type.JUMP) {
                // "/ar add jump <n> [start] [await:<n>]": the count comes first and is required.
                String[] parts = mods == null ? new String[0] : mods.trim().split("\\s+", 2);
                if (parts.length == 0 || RouteNode.parseJumps(parts[0]) < 0) {
                    LOGGER.info("[AutoRoutes] /ar add jump refused: no valid jump count");
                    ModChat.send(FEATURE, ModChat.bad("Please add a number of jumps: /ar add jump <number>"),
                            ModChat.dim(" (" + RouteNode.MIN_JUMPS + "-" + RouteNode.MAX_JUMPS + "). Nothing was added."));
                    return;
                }
                argument = parts[0];
                rest = parts.length > 1 ? parts[1] : "";
            }
            if (type == RouteNode.Type.ALIGN) {
                // "/ar add align w2 l2 ...": AP3's box words (w<n> l<n>, width:<n> length:<n>, <w>x<l>), either or both; a missing side is 1.
                double[] box = {RouteNode.DEFAULT_ALIGN_SIZE, RouteNode.DEFAULT_ALIGN_SIZE};
                StringBuilder others = new StringBuilder();
                if (mods != null && !mods.isBlank()) {
                    for (String raw : mods.trim().split("\\s+")) {
                        int took = RouteNode.parseAlignToken(raw, box);
                        if (took < 0) {
                            LOGGER.info("[AutoRoutes] /ar add align refused: box size \"{}\" out of range", raw);
                            ModChat.send(FEATURE, ModChat.bad("\"" + raw + "\" is not a box size"),
                                    ModChat.dim(" - " + RouteNode.fmtSize(RouteNode.MIN_ALIGN_SIZE) + " to "
                                            + RouteNode.fmtSize(RouteNode.MAX_ALIGN_SIZE) + " blocks, e.g. "),
                                    ModChat.value("/ar add align w2 l2"), ModChat.dim(". Nothing was added."));
                            return;
                        }
                        if (took == 0) {
                            others.append(raw).append(' ');
                        }
                    }
                }
                argument = RouteNode.fmtSize(box[0]) + " " + RouteNode.fmtSize(box[1]);
                rest = others.toString().trim();
            }
            double[] trapBox = null;
            if (type != RouteNode.Type.ALIGN && rest != null && !rest.isBlank()) {
                // The same box words as an align, on any other type; refused outside a trap room.
                double[] box = {RouteNode.DEFAULT_ALIGN_SIZE, RouteNode.DEFAULT_ALIGN_SIZE};
                StringBuilder others = new StringBuilder();
                boolean any = false;
                for (String raw : rest.trim().split("\\s+")) {
                    int took = RouteNode.parseAlignToken(raw, box);
                    if (took < 0) {
                        LOGGER.info("[AutoRoutes] /ar add {} refused: box size \"{}\" out of range", key, raw);
                        ModChat.send(FEATURE, ModChat.bad("\"" + raw + "\" is not a box size"),
                                ModChat.dim(" - " + RouteNode.fmtSize(RouteNode.MIN_ALIGN_SIZE) + " to "
                                        + RouteNode.fmtSize(RouteNode.MAX_ALIGN_SIZE) + " blocks, e.g. "),
                                ModChat.value("/ar add " + key + " w3 l3"), ModChat.dim(". Nothing was added."));
                        return;
                    }
                    if (took > 0) {
                        any = true;
                    } else {
                        others.append(raw).append(' ');
                    }
                }
                if (any) {
                    RouteCoords.Frame here = RouteCoords.Frame.current();
                    if (here == null || !com.killer560.hub.autotrap.AutoTrap.isTrapRoom(here.roomName())) {
                        LOGGER.info("[AutoRoutes] /ar add {} refused: box size outside a trap room ({})", key,
                                here == null ? "no room" : here.roomName());
                        ModChat.send(FEATURE, ModChat.bad("Box sizes (w<n> l<n>) are for trap rooms only"),
                                ModChat.dim(" - elsewhere only "), ModChat.value("/ar add align w<n> l<n>"),
                                ModChat.dim(" takes one. Nothing was added."));
                        return;
                    }
                    trapBox = box;
                    rest = others.toString().trim();
                }
            }
            RouteRecorder.NodeModifiers modifiers = parseModifiers(rest);
            if (modifiers == null) {
                return;
            }
            add(type, modifiers, argument, trapBox);
        });
    }

    /**
     * The modifiers after {@code /ar add <type>}: {@code start} and {@code await:<number>}, any order, nothing else. A bare
     * {@code await} or {@code await:} waits for 1; {@code await:x} and {@code await:0} are refused.
     * @return null (after saying why in chat) on anything unrecognized.
     */
    private static RouteRecorder.NodeModifiers parseModifiers(String mods) {
        boolean start = false;
        boolean awaitEnabled = false;
        int amount = 1;
        if (mods != null && !mods.isBlank()) {
            for (String raw : mods.trim().split("\\s+")) {
                String t = raw.toLowerCase(Locale.ROOT);
                if (t.equals("start")) {
                    start = true;
                    continue;
                }
                if (t.equals("await") || t.startsWith("await:")) {
                    // A bare "await" / "await:" means 1; await:x and await:0 are still refused.
                    java.util.regex.Matcher m = AWAIT_ARG.matcher(t);
                    int n = t.equals("await") || t.equals("await:") ? 1
                            : m.matches() ? Integer.parseInt(m.group(1)) : 0;
                    if (n < 1) {
                        LOGGER.info("[AutoRoutes] /ar add refused: modifier \"{}\" needs a number", raw);
                        ModChat.send(FEATURE, ModChat.bad("\"" + raw + "\" needs a number of secrets"),
                                ModChat.dim(" - e.g. "), ModChat.value("await:2"), ModChat.dim(". Nothing was added."));
                        return null;
                    }
                    awaitEnabled = true;
                    amount = n;
                    continue;
                }
                LOGGER.info("[AutoRoutes] /ar add refused: unknown modifier \"{}\"", raw);
                ModChat.send(FEATURE, ModChat.bad("Unknown modifier \"" + raw + "\""),
                        ModChat.dim(" - only start and await:<number>. Nothing was added."));
                return null;
            }
        }
        return new RouteRecorder.NodeModifiers(start, awaitEnabled, RouteNode.AwaitCondition.SECRET, amount);
    }

    /** Toggles right-click to add blocks to the breaker and shift-right-click to remove; {@link AutoRoutesEditInput} does the clicking. */
    private static void toggleEditMode() {
        boolean on = !AutoRoutesFeature.isEditMode();
        AutoRoutesFeature.setEditMode(on);
        if (on) {
            ModChat.send(FEATURE, ModChat.text("Breaker edit mode "), ModChat.good("ON"),
                    ModChat.text(" - hold your Dungeon Breaker: right-click adds a block, shift-right-click removes it."
                            + " Any other item clicks normally."));
            ModChat.send(FEATURE, ModChat.dim("/ar edit db again to finish."));
        } else {
            AutoRoutesEditInput.reset();
            ModChat.send(FEATURE, ModChat.text("Breaker edit mode "), ModChat.bad("OFF"), ModChat.text("."));
        }
    }

    private static void clear() {
        int count = AutoRoutesFeature.currentRouteNodes().size();
        if (count == 0) {
            ModChat.send(FEATURE, ModChat.text("No route in "), ModChat.value(roomName()), ModChat.text("."));
            return;
        }
        // Yanking the nodes out from under a running playback would leave the executor seeking a sample that no longer exists.
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("route cleared");
        }
        if (AutoRoutesFeature.isEditMode()) {
            AutoRoutesFeature.setEditMode(false);
            AutoRoutesEditInput.reset();
        }
        AutoRoutesFeature.clearCurrentRoute();
        ModChat.send(FEATURE, ModChat.text("Cleared "), ModChat.value(count + " node" + (count == 1 ? "" : "s")),
                ModChat.text(" in "), ModChat.value(roomName()), ModChat.text("."));
    }

    private static void list() {
        List<RouteNode> nodes = AutoRoutesFeature.currentRouteNodes();
        if (nodes.isEmpty()) {
            ModChat.send(FEATURE, ModChat.text("No route in "), ModChat.value(roomName()),
                    ModChat.dim(" - /ar start record, or /ar add <type>."));
            return;
        }
        ModChat.send(FEATURE, ModChat.value(roomName()), ModChat.text(": " + nodes.size() + " node" + (nodes.size() == 1 ? "" : "s")),
                RouteRecorder.isRecording() ? ModChat.good(" (recording)") : ModChat.text(""),
                RouteExecutor.isRunning() ? ModChat.good(" (running)") : ModChat.text(""));
        for (int i = 0; i < nodes.size(); i++) {
            ModChat.send(FEATURE, ModChat.dim("#" + (i + 1) + " "), ModChat.value(describe(nodes.get(i))));
        }
        ModChat.send(FEATURE, ModChat.dim("/ar edit <n> opens a node's editor; /ar delete <n> removes one by its number; /ar delete alone takes the nearest; /ar undo / /ar redo the last change."));
    }

    private static void deleteNearest() {
        int index = AutoRoutesFeature.nearestNodeIndex();
        if (index >= 0) {
            delete(index);
        }
    }

    private static void stopRoute() {
        boolean stopped = RouteExecutor.stopByUser();
        LOGGER.info("[AutoRoutes] /ar stop: {}", stopped ? "route stopped by you" : "no route was running");
        if (!stopped) {
            ModChat.send(FEATURE, ModChat.text("No route is running."));
        }
    }

    /** {@code index} is 0-based here; the command and the tab both convert from the 1-based display number. */
    public static void delete(int index) {
        List<RouteNode> nodes = AutoRoutesFeature.currentRouteNodes();
        if (index < 0 || index >= nodes.size()) {
            LOGGER.info("[AutoRoutes] /ar delete {} refused: route has {} node(s)", index + 1, nodes.size());
            ModChat.send(FEATURE, ModChat.bad("No node #" + (index + 1)),
                    ModChat.text(nodes.isEmpty() ? " - the route is empty." : " - there are " + nodes.size() + "."));
            return;
        }
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("node deleted");
        }
        String what = nodes.get(index).type.label();
        if (AutoRoutesFeature.deleteNode(index)) {
            ModChat.send(FEATURE, ModChat.text("Deleted "), ModChat.value("#" + (index + 1) + " " + what),
                    ModChat.dim(" from " + roomName()));
        }
    }

    /**
     * {@code /ar reload}: re-reads the one routes file so a copy dropped in or edited works without a restart. A JSON syntax check
     * first names a broken file in chat instead of loading zero routes; the store decides what is a valid route.
     */
    private static void reload() {
        if (RouteExecutor.isRunning()) {
            RouteExecutor.stop("routes reloaded");
        }
        Path file = routesFile();
        String parseError = null;
        boolean exists = Files.isRegularFile(file);
        if (exists) {
            try {
                JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            } catch (Exception e) {
                parseError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }
        RouteStore.reload();
        int loaded = RouteStore.getInstance().routes().size();
        LOGGER.info("[AutoRoutes] /ar reload: file exists={}, parse error={}, {} route(s) loaded", exists, parseError,
                loaded);
        if (parseError != null) {
            ModChat.send(FEATURE, ModChat.bad("Failed to parse "), ModChat.value(file.getFileName().toString()),
                    ModChat.bad(": " + parseError));
            ModChat.send(FEATURE, ModChat.dim("Fix the file (or paste a good copy back in) and /ar reload again."));
            return;
        }
        ModChat.send(FEATURE, ModChat.text("Reloaded "), ModChat.value(loaded + " route" + (loaded == 1 ? "" : "s")),
                ModChat.text(" from "), ModChat.value(file.getFileName().toString()), ModChat.text("."));
        if (!exists) {
            ModChat.send(FEATURE, ModChat.dim("No routes file yet - it's written the first time you save a route."));
        }
    }

    /** The one routes file - {@link RouteStore#routesDirectory()} is the folder the "Open Routes Folder" button opens. */
    public static Path routesFile() {
        return RouteStore.routesFile();
    }

    // ---- small shared helpers (also used by the tab) ----

    /** Current room's name for messages, or "this room" when the live map hasn't identified one. */
    public static String roomName() {
        try {
            RoomEntry room = DungeonModel.currentRoomEntry();
            if (room != null && room.name != null && !room.name.isBlank()) {
                return room.name;
            }
        } catch (Exception ignored) {
            // live map not ready - fall through
        }
        return "this room";
    }

    /** "Dungeon Breaker", "Use Item", ... from the enum constant. */
    public static String typeName(RouteNode.Type type) {
        return type.label();
    }

    /** One-line description of a node for {@code /ar list} and the tab's node rows (delegates to the node's describe()). */
    public static String describe(RouteNode node) {
        return node.describe();
    }
}
