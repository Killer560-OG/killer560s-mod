package com.killer560.hub.accounts.gui;

import com.killer560.hub.accounts.core.PrismAccount;
import com.killer560.hub.proxy.config.AccountProxyProfile;
import com.killer560.hub.proxy.config.AccountProxyStore;
import com.killer560.hub.proxy.config.ProxyType;
import com.killer560.hub.proxy.gui.ProxyFormScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Per-account proxy assignment, opened from a "Proxy" button on {@link AccountSwitcherScreen}'s account rows. Saves
 * into {@link AccountProxyStore} keyed by this account's uuid; {@link AccountSwitcherScreen#onAccountSelected} applies
 * it after every account swap.
 */
public class AccountProxyConfigScreen extends ProxyFormScreen {

    private final PrismAccount account;

    public AccountProxyConfigScreen(Screen parent, PrismAccount account) {
        super(parent, Component.literal("Proxy for " + account.displayName()));
        this.account = account;
    }

    @Override
    protected Saved saved() {
        AccountProxyProfile p = AccountProxyStore.get(account.uuid());
        if (p == null) {
            p = new AccountProxyProfile();
        }
        return new Saved(p.getType(), p.getHost(), p.getPort(), p.getUsername(), p.getPassword());
    }

    @Override
    protected void save(ProxyType type, String address, String username, String password) {
        AccountProxyProfile profile = new AccountProxyProfile();
        profile.setType(type);
        profile.parseAndSetAddress(address);
        profile.setUsername(username);
        profile.setPassword(password);
        if (profile.hasValidAddress()) {
            AccountProxyStore.set(account.uuid(), profile);
        } else {
            // No address: the same as Remove, rather than saving a profile that could never connect.
            AccountProxyStore.remove(account.uuid());
        }
        onClose();
    }

    @Override
    protected String removeLabel() {
        return "Remove";
    }

    @Override
    protected void remove() {
        AccountProxyStore.remove(account.uuid());
    }

    @Override
    protected String[] notes() {
        return new String[]{"Applied automatically every time you swap to this account."};
    }
}
