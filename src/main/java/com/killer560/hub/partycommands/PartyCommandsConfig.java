package com.killer560.hub.partycommands;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.SkyblockGate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Locale;

/**
 * Persisted Party Commands settings ({@link PartyCommandsFeature}): the master toggle, one toggle per {@link Channel}
 * and one per {@link Command} (party management and informational replies in one list).
 * <p>
 * File version 2 migrates a version-1 file (or the old {@code killer560smod-chatcommands.json}) once: master on if
 * either old master was; an old "destructive" command stays ON only if "Allow Destructive Commands" was on too; info
 * commands and channels keep their old toggles; "Confirm Invites" and "racism" are dropped. The decision reads the OLD
 * files' keys only, never this object's fields after a carry-over.
 */
public final class PartyCommandsConfig {

    /** Where a "!" line came from, and so where its reply goes. {@code prefix} is the Hypixel command that posts
     *  into it ("msg" takes the sender's name after it); Mod Chat's "kc" is this mod's own and goes to the relay. */
    public enum Channel {
        PARTY("Party", "pc", true),
        GUILD("Guild", "gc", true),
        OFFICER("Officer", "oc", true),
        ALL("All Chat", "ac", true),
        MOD_CHAT("Mod Chat", "kc", true),
        PRIVATE("Private", "msg", true),
        COOP("Co-op", "cc", true);

        private final String label;
        private final String prefix;
        private final boolean defaultOn;

        Channel(String label, String prefix, boolean defaultOn) {
            this.label = label;
            this.prefix = prefix;
            this.defaultOn = defaultOn;
        }

        /** Button text, e.g. "Party (pc)". */
        public String label() { return label + " (" + prefix + ")"; }

        public String prefix() { return prefix; }

        String key() { return "channel." + name().toLowerCase(Locale.US); }
    }

    /** What a command does to the world - decides the teammate gate in {@link PartyCommandsFeature}. */
    public enum Kind {
        /** Changes the party or the run (warp, kick, invite, queue, downtime...): only a real teammate may ask. */
        PARTY,
        /** Answers with a line of text (coords, ping, 8ball...) or a harmless social action (boop). */
        INFO
    }

    /** Every command, in the order the tab lists them. {@code triggers} are the "!" words, the first canonical. */
    public enum Command {
        HELP("Help", Kind.INFO, true, "help", "h"),
        WARP("Warp", Kind.PARTY, true, "warp", "w"),
        WARP_TRANSFER("Warp + Transfer", Kind.PARTY, true, "warptransfer", "wt"),
        ALL_INVITE("All Invite", Kind.PARTY, true, "allinvite", "allinv"),
        TRANSFER("Transfer To Sender", Kind.PARTY, true, "pt", "ptme", "transfer"),
        INVITE("Invite", Kind.PARTY, true, "invite", "inv"),
        KICK("Kick", Kind.PARTY, true, "kick", "k"),
        KICK_OFFLINE("Kick Offline", Kind.PARTY, true, "kickoffline", "ko"),
        REINVITE("Reinvite", Kind.PARTY, true, "reinv", "reinvite"),
        DEMOTE("Demote", Kind.PARTY, true, "demote"),
        PROMOTE("Promote", Kind.PARTY, true, "promote"),
        QUEUE_INSTANCE("Queue Floor (!f7/!m7/!t5)", Kind.PARTY, true, "f1"),
        DOWNTIME("Downtime", Kind.PARTY, true, "dt", "downtime"),
        UN_DOWNTIME("Un-Downtime", Kind.PARTY, true, "undt", "undowntime"),
        BOOP("Boop", Kind.INFO, true, "boop"),
        // The informational replies; every command defaults ON, with only the Guild and All Chat channels off.
        COORDS("Coords", Kind.INFO, true, "coords", "co"),
        PING("Ping", Kind.INFO, true, "ping"),
        FPS("FPS", Kind.INFO, true, "fps"),
        TIME("Time", Kind.INFO, true, "time"),
        HOLDING("Holding", Kind.INFO, true, "holding"),
        COINFLIP("Coinflip", Kind.INFO, true, "cf", "coinflip"),
        EIGHT_BALL("8Ball", Kind.INFO, true, "8ball"),
        DICE("Dice", Kind.INFO, true, "dice"),
        CAT_FACT("Cat Fact", Kind.INFO, true, "catfact"),
        TPS("TPS", Kind.INFO, true, "tps"),
        LOCATION("Location", Kind.INFO, true, "location"),
        DISCORD("Discord", Kind.INFO, true, "discord", "dc", "killer", "k560");

        private final String label;
        private final Kind kind;
        private final boolean defaultOn;
        private final String[] triggers;

        Command(String label, Kind kind, boolean defaultOn, String... triggers) {
            this.label = label;
            this.kind = kind;
            this.defaultOn = defaultOn;
            this.triggers = triggers;
        }

        public String label() { return label; }

        public Kind kind() { return kind; }

        public boolean defaultOn() { return defaultOn; }

        public String[] triggers() { return triggers.clone(); }

        /** The canonical "!word" shown in {@code !help} replies. */
        public String canonical() { return triggers[0]; }

        String key() { return "cmd." + name().toLowerCase(Locale.US); }
    }

    /** The old "destructive" set, which also needed "Allow Destructive Commands" - read only by the migration. */
    private static final java.util.Set<Command> LEGACY_DESTRUCTIVE = java.util.EnumSet.of(Command.WARP,
            Command.WARP_TRANSFER, Command.KICK, Command.KICK_OFFLINE, Command.REINVITE, Command.DEMOTE,
            Command.QUEUE_INSTANCE);
    /** The old Chat Commands file's informational commands, by their key in that file (same "cmd.x" shape). */
    private static final java.util.Set<Command> LEGACY_INFO = java.util.EnumSet.of(Command.COORDS, Command.PING,
            Command.FPS, Command.TIME, Command.HOLDING, Command.COINFLIP, Command.EIGHT_BALL, Command.DICE,
            Command.TPS, Command.LOCATION, Command.DISCORD);

    static final int VERSION = 3;

    public static final int MIN_REINV = 1, MAX_REINV = 15, DEFAULT_REINV = 5;

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-partycommands.json");
    /** The retired Chat Commands file; read by the version-1 migration, never written. */
    private static final Path LEGACY_CHAT_PATH = ModPaths.config("killer560smod-chatcommands.json");

    private static PartyCommandsConfig instance;

    private boolean enabled = false;
    private final EnumMap<Channel, Boolean> channels = new EnumMap<>(Channel.class);
    private final EnumMap<Command, Boolean> commands = new EnumMap<>(Command.class);
    private int reinvDelay = DEFAULT_REINV;

    private PartyCommandsConfig() {
        for (Channel ch : Channel.values()) {
            channels.put(ch, ch.defaultOn);
        }
        for (Command c : Command.values()) {
            commands.put(c, c.defaultOn());
        }
    }

    public static PartyCommandsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        JsonObject own = read(CONFIG_PATH);
        loadOwn(own);
        takeReinvDelay(own);
    }

    /**
     * Reparty's file held the Reinv Delay before this one did. A value still there is taken over (unless {@code own} has one)
     * and then removed from it, so it is read once and a reset of this card stays a reset.
     */
    private static void takeReinvDelay(JsonObject own) {
        // Never a static field: a card reset deletes every settings file its config class holds in one.
        Path file = ModPaths.config("killer560smod-reparty.json");
        JsonObject reparty = read(file);
        if (reparty == null || !reparty.has("reinvDelay")) {
            return;
        }
        if (own == null || !own.has("reinvDelay")) {
            instance.setReinvDelay(ConfigJson.getInt(reparty, "reinvDelay", DEFAULT_REINV));
            instance.save();
        }
        reparty.remove("reinvDelay");
        ConfigJson.write(file, reparty);
    }

    private static void loadOwn(JsonObject obj) {
        PartyCommandsConfig cfg = new PartyCommandsConfig();
        JsonObject legacyChat = read(LEGACY_CHAT_PATH);
        // Decided by the key's PRESENCE: only version 2+ writes "version", so a version-1 file is exactly one without it.
        boolean current = obj != null && obj.has("version");
        if (current) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            // A file from before version 3 with the feature off never chose its chats: it takes the new defaults once.
            boolean oldOff = !cfg.enabled && ConfigJson.getInt(obj, "version", VERSION) < VERSION;
            for (Channel ch : Channel.values()) {
                cfg.channels.put(ch, oldOff ? ch.defaultOn : ConfigJson.getBool(obj, ch.key(), ch.defaultOn));
            }
            for (Command c : Command.values()) {
                cfg.commands.put(c, ConfigJson.getBool(obj, c.key(), c.defaultOn()));
            }
            cfg.setReinvDelay(ConfigJson.getInt(obj, "reinvDelay", DEFAULT_REINV));
            instance = cfg;
            return;
        }
        if (obj == null && legacyChat == null) {
            instance = cfg;   // a fresh install: defaults, nothing to migrate, nothing written until he changes one
            return;
        }
        migrate(cfg, obj, legacyChat);
        instance = cfg;
        cfg.save();
    }

    /** Version-1 files to version 2 - see the class doc. Reads only the OLD objects' keys. */
    static void migrate(PartyCommandsConfig cfg, JsonObject oldParty, JsonObject oldChat) {
        boolean partyOn = oldParty != null && ConfigJson.getBool(oldParty, "enabled", false);
        boolean chatOn = oldChat != null && ConfigJson.getBool(oldChat, "enabled", false);
        cfg.enabled = partyOn || chatOn;
        boolean allowDestructive = oldParty != null && ConfigJson.getBool(oldParty, "allowDestructive", false);
        for (Command c : Command.values()) {
            if (LEGACY_INFO.contains(c)) {
                cfg.commands.put(c, oldChat == null ? c.defaultOn() : ConfigJson.getBool(oldChat, c.key(), c.defaultOn()));
            } else {
                boolean own = oldParty != null && ConfigJson.getBool(oldParty, c.key(), false);
                cfg.commands.put(c, own && (!LEGACY_DESTRUCTIVE.contains(c) || allowDestructive));
            }
        }
        boolean chatParty = oldChat == null || ConfigJson.getBool(oldChat, "partyEnabled", true);
        cfg.channels.put(Channel.PARTY, partyOn || chatParty || oldParty != null);
        cfg.channels.put(Channel.GUILD, oldChat != null && ConfigJson.getBool(oldChat, "guildEnabled", false));
        cfg.channels.put(Channel.PRIVATE, oldChat == null || ConfigJson.getBool(oldChat, "privateEnabled", true));
        cfg.channels.put(Channel.COOP, oldChat == null || ConfigJson.getBool(oldChat, "coopEnabled", true));
        cfg.channels.put(Channel.ALL, false);
        cfg.channels.put(Channel.MOD_CHAT, true);
    }

    private static JsonObject read(Path path) {
        if (!Files.exists(path)) return null;
        try {
            return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;   // unreadable: treated as absent, so defaults (never a half-read mix)
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("version", VERSION);
        obj.addProperty("enabled", enabled);
        for (Channel ch : Channel.values()) {
            obj.addProperty(ch.key(), channels.getOrDefault(ch, ch.defaultOn));
        }
        for (Command c : Command.values()) {
            obj.addProperty(c.key(), commands.getOrDefault(c, c.defaultOn()));
        }
        obj.addProperty("reinvDelay", reinvDelay);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Gated like every other feature getter - off entirely outside Skyblock/p3sim while "Skyblock Only" is on. */
    public boolean isEnabled() { return enabled && SkyblockGate.allows(); }

    /** The real saved value, for the settings screen (which must show what is actually turned on). */
    public boolean isEnabledRaw() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isChannelOn(Channel channel) { return channel != null && Boolean.TRUE.equals(channels.get(channel)); }

    public void setChannelOn(Channel channel, boolean value) {
        if (channel != null) {
            channels.put(channel, value);
        }
    }

    public boolean isOn(Command command) { return command != null && Boolean.TRUE.equals(commands.get(command)); }

    public void setOn(Command command, boolean value) {
        if (command != null) {
            commands.put(command, value);
        }
    }

    /** Whether the command may run right now: feature on and its own toggle on. */
    public boolean allows(Command command) { return isEnabled() && isOn(command); }

    /** Seconds between the kick and the invite back after a member's !reinv. */
    public int getReinvDelay() { return reinvDelay; }

    public void setReinvDelay(int v) { reinvDelay = Math.max(MIN_REINV, Math.min(MAX_REINV, v)); }
}
