package com.killer560.hub.profileviewer;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.profileviewer.data.NetworthView;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Persisted Profile Viewer settings. An old saved {@code apiKey} is carried through saves and never read.
 */
public final class ProfileViewerConfig {

    /** How /pv is drawn; {@code colours} are the five base colors {@code MenuStyle.derive} takes, null keeps the screen's own Theme. Shapes are drawn by {@code PvStyleChrome}. */
    public enum Style {
        DEFAULT("Default", null),
        NEU("NEU Classic", new int[]{0xFFFFAA00, 0xFF2B2B2B, 0xFF373737, 0xFFFFFFFF, 0xFF55FF55}),
        SBPV_LIGHT("SkyBlockPV Light", new int[]{0xFF8B3FD9, 0xFFC0C0C0, 0xFFD0D1D4, 0xFF555555, 0xFF3C8527}),
        SBPV_DARK("SkyBlockPV Dark", new int[]{0xFFB26BFF, 0xFF303030, 0xFF3A3A3A, 0xFFB5B5B5, 0xFF3C8527}),
        SBPV_CLEAR("SkyBlockPV Transparent", new int[]{0xFFB98CFF, 0xFF262626, 0xFF2E2E2E, 0xFFB5B5B5, 0xFF55AA55});

        public final String label;
        /** Shared and read every frame: never modify. */
        public final int[] colours;

        Style(String label, int[] colours) {
            this.label = label;
            this.colours = colours;
        }
    }

    /** One head in the recent-views list, keyed by {@link #uuid} so a rename never breaks history; {@link #name} is the last-known IGN. */
    public record RecentView(UUID uuid, String name, long viewedAt) {
    }

    /** Most recent views kept. */
    public static final int MAX_RECENT_VIEWS = 10;

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-profileviewer.json");

    private static ProfileViewerConfig instance;

    /** An old saved key: carried through saves, never used. */
    private String legacyKey = "";
    /** On: /pv, the keybind and the viewer are ours. Off: another mod's or the server's gets /pv. */
    private boolean enabled;
    /** GLFW key code, -1 = unbound. Opens the player under the crosshair, or yourself if none. */
    private int openKeyCode = -1;
    private boolean rememberLastPage = true;
    private int lastPage = 0;
    /** Networth page and Basic Info line show the total without cosmetic value. */
    private NetworthView networthView = NetworthView.ALL;
    /** How the Networth page prices items. */
    private PriceData.Pricing networthPricing = PriceData.Pricing.ITEM_VALUE;
    private Style style = Style.DEFAULT;
    /** Most-recently-viewed first. */
    private final List<RecentView> recentViews = new ArrayList<>();

    private ProfileViewerConfig() {
    }

    public static synchronized ProfileViewerConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static synchronized void load() {
        ProfileViewerConfig cfg = new ProfileViewerConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                cfg.legacyKey = ConfigJson.getString(obj, "apiKey", "");
                // an existing file keeps what "/pv Command" said (no value: its old default, ON); a fresh install stays OFF
                cfg.enabled = ConfigJson.getBool(obj, "enabled", ConfigJson.getBool(obj, "pvCommand", true));
                cfg.openKeyCode = ConfigJson.getInt(obj, "openKeyCode", -1);
                cfg.rememberLastPage = ConfigJson.getBool(obj, "rememberLastPage", true);
                cfg.lastPage = ConfigJson.getInt(obj, "lastPage", 0);
                cfg.networthView = ConfigJson.getEnum(obj, "networthView", NetworthView.class,
                        ConfigJson.getBool(obj, "nonCosmeticNetworth", false) ? NetworthView.NON_COSMETIC : NetworthView.ALL);
                cfg.networthPricing = ConfigJson.getEnum(obj, "networthPricing", PriceData.Pricing.class, PriceData.Pricing.ITEM_VALUE);
                cfg.style = ConfigJson.getEnum(obj, "style", Style.class, Style.DEFAULT);
                JsonArray recent = ConfigJson.getArray(obj, "recentViews");
                if (recent != null) {
                    for (JsonElement el : recent) {
                        // One malformed entry (bad/missing uuid) is skipped on its own.
                        if (el == null || !el.isJsonObject()) continue;
                        JsonObject o = el.getAsJsonObject();
                        UUID uuid = parseUuidQuiet(ConfigJson.getString(o, "uuid", ""));
                        if (uuid == null) continue;
                        cfg.recentViews.add(new RecentView(uuid, ConfigJson.getString(o, "name", ""),
                                ConfigJson.getLong(o, "viewedAt", 0)));
                        if (cfg.recentViews.size() >= MAX_RECENT_VIEWS) break;
                    }
                }
            } catch (Exception ignored) {
                // Unreadable file: keep defaults for this session (never log the contents - it has the key).
            }
        }
        instance = cfg;
    }

    public synchronized void save() {
        JsonObject obj = new JsonObject();
        if (!legacyKey.isEmpty()) obj.addProperty("apiKey", legacyKey);
        obj.addProperty("enabled", enabled);
        obj.addProperty("openKeyCode", openKeyCode);
        obj.addProperty("rememberLastPage", rememberLastPage);
        obj.addProperty("lastPage", lastPage);
        obj.addProperty("networthView", networthView.name());
        obj.addProperty("networthPricing", networthPricing.name());
        obj.addProperty("style", style.name());
        JsonArray recent = new JsonArray();
        for (RecentView v : recentViews) {
            JsonObject o = new JsonObject();
            o.addProperty("uuid", v.uuid().toString());
            o.addProperty("name", v.name());
            o.addProperty("viewedAt", v.viewedAt());
            recent.add(o);
        }
        obj.add("recentViews", recent);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Dashed or dashless hex only - kept local (rather than calling into {@code ProfileViewerApi}) so
     *  loading this config never triggers that class's HTTP client / executor to spin up. */
    private static UUID parseUuidQuiet(String s) {
        if (s == null) return null;
        String hex = s.replace("-", "");
        if (hex.length() != 32 || !hex.matches("[0-9a-fA-F]{32}")) return null;
        try {
            return new UUID(Long.parseUnsignedLong(hex.substring(0, 16), 16), Long.parseUnsignedLong(hex.substring(16), 16));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public synchronized boolean isEnabled() { return enabled; }

    public synchronized void setEnabled(boolean v) { this.enabled = v; }

    public synchronized int getOpenKeyCode() { return openKeyCode; }

    public synchronized void setOpenKeyCode(int openKeyCode) { this.openKeyCode = openKeyCode; }

    public synchronized boolean isRememberLastPage() { return rememberLastPage; }

    public synchronized void setRememberLastPage(boolean rememberLastPage) { this.rememberLastPage = rememberLastPage; }

    public synchronized int getLastPage() { return lastPage; }

    public synchronized void setLastPage(int lastPage) { this.lastPage = lastPage; }

    public synchronized NetworthView getNetworthView() { return networthView; }

    public synchronized void setNetworthView(NetworthView v) { networthView = v == null ? NetworthView.ALL : v; }

    public synchronized PriceData.Pricing getNetworthPricing() { return networthPricing; }

    public synchronized void setNetworthPricing(PriceData.Pricing p) {
        networthPricing = p == null ? PriceData.Pricing.ITEM_VALUE : p;
    }

    public synchronized Style getStyle() { return style; }

    public synchronized void setStyle(Style style) { this.style = style == null ? Style.DEFAULT : style; }

    public synchronized List<RecentView> getRecentViews() { return List.copyOf(recentViews); }

    /** Bumps {@code uuid} to the front of the recent-views list and saves; {@code name} is only the last-known IGN, shown until a live lookup. */
    public synchronized void recordRecentView(UUID uuid, String name) {
        if (uuid == null) return;
        recentViews.removeIf(v -> v.uuid().equals(uuid));
        recentViews.add(0, new RecentView(uuid, name == null ? "" : name, System.currentTimeMillis()));
        while (recentViews.size() > MAX_RECENT_VIEWS) {
            recentViews.remove(recentViews.size() - 1);
        }
        save();
    }
}
