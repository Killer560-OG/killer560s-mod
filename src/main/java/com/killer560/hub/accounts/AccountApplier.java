package com.killer560.hub.accounts;

import com.killer560.hub.accounts.core.AuthResult;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.services.ProfileResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;

import java.lang.reflect.Field;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Reflectively swaps the running Minecraft instance's identity to a freshly authenticated
 * account, without restarting the client. Minecraft.user / .profileFuture / .profileKeyPairManager
 * are all `private final` - there's no public API for this, so this is inherently fragile across
 * game updates and is the one place in this mod that reaches past normal encapsulation.
 */
public final class AccountApplier {

    private AccountApplier() {
    }

    /** A signed-in account with what Mojang answered for it; {@code api} is null when its service could not be made. */
    public record Ready(AuthResult account, UserApiService api, UserApiService.UserProperties properties) {
    }

    /**
     * Asks Mojang for the account's service and properties, on the sign-in's own thread: the title screen waits for the
     * properties the moment it opens, so asked during the swap they held the game still for two round trips.
     */
    public static Ready ready(AuthResult account) {
        UserApiService api = null;
        try {
            api = com.killer560.hub.compat.McCompat.createUserApiService(Minecraft.getInstance(), account.minecraftAccessToken());
            return new Ready(account, api, api.fetchProperties());
        } catch (Exception e) {
            return new Ready(account, api, UserApiService.OFFLINE_PROPERTIES);
        }
    }

    /** Client thread. */
    public static void apply(Ready ready) {
        AuthResult result = ready.account();
        Minecraft minecraft = Minecraft.getInstance();
        User newUser = new User(
                result.name(),
                result.uuid(),
                result.minecraftAccessToken(),
                Optional.ofNullable(result.xuid()),
                Optional.empty()
        );

        setFinalField(minecraft, "user", newUser);
        setFinalField(minecraft, "profileFuture",
                CompletableFuture.completedFuture(new ProfileResult(new GameProfile(result.uuid(), result.name()))));

        // The chat-signing key pair must be fetched with the new account's token. A key manager built on
        // Minecraft's existing userApiService carries the LAUNCH account's access token, so every swapped-to account
        // would get the launch account's Mojang certificate: a key Mojang signed for a different UUID. The relay
        // rejects exactly that ("that public key was not issued by Mojang for that UUID"), which breaks Mod Chat on
        // every account but the launch one, and Hypixel's secure chat sees the same mismatch.
        // So: a fresh UserApiService for this token (the same construction Minecraft's own constructor does), and the
        // key manager, the user-properties future and the field itself all follow it.
        // Without a service there is no chat key for this account: Mod Chat says "Minecraft never issued this account a
        // chat key", which is true, instead of signing in with the previous account's key.
        ProfileKeyPairManager keys = ProfileKeyPairManager.EMPTY_KEY_MANAGER;
        if (ready.api() != null) {
            setFinalField(minecraft, "userApiService", ready.api());
            setFinalField(minecraft, "userPropertiesFuture", CompletableFuture.completedFuture(ready.properties()));
            // gameDirectory, like Minecraft's constructor: the manager adds "profilekeys/<uuid>.json" itself.
            keys = ProfileKeyPairManager.create(ready.api(), newUser, minecraft.gameDirectory.toPath());
        }
        setFinalField(minecraft, "profileKeyPairManager", keys);
        // A relay token issued to the previous account must never be reused for this one.
        com.killer560.hub.relay.RelayClient.forgetToken();
        // ...nor its supporter status or what was shared for it (else the swap pushes the new account's empty
        // cosmetics as the old one and clears its entry).
        com.killer560.hub.supporters.SupportersAutoShare.accountChanged();
        // Run history, best friends, Croesus run memory... are per account in the shared store: follow the switch.
        com.killer560.hub.shared.SharedRecords.accountChanged();
    }

    private static void setFinalField(Object target, String name, Object value) {
        try {
            Field field = Minecraft.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to apply account swap (field '" + name
                    + "' not found - Minecraft's internals may have changed in this version)", e);
        }
    }
}
