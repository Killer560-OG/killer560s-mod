package com.killer560.hub.commandprefix;

import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.SearchCommands;
import com.killer560.hub.util.CommandTreeRefresh;
import com.killer560.hub.util.ModLog;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.impl.command.client.ClientCommandInternals;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import com.killer560.hub.compat.McCompat;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.function.Function;

/**
 * Registers the whole command tree once per chosen name behind {@code requires(switch on)}; a name switched on later
 * is re-merged into tab completion by {@link CommandTreeRefresh}. Also runs what is typed with the Custom Open Command
 * or the Alternate Prefix.
 */
public final class CommandPrefixFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-commandprefix");
    /** After every other mod's default-phase registration, so a root another mod owns is already in the dispatcher. */
    private static final Identifier LATE = Identifier.fromNamespaceAndPath("killer560smod", "command_prefix");

    /** A second copy of the tree, on whatever the name switches say: its subcommands serve the custom text and prefixes. */
    private static final String OWN = "killer560smod-open";
    private static final CommandDispatcher<FabricClientCommandSource> SUBCOMMANDS = new CommandDispatcher<>();

    private CommandPrefixFeature() {
    }

    public static void register(Function<String, LiteralArgumentBuilder<FabricClientCommandSource>> tree) {
        ClientCommandRegistrationCallback.EVENT.addPhaseOrdering(Event.DEFAULT_PHASE, LATE);
        ClientCommandRegistrationCallback.EVENT.register(LATE, (dispatcher, registryAccess) -> {
            for (String name : CommandPrefixConfig.NAMES) {
                CommandNode<FabricClientCommandSource> existing = dispatcher.getRoot().getChild(name);
                // Legit GFS owns /k with its "gfs" subcommand only: ours merges beside it (each of ours is gated on the switch).
                if (existing != null && !existing.getChildren().stream().allMatch(n -> n.getName().equals("gfs"))) {
                    LOGGER.warn("[CommandPrefixes] /{} is already another command's root; not registered", name);
                    continue;
                }
                dispatcher.register(existing != null ? tree.apply(name) : tree.apply(name).requires(src -> on(name)));
            }
        });
        for (String name : CommandPrefixConfig.NAMES) {
            CommandTreeRefresh.watch(() -> CommandPrefixConfig.getInstance().isNameOn(name));
        }
        SUBCOMMANDS.register(tree.apply(OWN));
        ClientSendMessageEvents.ALLOW_CHAT.register(message -> allow(message, false));
        ClientSendMessageEvents.ALLOW_COMMAND.register(command -> allow("/" + command, true));
    }

    public static boolean on(String name) {
        return OWN.equals(name) || CommandPrefixConfig.getInstance().isNameOn(name);
    }

    /** A merged root (/k beside Legit GFS) is always parsed, so a bare name that is off must read as unknown. */
    public static void requireOn(String name) throws CommandSyntaxException {
        if (!on(name)) {
            throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().create();
        }
    }

    /** Opens the chat with a typed prefix (Prefix Key Opens Chat). True when it did: the mixin then cancels the event so the character is not typed twice. */
    public static boolean onChar(Minecraft mc, int codePoint) {
        CommandPrefixConfig cfg = CommandPrefixConfig.getInstance();
        if (!cfg.isAltOn() || !cfg.isOpensChat() || cfg.altChar().codePointAt(0) != codePoint
                || mc.player == null || McCompat.hasScreen(mc)) {
            return false;
        }
        McCompat.setScreen(mc, new ChatScreen(cfg.altChar(), false));
        return true;
    }

    public static void openMenu() {
        Minecraft client = Minecraft.getInstance();
        client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
        // Deferred: ChatScreen sets the screen to null after the line returns (docs/LESSONS-GUI.md).
        client.execute(() -> client.setScreenAndShow(new ModScreen(McCompat.screen(client))));
    }

    /** True when {@code root} is a client or server command. */
    static boolean isCommand(String root) {
        String word = root.toLowerCase(Locale.ROOT);
        CommandDispatcher<FabricClientCommandSource> d = ClientCommandInternals.getActiveDispatcher();
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        return d != null && d.getRoot().getChild(word) != null
                || connection != null && connection.getCommands().getRoot().getChild(word) != null;
    }

    /** False when the line was the open command or ran a mod command, so it is not sent. {@code text} keeps its slash. */
    private static boolean allow(String text, boolean command) {
        CommandPrefixConfig cfg = CommandPrefixConfig.getInstance();
        String line = text.trim();
        // A real command, client or server, is never taken over.
        if (command && (line.length() < 2 || isCommand(line.substring(1).split(" ")[0]))) {
            return true;
        }
        String open = cfg.isOpenOn() ? cfg.openCommand() : "";
        if (!open.isEmpty() && line.regionMatches(true, 0, open, 0, open.length())) {
            if (line.length() == open.length()) {
                openMenu();
                return false;
            }
            if (line.charAt(open.length()) == ' ' && run(line.substring(open.length()).trim(), true, false)) {
                return false;
            }
        }
        boolean alt = cfg.isAltOn() && line.startsWith(cfg.altChar());
        boolean symbol = !open.isEmpty() && !Character.isLetterOrDigit(open.codePointAt(0))
                && !line.isEmpty() && line.codePointAt(0) == open.codePointAt(0);
        return !(alt || symbol) || !run(line.substring(Character.charCount(line.codePointAt(0))), false, alt);
    }

    /** The command "word args" stands for: a mod command or /killer560 subcommand. Null for plain chat. */
    public static String commandFor(String line, boolean subcommandFirst, boolean anyClient) {
        int end = line.indexOf(' ');
        String word = (end < 0 ? line : line.substring(0, end)).toLowerCase(Locale.ROOT);
        CommandDispatcher<FabricClientCommandSource> d = ClientCommandInternals.getActiveDispatcher();
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (word.isEmpty() || d == null || connection == null) {
            return null;
        }
        CommandNode<FabricClientCommandSource> root = d.getRoot().getChild(word);
        boolean isRoot = false;
        if (root != null) {
            String handler = SearchCommands.handlerClass(root);
            // Another mod's client command runs only through the Alternate Prefix.
            isRoot = handler != null && handler.startsWith("com.killer560.")
                    || anyClient && root.canUse((FabricClientCommandSource) connection.getSuggestionsProvider());
        }
        boolean isSub = SUBCOMMANDS.getRoot().getChild(OWN).getChild(word) != null;
        String rest = end < 0 ? word : word + line.substring(end);
        if (isSub && (subcommandFirst || !isRoot)) {
            return OWN + " " + rest;
        }
        return isRoot ? rest : null;
    }

    private static boolean run(String line, boolean subcommandFirst, boolean anyClient) {
        String command = commandFor(line, subcommandFirst, anyClient);
        if (command == null) {
            return false;
        }
        FabricClientCommandSource src = (FabricClientCommandSource) Minecraft.getInstance().getConnection().getSuggestionsProvider();
        try {
            (command.startsWith(OWN) ? SUBCOMMANDS : ClientCommandInternals.getActiveDispatcher()).execute(command, src);
        } catch (CommandSyntaxException e) {
            src.sendError(Component.literal(e.getMessage()));
        } catch (RuntimeException e) {
            LOGGER.warn("[CommandPrefixes] /{} failed", command, e);
        }
        return true;
    }
}
