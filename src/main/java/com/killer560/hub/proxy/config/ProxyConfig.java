package com.killer560.hub.proxy.config;

import com.killer560.hub.util.DiskPoll;
import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.handler.proxy.ProxyHandler;
import io.netty.handler.proxy.Socks4ProxyHandler;
import io.netty.handler.proxy.Socks5ProxyHandler;
import com.killer560.hub.util.ConfigJson;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Singleton holding the proxy configuration ({@code config/killer560/system/proxy/proxyclient.json}), used to build the Netty {@link ProxyHandler}. */
public final class ProxyConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("proxyclient.json");

    private static ProxyConfig instance;

    /** Universal proxy: lives in Prism's shared data folder so every instance reads the same file, re-read when it changes. */
    private static final Path UNIVERSAL_PATH = universalPath();

    /** Prism's shared {@code prismaccountswitcher/universal-proxy.json}, or {@code -Dprismaccountswitcher.universalProxyFile} (test hook, docs/TESTING-HOOKS.md). */
    private static Path universalPath() {
        String override = System.getProperty("prismaccountswitcher.universalProxyFile");
        if (override != null && !override.isBlank()) return java.nio.file.Paths.get(override);
        return com.killer560.hub.accounts.core.LauncherAccounts.sharedDir().resolve("universal-proxy.json");
    }
    private static volatile ProxyConfig universal;
    private static long universalMtime = Long.MIN_VALUE;

    /** Where this config is saved - the per-instance file or the shared universal one. Not serialized. */
    private transient Path path = CONFIG_PATH;

    private ProxyType type = ProxyType.SOCKS5;
    private String host = "";
    private int port = 1080;
    private String username = "";
    private String password = "";
    private boolean enabled = false;

    private ProxyConfig() {
    }

    public static ProxyConfig getInstance() {
        if (instance == null) {
            instance = new ProxyConfig();
        }
        return instance;
    }


    /**
     * Loads config from disk, replacing the current singleton. Missing or
     * malformed files fall back to defaults (and are left untouched).
     */
    public static void load() { instance = readFrom(CONFIG_PATH); }

    /** The shared universal proxy, re-read from disk if another instance changed it. Never null. */
    public static synchronized ProxyConfig universal() {
        long mtime;
        try {
            mtime = Files.exists(UNIVERSAL_PATH) ? Files.getLastModifiedTime(UNIVERSAL_PATH).toMillis() : -1L;
        } catch (IOException e) {
            mtime = -1L;
        }
        if (universal == null || mtime != universalMtime) {
            universal = readFrom(UNIVERSAL_PATH);
            universalMtime = mtime;
        }
        return universal;
    }

    /** The proxy a new connection should use: the universal one when it's on, otherwise this instance's. */
    public static synchronized ProxyConfig effective() {
        // One universal() read, tested on that same object, so a re-read in between cannot return a stale disabled one. Synchronized against the toggles.
        ProxyConfig u = universal();
        return u.isEnabled() && u.hasValidAddress() ? u : getInstance();
    }

    /** True when the universal proxy is actually in force (on AND has an address) - same test as {@link #effective()}. */
    public static boolean isUniversalActive() {
        ProxyConfig u = universal();
        return u.isEnabled() && u.hasValidAddress();
    }

    private static final DiskPoll<ProxyConfig> UNIVERSAL_POLL = new DiskPoll<>(1000L, last -> universal());

    /** {@link #isUniversalActive} from memory, for a check every tick; another instance's switch shows within a second. */
    public static boolean isUniversalActiveInMemory() {
        UNIVERSAL_POLL.get();
        ProxyConfig u = universal;
        return u != null && u.isEnabled() && u.hasValidAddress();
    }

    // Universal toggle: the universal file is always a published copy of an instance proxy.

    /**
     * Turns the universal proxy ON by publishing this instance's proxy settings (type/host/port/credentials) into the
     * shared universal file, so every instance connects through it.
     *
     * @return false - and changes nothing - when this instance's proxy has no valid address to publish.
     */
    public static synchronized boolean enableUniversalFromInstance() {
        ProxyConfig inst = getInstance();
        if (!inst.hasValidAddress()) return false;
        ProxyConfig u = universal();
        u.copyConnectionFrom(inst);
        u.setEnabled(true);
        u.save();
        return true;
    }

    /** Turns the universal proxy OFF (settings kept in the file, just disabled). */
    public static synchronized void disableUniversal() {
        ProxyConfig u = universal();
        u.setEnabled(false);
        u.save();
    }

    /**
     * Called after this instance's proxy is saved: while universal is ON, mirrors the settings into it (clearing the address switches it off).
     * Not called from {@link #applyAccountProfile}: an account swap changes only this instance's proxy.
     */
    public static synchronized void syncUniversalFromInstance() {
        ProxyConfig u = universal();
        if (!u.isEnabled()) return;
        u.copyConnectionFrom(getInstance());
        u.setEnabled(u.hasValidAddress());
        u.save();
    }

    /** Copies the connection settings (not {@code enabled}, not the save path) from {@code source}. */
    private void copyConnectionFrom(ProxyConfig source) {
        this.type = source.type;
        this.host = source.host;
        this.port = source.port;
        this.username = source.username;
        this.password = source.password;
        normalize();
    }

    public boolean isUniversal() { return UNIVERSAL_PATH.equals(path); }

    private static ProxyConfig readFrom(Path file) {
        ProxyConfig fallback = new ProxyConfig();
        fallback.path = file;
        if (!Files.exists(file)) return fallback;
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            // Per-key reads, so one malformed value cannot reset every proxy field.
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            ProxyConfig loaded = new ProxyConfig();
            loaded.type = ConfigJson.getEnum(obj, "type", ProxyType.class, ProxyType.SOCKS5);
            loaded.host = ConfigJson.getString(obj, "host", "");
            loaded.port = ConfigJson.getInt(obj, "port", 1080);
            loaded.username = ConfigJson.getString(obj, "username", "");
            loaded.password = ConfigJson.getString(obj, "password", "");
            loaded.enabled = ConfigJson.getBool(obj, "enabled", false);
            loaded.normalize();
            loaded.path = file;
            return loaded;
        } catch (Exception e) {
            // Corrupt config: keep defaults rather than crashing the client.
            return fallback;
        }
    }

    /** Writes the current config to disk. */
    public void save() {
        ConfigJson.write(path, GSON.toJson(this)); // as text: the password stays out of the bug report's event list
        if (!isUniversal()) return;
        synchronized (ProxyConfig.class) {
            try {
                universalMtime = Files.getLastModifiedTime(path).toMillis();
            } catch (IOException ignored) {
                // not written yet: the next look at the file reads it again
            }
        }
    }

    /** Guards against nulls when a hand-edited JSON omits fields. */
    private void normalize() {
        if (type == null) type = ProxyType.SOCKS5;
        if (host == null) host = "";
        if (username == null) username = "";
        if (password == null) password = "";
        if (port < 1 || port > 65535) port = 1080;
    }


    /**
     * Builds a fresh {@link ProxyHandler} for the configured proxy, or
     * {@code null} if no valid host is set. A new instance must be created per
     * connection because Netty handlers are not shareable across channels.
     */
    public ProxyHandler createHandler() {
        if (host == null || host.isBlank()) return null;
        // Resolved locally; this is the proxy server address, not the game server.
        InetSocketAddress proxyAddress = new InetSocketAddress(host, port);
        boolean hasAuth = username != null && !username.isBlank();

        if (type == ProxyType.SOCKS4) {
            return hasAuth
                    ? new Socks4ProxyHandler(proxyAddress, username)
                    : new Socks4ProxyHandler(proxyAddress);
        } else {
            String pass = (password == null) ? "" : password;
            return hasAuth
                    ? new Socks5ProxyHandler(proxyAddress, username, pass)
                    : new Socks5ProxyHandler(proxyAddress);
        }
    }


    /**
     * Parses a "host:port" string (splitting on the last colon so IPv6-ish
     * inputs degrade gracefully) into the host/port fields. A missing or
     * invalid port defaults to 1080.
     */
    public void parseAndSetAddress(String input) {
        if (input == null) return;
        String trimmed = input.trim();
        int colon = trimmed.lastIndexOf(':');
        if (colon < 0) {
            this.host = trimmed;
            this.port = 1080;
            return;
        }
        this.host = trimmed.substring(0, colon).trim();
        String portPart = trimmed.substring(colon + 1).trim();
        try {
            int parsed = Integer.parseInt(portPart);
            this.port = (parsed >= 1 && parsed <= 65535) ? parsed : 1080;
        } catch (NumberFormatException e) {
            this.port = 1080;
        }
    }

    public String getAddressString() { return host == null || host.isBlank() ? "" : host + ":" + port; }

    public boolean hasValidAddress() { return host != null && !host.isBlank() && port >= 1 && port <= 65535; }


    public ProxyType getType() { return type; }

    public void setType(ProxyType type) { this.type = type; }

    public String getHost() { return host; }

    public int getPort() { return port; }

    public String getUsername() { return username; }

    public void setUsername(String username) { this.username = (username == null) ? "" : username; }

    public String getPassword() { return password; }

    public void setPassword(String password) { this.password = (password == null) ? "" : password; }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    /** Applies an account's saved proxy; {@code profile == null} always disables the active proxy. */
    public void applyAccountProfile(AccountProxyProfile profile) {
        if (profile == null) {
            this.enabled = false;
            this.host = "";
            // Also drop the previous account's credentials from disk.
            this.username = "";
            this.password = "";
            save();
            return;
        }
        this.type = profile.getType();
        this.host = profile.getHost();
        this.port = profile.getPort();
        this.username = profile.getUsername();
        this.password = profile.getPassword();
        this.enabled = hasValidAddress();
        save();
    }
}
