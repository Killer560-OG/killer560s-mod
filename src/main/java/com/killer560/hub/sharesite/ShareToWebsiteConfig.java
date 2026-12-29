package com.killer560.hub.sharesite;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Share To Website's settings (sharesite-1119, killer560 2026-11-19: ON by default, offered in the first-launch tour):
 * the switch, and the accounts whose stats the relay still has to delete ({@code pendingDelete}, {@code deleteFor}): added when
 * it was turned off, taken out once the relay confirmed. A profile someone else made never changes either (ProfileManager's
 * import-locked fields).
 */
public final class ShareToWebsiteConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-sharesite.json");
    private static final BoolFields<ShareToWebsiteConfig> FIELDS = new BoolFields<ShareToWebsiteConfig>()
            .add("enabled", true, c -> c.enabled, (c, v) -> c.enabled = v)
            // A file from before deleteFor names no account: the one signed in now takes the delete.
            .add("pendingDelete", false, c -> !c.deleteFor.isEmpty(), (c, v) -> { if (v) c.deleteFor.add(SharedRecords.accountId()); })
            .add("noticeShown", false, c -> c.noticeShown, (c, v) -> c.noticeShown = v);

    private static ShareToWebsiteConfig instance;

    private boolean enabled = true;
    /** Accounts turned off here that the relay has not confirmed deleted; only an account's own token can delete its stats. */
    final Set<String> deleteFor = ConcurrentHashMap.newKeySet();
    /** The intro's Share To Website scene was shown and answered: until then nothing is sent, whatever the switch says. */
    private boolean noticeShown;

    private ShareToWebsiteConfig() {
    }

    public static synchronized ShareToWebsiteConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Also run by a profile apply: one that turns sharing off asks the relay to delete, like the switch does. */
    public static void load() {
        boolean turnedOff;
        synchronized (ShareToWebsiteConfig.class) {
            boolean wasOn = instance != null && instance.enabled;
            ShareToWebsiteConfig cfg = new ShareToWebsiteConfig();
            JsonObject obj = ConfigJson.read(CONFIG_PATH);
            FIELDS.load(cfg, obj);
            JsonArray accounts = ConfigJson.getArray(obj, "deleteFor");
            if (accounts != null) {
                cfg.deleteFor.clear();
                accounts.forEach(a -> { if (a.isJsonPrimitive()) cfg.deleteFor.add(a.getAsString()); });
            }
            instance = cfg;
            turnedOff = wasOn && !cfg.enabled;
        }
        // Outside this class's lock: ShareToWebsite takes its own lock first and this one inside it.
        if (turnedOff) {
            ShareToWebsite.setEnabled(false);
        }
    }

    public synchronized void save() {
        JsonObject obj = new JsonObject();
        FIELDS.save(this, obj);
        if (!deleteFor.isEmpty()) {
            JsonArray accounts = new JsonArray();
            deleteFor.forEach(accounts::add);
            obj.add("deleteFor", accounts);
        }
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Use {@link ShareToWebsite#setEnabled}, which also handles the delete. */
    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isNoticeShown() {
        return noticeShown;
    }

    void setNoticeShown(boolean noticeShown) {
        this.noticeShown = noticeShown;
    }

    /** The signed-in account's own delete is still owed. */
    public boolean isPendingDelete() {
        return deleteFor.contains(SharedRecords.accountId());
    }
}
