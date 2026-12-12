package com.killer560.hub.proxy.gui;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.proxy.config.ProxyConfig;
import com.killer560.hub.proxy.config.ProxyType;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Proxy editor, opened from the Swap Accounts screen's "Set Universal Proxy" button. While the universal proxy is ON,
 * saving also republishes it (see {@link ProxyConfig#syncUniversalFromInstance()}).
 */
public class ProxyConfigScreen extends ProxyFormScreen {

    private final ProxyConfig target;
    /** Editing the instance proxy while the universal proxy is ON (Apply republishes it); read when the notes are. */
    private boolean universalOn;

    public ProxyConfigScreen(Screen parent) { this(parent, ProxyConfig.getInstance()); }

    /** @param target the per-instance proxy ({@link ProxyConfig#getInstance()}) or the shared universal one. */
    public ProxyConfigScreen(Screen parent, ProxyConfig target) {
        super(parent, Component.literal("Universal Proxy"));
        this.target = target;
    }

    @Override
    protected Saved saved() {
        return new Saved(target.getType(), target.getHost(), target.getPort(), target.getUsername(), target.getPassword());
    }

    @Override
    protected void save(ProxyType type, String address, String username, String password) {
        target.setType(type);
        target.parseAndSetAddress(address);
        target.setUsername(username);
        target.setPassword(password);
        // Instance proxy: enable only when there is actually somewhere to connect. The universal proxy has its own
        // on/off toggle in the account switcher, so Apply only turns it off if the address was cleared.
        if (target.isUniversal()) {
            if (!target.hasValidAddress()) {
                target.setEnabled(false);
            }
        } else {
            target.setEnabled(target.hasValidAddress());
        }
        target.save();
        syncUniversal();
        onClose();
    }

    @Override
    protected String removeLabel() { return "Reset"; }

    @Override
    protected void remove() {
        target.parseAndSetAddress("");
        target.setUsername("");
        target.setPassword("");
        target.setEnabled(false);
        target.save();
        syncUniversal();
    }

    /** While Universal is ON, saving the instance proxy also republishes it to the shared file (clearing it turns universal off). */
    private void syncUniversal() {
        if (!target.isUniversal()) {
            ProxyConfig.syncUniversalFromInstance();
        }
    }

    /** The warning, and what Apply reaches (left out when editing the shared file directly). */
    @Override
    protected String[] notes() {
        universalOn = !target.isUniversal() && ProxyConfig.isUniversalActive();
        String warning = "Do NOT use free proxies.";
        if (target.isUniversal()) {
            return new String[]{warning};
        }
        return new String[]{warning, universalOn ? "Universal is ON - Apply also updates every instance."
                : "Universal is OFF - only this instance uses this proxy."};
    }

    @Override
    protected int noteColor(int i) {
        return i == 1 && universalOn ? MenuStyle.OR : MenuStyle.DIM;
    }
}
