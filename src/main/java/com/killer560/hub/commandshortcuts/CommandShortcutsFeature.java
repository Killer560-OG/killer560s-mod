package com.killer560.hub.commandshortcuts;

import com.killer560.hub.util.CommandTreeRefresh;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.function.BooleanSupplier;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCommands;
import com.killer560.hub.util.SkyblockGate;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.impl.command.client.ClientCommandInternals;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Client-side aliases (/f7, /m7, /infernal, every cata and Kuudra tier) that expand to the real
 * {@code /joininstance <id>} command, with the ids {@code PartyCommandsFeature} already sends
 * ({@code catacombs_floor_<word>}, {@code master_catacombs_floor_<word>}, {@code kuudra_<tier>}). /f0 sends
 * {@code catacombs_floor_entrance}, which is unverified; the fallback is {@code catacombs_entrance} via {@code /joindungeon}.
 * Master Mode has no floor 0.
 * <p>
 * Every alias is a generic word, so a switched-off one is gated (see {@link CommandTreeRefresh}) and
 * another mod's or the server's command of that name works. The settings live in the shortcuts section of
 * Chat Keybinds' file ({@code CommandKeybindsConfig}).
 */
public final class CommandShortcutsFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-commandshortcuts");

    /** The chat prefix. */
    public static final String FEATURE = "Custom Commands";

    /**
     * Every shortcut this feature ships. {@code literal} is the bare chat command word ({@code id} doubles as
     * the config key via {@code name()}); {@code instanceId} is the exact argument {@code /joininstance} takes;
     * {@code label} is what the settings tab and tooltip show.
     */
    public enum Shortcut {
        F0("f0", "catacombs_floor_entrance", "F0 (Catacombs Entrance)"),
        F1("f1", "catacombs_floor_one", "F1"),
        F2("f2", "catacombs_floor_two", "F2"),
        F3("f3", "catacombs_floor_three", "F3"),
        F4("f4", "catacombs_floor_four", "F4"),
        F5("f5", "catacombs_floor_five", "F5"),
        F6("f6", "catacombs_floor_six", "F6"),
        F7("f7", "catacombs_floor_seven", "F7"),
        M1("m1", "master_catacombs_floor_one", "M1"),
        M2("m2", "master_catacombs_floor_two", "M2"),
        M3("m3", "master_catacombs_floor_three", "M3"),
        M4("m4", "master_catacombs_floor_four", "M4"),
        M5("m5", "master_catacombs_floor_five", "M5"),
        M6("m6", "master_catacombs_floor_six", "M6"),
        M7("m7", "master_catacombs_floor_seven", "M7"),
        /** Hypixel calls this tier "normal" internally; the menu calls it "Basic". */
        KUUDRA_BASIC("basic", "kuudra_normal", "Kuudra Basic"),
        KUUDRA_HOT("hot", "kuudra_hot", "Kuudra Hot"),
        KUUDRA_BURNING("burning", "kuudra_burning", "Kuudra Burning"),
        KUUDRA_FIERY("fiery", "kuudra_fiery", "Kuudra Fiery"),
        KUUDRA_INFERNAL("infernal", "kuudra_infernal", "Kuudra Infernal");

        public final String literal;
        public final String instanceId;
        public final String label;

        Shortcut(String literal, String instanceId, String label) {
            this.literal = literal;
            this.instanceId = instanceId;
            this.label = label;
        }

        /** What the tab shows next to each row, and what the "off" chat line points at. */
        public String expandsTo() {
            return "/joininstance " + instanceId;
        }

        public boolean isKuudra() {
            return instanceId.startsWith("kuudra_");
        }
    }

    /**
     * One toggle per group: a Catacombs floor's toggle covers both its normal and Master Mode shortcut (F0 has no
     * Master Mode), and each Kuudra tier is its own group. {@link #members()} lists the shortcuts it switches.
     */
    public enum Group {
        CATA_F0("F0", List.of(Shortcut.F0)),
        CATA_F1("F1 & M1", List.of(Shortcut.F1, Shortcut.M1)),
        CATA_F2("F2 & M2", List.of(Shortcut.F2, Shortcut.M2)),
        CATA_F3("F3 & M3", List.of(Shortcut.F3, Shortcut.M3)),
        CATA_F4("F4 & M4", List.of(Shortcut.F4, Shortcut.M4)),
        CATA_F5("F5 & M5", List.of(Shortcut.F5, Shortcut.M5)),
        CATA_F6("F6 & M6", List.of(Shortcut.F6, Shortcut.M6)),
        CATA_F7("F7 & M7", List.of(Shortcut.F7, Shortcut.M7)),
        KUUDRA_BASIC("Basic", List.of(Shortcut.KUUDRA_BASIC)),
        KUUDRA_HOT("Hot", List.of(Shortcut.KUUDRA_HOT)),
        KUUDRA_BURNING("Burning", List.of(Shortcut.KUUDRA_BURNING)),
        KUUDRA_FIERY("Fiery", List.of(Shortcut.KUUDRA_FIERY)),
        KUUDRA_INFERNAL("Infernal", List.of(Shortcut.KUUDRA_INFERNAL));

        // Plain names, not "/f1 + /m1": SettingTooltips.key() keeps a label's leading character, so a "/" label would
        // need its tooltip key written with the slash. The command words show in aliasList().
        public final String label;
        private final List<Shortcut> members;

        Group(String label, List<Shortcut> members) {
            this.label = label;
            this.members = members;
        }

        /** The real {@link Shortcut}s this one toggle enables/disables together. */
        public List<Shortcut> members() {
            return members;
        }

        /** The actual chat command word(s) this toggle covers, e.g. {@code "/f1, /m1"}. */
        public String aliasList() {
            return members.stream().map(m -> "/" + m.literal).collect(Collectors.joining(", "));
        }

        /** What the tab shows next to the toggle: every member's {@code /joininstance} argument, to trace a collision. */
        public String expandsTo() {
            return members.stream().map(m -> m.instanceId).collect(Collectors.joining(", "));
        }

        /** The one group whose toggle governs the given shortcut. */
        public static Group forShortcut(Shortcut s) {
            for (Group g : values()) {
                if (g.members.contains(s)) {
                    return g;
                }
            }
            return null;
        }
    }

    /** The words {@code /kuudra <tier>} accepts; "normal" is an alias of "basic" (Hypixel's name). */
    private static Shortcut kuudraTierFor(String word) {
        String t = word == null ? "" : word.trim().toLowerCase(Locale.ROOT);
        return switch (t) {
            case "basic", "normal" -> Shortcut.KUUDRA_BASIC;
            case "hot" -> Shortcut.KUUDRA_HOT;
            case "burning" -> Shortcut.KUUDRA_BURNING;
            case "fiery" -> Shortcut.KUUDRA_FIERY;
            case "infernal" -> Shortcut.KUUDRA_INFERNAL;
            default -> null;
        };
    }

    private static final SuggestionProvider<FabricClientCommandSource> KUUDRA_TIER_SUGGEST = (ctx, b) -> {
        for (String tier : new String[]{"basic", "hot", "burning", "fiery", "infernal"}) {
            if (tier.startsWith(b.getRemaining().toLowerCase(Locale.ROOT))) {
                b.suggest(tier);
            }
        }
        return b.buildFuture();
    };

    private CommandShortcutsFeature() {
    }

    /** Call once from {@code ModBoot#onInitializeClient}. */
    public static void register() {
        CommandShortcutsConfig.getInstance();
        registerCustom();
    }

    /** Each alias exists only while it is on. A literal another mod owns is left alone unless the alias is on. */
    private static void registerAliases(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        // Read live, never captured: a profile switch replaces the config object while the dispatcher stays.
        for (Shortcut s : Shortcut.values()) {
            alias(dispatcher, ClientCommands.literal(s.literal).executes(ctx -> exec(s)),
                    () -> isLive(s));
        }
        // "/kuudra <tier>": while the master switch and at least one Kuudra tier are on; exec() honors each tier's toggle.
        alias(dispatcher, ClientCommands.literal("kuudra")
                .executes(ctx -> {
                    ModChat.send(FEATURE, ModChat.text("Usage: "), ModChat.value("/kuudra <basic|hot|burning|fiery|infernal>"));
                    return 1;
                })
                .then(ClientCommands.argument("tier", StringArgumentType.word())
                        .suggests(KUUDRA_TIER_SUGGEST)
                        .executes(ctx -> {
                            String tier = StringArgumentType.getString(ctx, "tier");
                            Shortcut s = kuudraTierFor(tier);
                            if (s == null) {
                                ModChat.send(FEATURE, ModChat.bad("Unknown Kuudra tier "), ModChat.value(tier),
                                        ModChat.text(" - basic, hot, burning, fiery, infernal."));
                                return 0;
                            }
                            return exec(s);
                        })),
                CommandShortcutsFeature::anyKuudraLive);
    }

    private static void alias(CommandDispatcher<FabricClientCommandSource> d,
            LiteralArgumentBuilder<FabricClientCommandSource> root, BooleanSupplier on) {
        if (d.getRoot().getChild(root.getLiteral()) == null) {
            d.register(CommandTreeRefresh.gated(root, on));
        } else if (on.getAsBoolean()) {
            d.register(root);
        }
    }

    private static boolean isLive(Shortcut s) {
        CommandShortcutsConfig cfg = CommandShortcutsConfig.getInstance();
        return cfg.isEnabledRaw() && cfg.isOn(s);
    }

    private static boolean anyKuudraLive() {
        for (Shortcut s : Shortcut.values()) {
            if (s.isKuudra() && isLive(s)) {
                return true;
            }
        }
        return false;
    }

    // ---- custom shortcuts ----
    // Fabric fires ClientCommandRegistrationCallback once per join into a fresh dispatcher, and Brigadier cannot
    // remove a root, so every custom root is registered behind requires(isLive(name)): a removed, renamed or
    // switched-off shortcut stops parsing at once and the line falls through to the server. A new or renamed one
    // is added to the active dispatcher live once he stops typing (SYNC_QUIET_MS); tab completion is re-merged like
    // CommandTreeRefresh does, and a removed name keeps its completion until the next join.

    /** Runs after every other mod's default-phase registration, so the dispatcher already holds their roots. */
    private static final net.minecraft.resources.Identifier CUSTOM_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "custom_shortcuts");
    private static final long SYNC_QUIET_MS = 750L;

    /** The dispatcher {@link #REGISTERED} describes; a join replaces it. */
    private static CommandDispatcher<FabricClientCommandSource> registeredIn;
    /** Custom roots this feature added to {@link #registeredIn} (live or no longer live). */
    private static final Set<String> REGISTERED = new LinkedHashSet<>();
    private static long lastEditMs;
    private static boolean syncPending;

    private static void registerCustom() {
        ClientCommandRegistrationCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, CUSTOM_PHASE);
        ClientCommandRegistrationCallback.EVENT.register(CUSTOM_PHASE, (dispatcher, registryAccess) -> {
            registeredIn = dispatcher;
            REGISTERED.clear();
            registerAliases(dispatcher);
            syncInto(dispatcher);
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                if (syncPending && System.currentTimeMillis() - lastEditMs >= SYNC_QUIET_MS) {
                    syncPending = false;
                    syncNow();
                }
            } catch (Exception e) {
                LOGGER.warn("[CommandShortcuts] custom sync failed", e);
            }
        });
    }

    /** The tab (or a profile load) changed the custom list: register what is new once he has stopped typing. */
    public static void customsChanged() {
        lastEditMs = System.currentTimeMillis();
        syncPending = true;
    }

    /** Adds every live custom shortcut the active dispatcher does not have yet, and re-merges tab completion. */
    public static void syncNow() {
        CommandDispatcher<FabricClientCommandSource> d = ClientCommandInternals.getActiveDispatcher();
        if (d == null) {
            return;
        }
        if (d != registeredIn) {
            registeredIn = d;
            REGISTERED.clear();
        }
        if (!syncInto(d)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) {
            @SuppressWarnings({"unchecked", "rawtypes"})
            CommandDispatcher<FabricClientCommandSource> tree = (CommandDispatcher) mc.getConnection().getCommands();
            ClientCommandInternals.addCommands(tree, (FabricClientCommandSource) mc.getConnection().getSuggestionsProvider());
        }
    }

    /** @return true if a root was added. */
    private static boolean syncInto(CommandDispatcher<FabricClientCommandSource> d) {
        CommandShortcutsConfig cfg = CommandShortcutsConfig.getInstance();
        boolean added = false;
        for (CommandShortcutsConfig.CustomShortcut c : cfg.customs()) {
            String name = c.name();
            if (!isLive(c) || REGISTERED.contains(name)) {
                continue;
            }
            String problem = nameProblem(name, c);
            if (problem != null) {
                LOGGER.warn("[CommandShortcuts] custom /{} not registered: {}", name, problem);
                continue;
            }
            d.register(CommandTreeRefresh.gated(ClientCommands.literal(name).executes(ctx -> execCustom(name)),
                    () -> isLive(CommandShortcutsConfig.getInstance().customNamed(name))));
            REGISTERED.add(name);
            added = true;
        }
        return added;
    }

    /** Whether typing this shortcut should run it right now (master switch, its own toggle, a name and a command). */
    public static boolean isLive(CommandShortcutsConfig.CustomShortcut c) {
        return c != null && c.isEnabled() && !c.name().isEmpty() && !commandOf(c).isEmpty()
                && CommandShortcutsConfig.getInstance().isEnabledRaw();
    }

    /** Whether this row's KEY should send its command (the tick checks the master switch and gate itself); a name is not needed. */
    public static boolean isKeyLive(CommandShortcutsConfig.CustomShortcut c) {
        return c != null && c.isEnabled() && !commandOf(c).isEmpty();
    }

    /** Custom roots in the active dispatcher - his own data, which the testkit's command sweep (306) leaves out. */
    public static Set<String> customRoots() {
        return ClientCommandInternals.getActiveDispatcher() != registeredIn ? Set.of() : Set.copyOf(REGISTERED);
    }

    /** Whether {@code name} is in the active dispatcher as one of his shortcuts (the tab's "is it on" answer). */
    public static boolean isRegistered(String name) {
        return name != null && customRoots().contains(name);
    }

    /** The command to send, slash and outer spaces removed. */
    public static String commandOf(CommandShortcutsConfig.CustomShortcut c) {
        String s = c == null ? "" : c.command().trim();
        while (s.startsWith("/")) {
            s = s.substring(1).trim();
        }
        return s;
    }

    /**
     * Why {@code name} cannot be a custom shortcut, or null when it can: not a legal literal, a built-in word, another
     * custom row, or a root another mod, Fabric, this mod or the server registered (the last two only checkable in a
     * world). Case-insensitive, like Hypixel's commands.
     */
    public static String nameProblem(String name, CommandShortcutsConfig.CustomShortcut self) {
        if (name == null || name.isEmpty()) {
            return "Type a name.";
        }
        if (!CommandShortcutsConfig.CUSTOM_NAME.matcher(name).matches()) {
            return "Use letters, digits and _ only, up to " + CommandShortcutsConfig.MAX_CUSTOM_NAME + ".";
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.equals("kuudra")) {
            return "/" + name + " is a built-in shortcut.";
        }
        for (Shortcut s : Shortcut.values()) {
            if (s.literal.equals(lower)) {
                return "/" + name + " is a built-in shortcut.";
            }
        }
        for (CommandShortcutsConfig.CustomShortcut c : CommandShortcutsConfig.getInstance().customs()) {
            if (c != self && c.name().equalsIgnoreCase(name)) {
                return "/" + name + " is already one of your shortcuts.";
            }
        }
        Set<String> ours = customRoots();
        Set<String> client = new java.util.HashSet<>();
        CommandDispatcher<FabricClientCommandSource> d = ClientCommandInternals.getActiveDispatcher();
        if (d != null) {
            for (CommandNode<FabricClientCommandSource> root : d.getRoot().getChildren()) {
                String n = root.getName();
                client.add(n.toLowerCase(Locale.ROOT));
                if (n.equalsIgnoreCase(name) && !ours.contains(n)) {
                    return "/" + name + " is already a client command (this mod or another) - pick another name.";
                }
            }
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null) {
            for (CommandNode<?> root : mc.getConnection().getCommands().getRoot().getChildren()) {
                String n = root.getName();
                if (n.equalsIgnoreCase(name) && !ours.contains(n) && !client.contains(n.toLowerCase(Locale.ROOT))) {
                    return "/" + name + " is already a server command - pick another name.";
                }
            }
        }
        return null;
    }

    private static int execCustom(String name) {
        try {
            CommandShortcutsConfig.CustomShortcut c = CommandShortcutsConfig.getInstance().customNamed(name);
            if (!isLive(c)) {
                return 0;   // unreachable through the dispatcher: requires() already refused it
            }
            if (!SkyblockGate.allows()) {
                ModChat.send(FEATURE, ModChat.bad("Command shortcuts are paused outside Skyblock / p3sim."));
                return 0;
            }
            return ServerCommands.toServer(commandOf(c)) ? 1 : 0;
        } catch (Exception e) {
            LOGGER.warn("[CommandShortcuts] custom /{} failed", name, e);
            return 0;
        }
    }

    /** Shared body every alias (and {@code /kuudra <tier>}) runs through - never throws. */
    private static int exec(Shortcut s) {
        try {
            CommandShortcutsConfig cfg = CommandShortcutsConfig.getInstance();
            if (!cfg.isEnabledRaw() || !cfg.isOn(s)) {
                // Only reachable via "/kuudra <tier>" for a tier turned off after the dispatcher was built.
                ModChat.send(FEATURE, ModChat.bad(s.label + " is turned off"),
                        ModChat.text(" - turn it back on in the Custom Commands tab."));
                return 0;
            }
            if (!SkyblockGate.allows()) {
                ModChat.send(FEATURE, ModChat.bad("Command shortcuts are paused outside Skyblock / p3sim."));
                return 0;
            }
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) {
                return 0;
            }
            client.player.connection.sendCommand("joininstance " + s.instanceId);
            return 1;
        } catch (Exception e) {
            LOGGER.warn("[CommandShortcuts] {} failed", s, e);
            return 0;
        }
    }
}
