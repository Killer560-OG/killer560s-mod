package com.killer560.hub.autoroutes;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Persisted Auto Routes settings ({@code killer560smod-autoroutes-settings.json}), separate from the routes file ({@link RouteStore})
 * so sharing routes never hands over keybinds and colors. As in {@code leveraura/LeverAuraConfig}, getters that can make the
 * feature act are gated on cheat build and {@link com.killer560.hub.util.SkyblockGate}; {@code ...Raw()} getters are for tab labels.
 * A file whose parse failed is never overwritten by the load itself.
 */
public final class AutoRoutesConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-autoroutes-settings.json");

    /** Node marker styles (Box / Filled box / Cylinder). */
    public enum RenderStyle {
        BOX, FILLED, CYLINDER;

        public String label() {
            return switch (this) {
                case BOX -> "Box";
                case FILLED -> "Filled box";
                case CYLINDER -> "Cylinder";
            };
        }
    }

    /** What {@link MimicKiller} does after he clicks a trapped chest. */
    public enum KillMimic {
        OFF, HYPERION, SPIRIT_SCEPTRE, BOTH;

        public String label() {
            return switch (this) {
                case OFF -> "Off";
                case HYPERION -> "Hyperion";
                case SPIRIT_SCEPTRE -> "Spirit Sceptre";
                case BOTH -> "Both";
            };
        }

        /** The item's Skyblock id, for {@link ItemIdentity#findHotbarSlot} (any wither blade matches HYPERION). */
        public String itemId() {
            return this == SPIRIT_SCEPTRE ? "BAT_WAND" : "HYPERION";
        }
    }

    /** What a CRYPT node attacks with. */
    /** How a route breaks blocks. BREAKER_AURA follows the Breaker Aura card; the others override it for routes only. */
    public enum BreakStyle {
        BREAKER_AURA("Breaker Aura"), LEGIT_MULTI("Legit Multi Break"), BURST("Burst Multi Break (flags Grim)");

        public final String label;

        BreakStyle(String label) {
            this.label = label;
        }
    }

    public enum CryptWeapon {
        HYPERION, SPIRIT_SCEPTRE,
        /** Per node, the better of the two for the mobs in sight ({@link ArWeaponChoice}). */
        BOTH;

        public String label() {
            return this == HYPERION ? "Hyperion" : this == BOTH ? "Both" : "Spirit Sceptre";
        }

        /** As {@link KillMimic#itemId}. */
        public String itemId() {
            return this == SPIRIT_SCEPTRE ? "BAT_WAND" : "HYPERION";
        }
    }

    /** Stable keybind ids, one per {@code /ar} command, all default unbound ({@link KeyUtil#NONE}). Unknown ids are accepted too. */
    /** Built from {@link AutoRoutesCommands.Action} so the stored ids ARE the ids the tab and keybinds use. */
    public static final java.util.List<String> KEYBIND_IDS = java.util.Arrays.stream(
                    com.killer560.hub.autoroutes.AutoRoutesCommands.Action.values())
            .map(a -> a.id)
            .toList();

    public static final float MIN_THICKNESS = 1f;
    public static final float MAX_THICKNESS = 8f;
    public static final float MIN_HEIGHT = 0.1f;
    public static final float MAX_HEIGHT = 1f;
    public static final int MIN_INTERACT_DELAY = 0;
    public static final int MAX_INTERACT_DELAY = 6;
    public static final double MIN_DRIFT = 0.5;
    public static final double MAX_DRIFT = 6.0;
    public static final int MIN_REACH_TIMEOUT = 10;
    public static final int MAX_REACH_TIMEOUT = 400;

    private static AutoRoutesConfig instance;

    private boolean enabled = false;
    private boolean legitMode = false;
    /** Do not start a route halfway through; forced on in legit mode. */
    private boolean startFromStartNodeOnly = true;
    /** ON: the Interactive Map's SCREEN counts as no screen (nodes fire, a route keeps running); its own warps still stop routes. */
    /** Replan For My Range: saved path warps longer than this player's etherwarp reaches are planned again for his range. */
    private boolean replanForRange = false;
    /** Start On Predicted Landing: a start-node trip's last warp, still in flight, already starts the route. Off by default. */
    private boolean startOnLanding = false;
    /** Master Mode: One Try - each crypt / Mimic / Prince kill step makes one use and moves on; Skip Kills (no effect while One Try is off) skips them. */
    private boolean masterOneTry = false;
    private boolean masterSkipKills = false;
    private KillMimic killMimic = KillMimic.OFF;
    private CryptWeapon cryptWeapon = CryptWeapon.HYPERION;
    /** How long a crypt node keeps attacking before the route moves on without a kill. Ticks. */
    public static final int MIN_CRYPT_ATTACK_TICKS = 10;
    public static final int MAX_CRYPT_ATTACK_TICKS = 200;
    private int cryptAttackTicks = 100;
    /** What a BAT node uses, and how long it keeps using it without a bat kill; same choices and range as the crypt node's. */
    private CryptWeapon batWeapon = CryptWeapon.HYPERION;
    private BreakStyle breakStyle = BreakStyle.BREAKER_AURA;
    /** One Tick Breaker (killer560, 2026-12-02, default OFF, "flags Grim"): routes dig as Breaker Aura's Burst does, unaimed. */
    private boolean breakOneTick;
    private int batAttackTicks = 100;
    /** Kill Mimic with the Spirit Sceptre: how long it keeps using before giving up. */
    public static final int MIN_MIMIC_TIMEOUT_TICKS = 10;
    public static final int MAX_MIMIC_TIMEOUT_TICKS = 200;
    private int mimicTimeoutTicks = 100;
    /** Etherwarps Per Second: a PACE, consecutive chain etherwarps (and path hops) are at least 20/rate ticks apart; 20 = as fast as the server confirms landings. */
    public static final int MIN_WARPS_PER_SECOND = 1;
    public static final int MAX_WARPS_PER_SECOND = 20;
    private int etherwarpsPerSecond = 20;
    private boolean uniformColor = false;
    private int uniformColorArgb = 0xFF00FFFF;
    private int activeColorArgb = 0xFFFFFFFF;
    private final Map<RouteNode.Type, Integer> nodeColors = new EnumMap<>(RouteNode.Type.class);
    private RenderStyle renderStyle = RenderStyle.BOX;
    /** How a breaker node's picked blocks are drawn in edit mode (Breaker Aura's own enums and draw); HIGHLIGHT is depth-tested, WAYPOINT draws through walls. */
    private com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerDisplay breakerDisplay =
            com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerDisplay.HIGHLIGHT;
    /** Outline / Fill / Filled Outline for those blocks. */
    private com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerStyle breakerStyle =
            com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerStyle.FILLED_OUTLINE;
    private float thickness = 4f;
    private float height = 0.1f;
    /** Ticks between a rotation settling and the click that follows it (the reference "Interact delay"). */
    private int interactDelayTicks = 2;
    /** Further than this from the recorded path and playback gives up (lag defense, see the spec). */
    private double maxDriftDistance = 2.5;
    /** No progress along the path for this many ticks and playback gives up. */
    private int reachTimeoutTicks = 60;
    /** The settings tab's two collapsible sections. Closed by default, remembered across restarts. */
    private boolean colorsSectionOpen = false;
    private boolean keybindsSectionOpen = false;
    private boolean chatFeedback = true;
    /** Each node's number (its position in the room's list, as /ar list takes) drawn over it, AP3's "Show Node Numbers". On by default. */
    private boolean showNodeNumbers = true;
    /** The Auto Routes Progress HUD: the room's route percent and, while Auto Clear, Auto Secret or Autopilot runs, the next rooms. Off by default; {@link #progressHudRooms} is how many it lists. */
    public static final int MIN_PROGRESS_ROOMS = 1;
    public static final int MAX_PROGRESS_ROOMS = 15;
    private boolean progressHud = false;
    private int progressHudRooms = 5;
    private final Map<String, Integer> keybinds = new LinkedHashMap<>();

    private AutoRoutesConfig() {
        for (RouteNode.Type t : RouteNode.Type.values()) {
            nodeColors.put(t, defaultNodeColor(t));
        }
        for (String id : KEYBIND_IDS) {
            keybinds.put(id, KeyUtil.NONE);
        }
    }

    /** The per-action colors (superboom nodes red, bat nodes bat colored; await, the bat-secret wait, is bat brown). */
    public static int defaultNodeColor(RouteNode.Type type) {
        return switch (type) {
            case START -> 0xFF55FF55;
            case WALK -> 0xFFFFFFFF;
            case ETHERWARP -> 0xFF00FFFF;
            case USE_ITEM -> 0xFFA0522D;
            case DUNGEON_BREAKER -> 0xFFFFA500;
            case BOOM -> 0xFFFF0000;
            case AWAIT -> 0xFF6B4E2E;
            case ROTATE -> 0xFFFFFF00;
            case UNSNEAK -> 0xFFFF00FF;
            case COMMAND -> 0xFFC0C0C0;
            case PATH -> 0xFF9B59FF;
            case CRYPT -> 0xFF7FFF7F;
            case BAT -> 0xFF8B5A2B;
            case JUMP -> 0xFF4F8BFF;
            // AP3's Align color.
            case ALIGN -> 0xFFFFA040;
        };
    }

    public static AutoRoutesConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Loads, then tells FeatureBits a gated setting may have changed (profile apply reloads every config). */
    public static void load() {
        load0();
        com.killer560.hub.util.FeatureBits.changed();
    }

    private static void load0() {
        AutoRoutesConfig cfg = new AutoRoutesConfig();
        boolean migrateChain = false;
        boolean zpc = false;
        boolean charged = false;
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                cfg.enabled = ConfigJson.getBool(o, "enabled", cfg.enabled);
                cfg.legitMode = legitModeSelectable() && ConfigJson.getBool(o, "legitMode", false);
                // Zero Ping Chain and Charged Chain moved to the Etherwarp tab; Blink The Chain is gone.
                migrateChain = o.has("zeroPingChain") || o.has("chargedChain") || o.has("blinkChain");
                if (migrateChain) {
                    zpc = ConfigJson.getBool(o, "zeroPingChain", false);
                    charged = zpc && ConfigJson.getBool(o, "chargedChain", false);
                }
                cfg.replanForRange = ConfigJson.getBool(o, "replanForRange", cfg.replanForRange);
                cfg.startOnLanding = ConfigJson.getBool(o, "startOnLanding", cfg.startOnLanding);
                cfg.startFromStartNodeOnly = ConfigJson.getBool(o, "startFromStartNodeOnly", cfg.startFromStartNodeOnly);
                cfg.killMimic = ConfigJson.getEnum(o, "killMimic", KillMimic.class, cfg.killMimic);
                cfg.masterOneTry = ConfigJson.getBool(o, "masterOneTry", cfg.masterOneTry);
                cfg.masterSkipKills = ConfigJson.getBool(o, "masterSkipKills", cfg.masterSkipKills);
                cfg.cryptWeapon = ConfigJson.getEnum(o, "cryptWeapon", CryptWeapon.class, cfg.cryptWeapon);
                cfg.setCryptAttackTicks(ConfigJson.getInt(o, "cryptAttackTicks", cfg.cryptAttackTicks));
                cfg.batWeapon = ConfigJson.getEnum(o, "batWeapon", CryptWeapon.class, cfg.batWeapon);
                cfg.breakStyle = ConfigJson.getEnum(o, "breakStyle", BreakStyle.class, cfg.breakStyle);
                cfg.breakOneTick = ConfigJson.getBool(o, "breakOneTick", cfg.breakOneTick);
                cfg.setBatAttackTicks(ConfigJson.getInt(o, "batAttackTicks", cfg.batAttackTicks));
                cfg.setMimicTimeoutTicks(ConfigJson.getInt(o, "mimicTimeoutTicks", cfg.mimicTimeoutTicks));
                cfg.setEtherwarpsPerSecond(ConfigJson.getInt(o, "etherwarpsPerSecond", cfg.etherwarpsPerSecond));
                cfg.uniformColor = ConfigJson.getBool(o, "uniformColor", cfg.uniformColor);
                cfg.uniformColorArgb = ConfigJson.getInt(o, "uniformColorArgb", cfg.uniformColorArgb);
                cfg.activeColorArgb = ConfigJson.getInt(o, "activeColorArgb", cfg.activeColorArgb);
                JsonObject colors = ConfigJson.getObject(o, "nodeColors");
                if (colors != null) {
                    for (RouteNode.Type t : RouteNode.Type.values()) {
                        cfg.nodeColors.put(t, ConfigJson.getInt(colors, t.name(), cfg.nodeColors.get(t)));
                    }
                }
                cfg.renderStyle = ConfigJson.getEnum(o, "renderStyle", RenderStyle.class, cfg.renderStyle);
                cfg.setBreakerDisplay(ConfigJson.getEnum(o, "breakerDisplay",
                        com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerDisplay.class, cfg.breakerDisplay));
                cfg.setBreakerStyle(ConfigJson.getEnum(o, "breakerStyle",
                        com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerStyle.class, cfg.breakerStyle));
                cfg.setThickness(ConfigJson.getFloat(o, "thickness", cfg.thickness));
                cfg.setHeight(ConfigJson.getFloat(o, "height", cfg.height));
                cfg.setInteractDelayTicks(ConfigJson.getInt(o, "interactDelayTicks", cfg.interactDelayTicks));
                cfg.setMaxDriftDistance(ConfigJson.getDouble(o, "maxDriftDistance", cfg.maxDriftDistance));
                cfg.setReachTimeoutTicks(ConfigJson.getInt(o, "reachTimeoutTicks", cfg.reachTimeoutTicks));
                cfg.colorsSectionOpen = ConfigJson.getBool(o, "colorsSectionOpen", cfg.colorsSectionOpen);
                cfg.keybindsSectionOpen = ConfigJson.getBool(o, "keybindsSectionOpen", cfg.keybindsSectionOpen);
                cfg.chatFeedback = ConfigJson.getBool(o, "chatFeedback", cfg.chatFeedback);
                cfg.showNodeNumbers = ConfigJson.getBool(o, "showNodeNumbers", cfg.showNodeNumbers);
                cfg.progressHud = ConfigJson.getBool(o, "progressHud", cfg.progressHud);
                cfg.setProgressHudRooms(ConfigJson.getInt(o, "progressHudRooms", cfg.progressHudRooms));
                JsonObject keys = ConfigJson.getObject(o, "keybinds");
                if (keys != null) {
                    for (String id : keys.keySet()) {
                        cfg.keybinds.put(id, KeyUtil.sanitize(ConfigJson.getInt(keys, id, KeyUtil.NONE)));
                    }
                }
            } catch (Exception e) {
                // unreadable file (not just a bad key) - keep defaults; the next explicit save() rewrites it
            }
        }
        instance = cfg;
        if (migrateChain) {
            com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance().migrateFromRoutes(zpc, charged);
            cfg.save();
        }
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.addProperty("legitMode", legitMode);
        o.addProperty("replanForRange", replanForRange);
        o.addProperty("startOnLanding", startOnLanding);
        o.addProperty("startFromStartNodeOnly", startFromStartNodeOnly);
        o.addProperty("killMimic", killMimic.name());
        o.addProperty("masterOneTry", masterOneTry);
        o.addProperty("masterSkipKills", masterSkipKills);
        o.addProperty("cryptWeapon", cryptWeapon.name());
        o.addProperty("cryptAttackTicks", cryptAttackTicks);
        o.addProperty("batWeapon", batWeapon.name());
        o.addProperty("breakStyle", breakStyle.name());
        o.addProperty("breakOneTick", breakOneTick);
        o.addProperty("batAttackTicks", batAttackTicks);
        o.addProperty("mimicTimeoutTicks", mimicTimeoutTicks);
        o.addProperty("etherwarpsPerSecond", etherwarpsPerSecond);
        o.addProperty("uniformColor", uniformColor);
        o.addProperty("colorsSectionOpen", colorsSectionOpen);
        o.addProperty("keybindsSectionOpen", keybindsSectionOpen);
        o.addProperty("uniformColorArgb", uniformColorArgb);
        o.addProperty("activeColorArgb", activeColorArgb);
        JsonObject colors = new JsonObject();
        for (RouteNode.Type t : RouteNode.Type.values()) {
            colors.addProperty(t.name(), nodeColors.get(t));
        }
        o.add("nodeColors", colors);
        o.addProperty("renderStyle", renderStyle.name());
        o.addProperty("breakerDisplay", breakerDisplay.name());
        o.addProperty("breakerStyle", breakerStyle.name());
        o.addProperty("thickness", thickness);
        o.addProperty("height", height);
        o.addProperty("interactDelayTicks", interactDelayTicks);
        o.addProperty("maxDriftDistance", maxDriftDistance);
        o.addProperty("reachTimeoutTicks", reachTimeoutTicks);
        o.addProperty("chatFeedback", chatFeedback);
        o.addProperty("showNodeNumbers", showNodeNumbers);
        o.addProperty("progressHud", progressHud);
        o.addProperty("progressHudRooms", progressHudRooms);
        JsonObject keys = new JsonObject();
        for (Map.Entry<String, Integer> e : keybinds.entrySet()) {
            keys.addProperty(e.getKey(), e.getValue());
        }
        o.add("keybinds", keys);
        ConfigJson.write(CONFIG_PATH, o);
    }

    /** The legit jar can never report true here, even from a copied cheat-build config file. */
    public boolean isEnabled() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && enabled
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    public boolean isEnabledRaw() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; com.killer560.hub.util.FeatureBits.changed(); }

    /**
     * Only a {@code -PtestingBuild} jar can report legit; every other jar runs obvious whatever the config says (an old
     * {@code legitMode: true} stays on disk untouched).
     */
    public boolean isLegitMode() { return legitMode; }
    /** True when the mode can be chosen at all (the Mode row exists). False in every build; to bring it back return BuildVariant.TESTING (or true) here. */
    public static boolean legitModeSelectable() { return false; }
    public void setLegitMode(boolean v) { legitMode = v && legitModeSelectable(); }

    /** Charged Chain: with Blink charging, a chain spends Blink's banked ticks to fire all its warps inside one real tick. Needs no Zero Ping Etherwarp switch. */
    public boolean isChargedChain() {
        return !isLegitMode() && com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance()
                .multiWarpsFor(com.killer560.hub.zpew.ZpewSource.AUTO_ROUTES);
    }

    public boolean isReplanForRange() {
        return replanForRange;
    }

    public void setReplanForRange(boolean v) {
        replanForRange = v;
    }

    public boolean isStartOnLanding() {
        return startOnLanding && !isLegitMode();
    }

    public void setStartOnLanding(boolean v) {
        startOnLanding = v;
    }

    /** Forced on in legit mode: it can only start from the start node. */
    public boolean isStartFromStartNodeOnly() { return isLegitMode() || startFromStartNodeOnly; }
    public boolean isStartFromStartNodeOnlyRaw() { return startFromStartNodeOnly; }
    public void setStartFromStartNodeOnly(boolean v) { startFromStartNodeOnly = v; }
    public boolean isMasterOneTry() { return masterOneTry; }
    public void setMasterOneTry(boolean v) { masterOneTry = v; }
    public boolean isMasterSkipKills() { return masterSkipKills; }
    public void setMasterSkipKills(boolean v) { masterSkipKills = v; }
    /** One Try is on and the run is a Master Mode floor as the sidebar shows it (DungeonState.isMasterMode, no scan). */
    public boolean masterOneTryNow() { return masterOneTry && isMasterFloor(); }
    /** Skip Kills applies: One Try on, Skip Kills on, Master Mode floor. */
    public boolean masterSkipNow() { return masterOneTry && masterSkipKills && isMasterFloor(); }
    private static boolean isMasterFloor() { return com.killer560.hub.secrets.DungeonState.isMasterMode(); }

    public boolean isUniformColor() { return uniformColor; }
    public void setUniformColor(boolean v) { uniformColor = v; }

    public int getUniformColorArgb() { return uniformColorArgb; }
    public void setUniformColorArgb(int argb) { uniformColorArgb = argb; }

    public int getActiveColorArgb() { return activeColorArgb; }
    public void setActiveColorArgb(int argb) { activeColorArgb = argb; }

    public int getNodeColorArgb(RouteNode.Type type) {
        Integer c = type == null ? null : nodeColors.get(type);
        return c == null ? 0xFFFFFFFF : c;
    }

    public void setNodeColorArgb(RouteNode.Type type, int argb) {
        if (type != null) {
            nodeColors.put(type, argb);
        }
    }

    /** The color a node should render with: its own override, else the uniform color, else its type's. */
    public int colorFor(RouteNode node) {
        if (node != null && node.colour != null) {
            return node.colour;
        }
        if (uniformColor) {
            return uniformColorArgb;
        }
        return getNodeColorArgb(node == null ? null : node.type);
    }

    public KillMimic getKillMimic() { return killMimic; }
    public void setKillMimic(KillMimic v) { killMimic = v == null ? KillMimic.OFF : v; }
    public CryptWeapon getCryptWeapon() { return cryptWeapon; }
    public void setCryptWeapon(CryptWeapon v) { cryptWeapon = v == null ? CryptWeapon.HYPERION : v; }
    public int getCryptAttackTicks() { return cryptAttackTicks; }
    public void setCryptAttackTicks(int v) {
        cryptAttackTicks = Math.max(MIN_CRYPT_ATTACK_TICKS, Math.min(MAX_CRYPT_ATTACK_TICKS, v));
    }
    public BreakStyle getBreakStyle() { return breakStyle; }
    public void setBreakStyle(BreakStyle v) { breakStyle = v == null ? BreakStyle.BREAKER_AURA : v; }
    public boolean isBreakOneTick() { return breakOneTick; }
    public void setBreakOneTick(boolean v) { breakOneTick = v; }
    /** One Tick Breaker is on: every block in reach on one tick on whatever look is set, no turn. Cheat build only. */
    public boolean breakAnyLook() {
        return breakOneTick && com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED;
    }
    /** The routes' break style: Burst (all blocks in reach at once). Cheat build only, as the card's own switch is. */
    public boolean breakBurst() {
        return breakAnyLook() || (breakStyle == BreakStyle.BREAKER_AURA ? com.killer560.hub.dungeonextras.DungeonExtrasConfig.getInstance().isBreakerAuraBurstMultiBreak()
                : breakStyle == BreakStyle.BURST && com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }
    /** Back to back digs (Legit Multi Break: one aimed dig a tick, or Burst); false only when the card says single. */
    public boolean breakMulti() {
        return breakAnyLook() || breakStyle != BreakStyle.BREAKER_AURA
                || com.killer560.hub.dungeonextras.DungeonExtrasConfig.getInstance().isBreakerAuraAnyMultiBreak();
    }
    public CryptWeapon getBatWeapon() { return batWeapon; }
    public void setBatWeapon(CryptWeapon v) { batWeapon = v == null ? CryptWeapon.HYPERION : v; }
    public int getBatAttackTicks() { return batAttackTicks; }
    public void setBatAttackTicks(int v) {
        batAttackTicks = Math.max(MIN_CRYPT_ATTACK_TICKS, Math.min(MAX_CRYPT_ATTACK_TICKS, v));
    }
    public int getMimicTimeoutTicks() { return mimicTimeoutTicks; }
    public void setMimicTimeoutTicks(int v) {
        mimicTimeoutTicks = Math.max(MIN_MIMIC_TIMEOUT_TICKS, Math.min(MAX_MIMIC_TIMEOUT_TICKS, v));
    }
    public int getEtherwarpsPerSecond() { return etherwarpsPerSecond; }
    public void setEtherwarpsPerSecond(int v) {
        etherwarpsPerSecond = Math.max(MIN_WARPS_PER_SECOND, Math.min(MAX_WARPS_PER_SECOND, v));
    }

    public RenderStyle getRenderStyle() { return renderStyle; }
    public void setRenderStyle(RenderStyle v) { renderStyle = v == null ? RenderStyle.BOX : v; }

    public com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerDisplay getBreakerDisplay() { return breakerDisplay; }
    public void setBreakerDisplay(com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerDisplay v) {
        breakerDisplay = v == null ? com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerDisplay.HIGHLIGHT : v;
    }

    public com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerStyle getBreakerStyle() { return breakerStyle; }
    public void setBreakerStyle(com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerStyle v) {
        breakerStyle = v == null ? com.killer560.hub.dungeonextras.DungeonExtrasConfig.BreakerStyle.FILLED_OUTLINE : v;
    }

    public float getThickness() { return thickness; }
    public void setThickness(float v) {
        if (!Float.isFinite(v)) {
            return;
        }
        thickness = Math.max(MIN_THICKNESS, Math.min(MAX_THICKNESS, Math.round(v * 2f) / 2f));
    }

    public float getHeight() { return height; }
    public void setHeight(float v) {
        if (!Float.isFinite(v)) {
            return;
        }
        height = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, Math.round(v * 10f) / 10f));
    }

    public int getInteractDelayTicks() { return interactDelayTicks; }
    public void setInteractDelayTicks(int v) {
        interactDelayTicks = Math.max(MIN_INTERACT_DELAY, Math.min(MAX_INTERACT_DELAY, v));
    }

    public double getMaxDriftDistance() { return maxDriftDistance; }
    public void setMaxDriftDistance(double v) {
        if (!Double.isFinite(v)) {
            return;
        }
        maxDriftDistance = Math.max(MIN_DRIFT, Math.min(MAX_DRIFT, Math.round(v * 10.0) / 10.0));
    }

    public int getReachTimeoutTicks() { return reachTimeoutTicks; }
    public void setReachTimeoutTicks(int v) {
        reachTimeoutTicks = Math.max(MIN_REACH_TIMEOUT, Math.min(MAX_REACH_TIMEOUT, v));
    }

    public boolean isChatFeedback() { return chatFeedback; }
    public void setChatFeedback(boolean v) { chatFeedback = v; }

    /** GLFW key code for a command's keybind ({@link KeyUtil#NONE} when unbound). Ids are matched case-insensitively. */
    public int getKeybind(String id) {
        if (id == null) {
            return KeyUtil.NONE;
        }
        Integer code = keybinds.get(canonical(id));
        return code == null ? KeyUtil.NONE : code;
    }

    public void setKeybind(String id, int code) {
        if (id != null) {
            keybinds.put(canonical(id), KeyUtil.sanitize(code));
        }
    }

    private static String canonical(String id) {
        String t = id.trim();
        // Pollers ask for each known id every tick: answer with one hash lookup (EXACT) instead of an equalsIgnoreCase scan.
        String exact = EXACT_IDS == null ? null : EXACT_IDS.get(t); // null during class init
        if (exact != null) {
            return exact;
        }
        for (String known : KEYBIND_IDS) {
            if (known.equalsIgnoreCase(t)) {
                return known;
            }
        }
        return t.toLowerCase(Locale.ROOT);
    }

    /** {@link #canonical}'s answer for each id in {@link #KEYBIND_IDS}, spelled exactly as listed. */
    private static final java.util.Map<String, String> EXACT_IDS = exactIds();

    private static java.util.Map<String, String> exactIds() {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        for (String id : KEYBIND_IDS) {
            for (String known : KEYBIND_IDS) {
                if (known.equalsIgnoreCase(id)) {
                    m.putIfAbsent(id, known);
                    break;
                }
            }
        }
        return m;
    }

    /** Whether the progress HUD is switched on (the setting alone; the draw also needs the master Auto Routes switch). */
    public boolean isProgressHud() { return progressHud; }
    public void setProgressHud(boolean v) { progressHud = v; }
    public int getProgressHudRooms() { return progressHudRooms; }
    public void setProgressHudRooms(int v) {
        progressHudRooms = Math.max(MIN_PROGRESS_ROOMS, Math.min(MAX_PROGRESS_ROOMS, v));
    }

    public boolean isShowNodeNumbers() { return showNodeNumbers; }
    public void setShowNodeNumbers(boolean v) { showNodeNumbers = v; }
    public boolean isColorsSectionOpen() { return colorsSectionOpen; }
    public void setColorsSectionOpen(boolean v) { colorsSectionOpen = v; }

    public boolean isKeybindsSectionOpen() { return keybindsSectionOpen; }
    public void setKeybindsSectionOpen(boolean v) { keybindsSectionOpen = v; }
}
