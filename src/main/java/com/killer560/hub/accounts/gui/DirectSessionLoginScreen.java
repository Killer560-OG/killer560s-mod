package com.killer560.hub.accounts.gui;

import com.killer560.hub.accounts.AccountApplier;
import com.killer560.hub.accounts.core.AuthException;
import com.killer560.hub.accounts.core.MicrosoftAuthFlow;
import com.killer560.hub.accounts.core.SessionLoginStore;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.killer560.hub.compat.McCompat;

/**
 * A "Direct Connect"-style quick login: paste a Minecraft session/access token straight from
 * another tool and swap the running client to whatever account it belongs to, without adding it
 * to Prism's saved account list. The token itself IS persisted (via {@link SessionLoginStore}, its
 * own small file) so it survives closing and reopening the game, but it does not show up in the main
 * account list like a permanent saved account.
 */
public class DirectSessionLoginScreen extends AccountWindowScreen {

    private static final MicrosoftAuthFlow AUTH_FLOW = new MicrosoftAuthFlow();

    private static final ExecutorService AUTH_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "killer560smod-session-login-auth");
        thread.setDaemon(true);
        return thread;
    });

    /** Where a successful connect closes all the way out to - matches how picking a saved account
     *  from the list also closes the whole account-switcher flow, not just this sub-screen. */
    private final Screen successTarget;
    private ThemedEditBox tokenField;
    private boolean busy;

    /** IGN last resolved for the currently-saved token, to show which account it is
     *  without decoding the token - null/blank until a resolve has actually run. */
    private String resolvedName;
    private boolean resolving;
    private boolean resolveAttempted;

    private static final String EXPLAIN = "Paste a Minecraft session/access token - kept, but not shown as a saved account";
    /** {@link #EXPLAIN} wrapped to the window. */
    private List<String> explain = List.of();

    public DirectSessionLoginScreen(Screen backTarget, Screen successTarget) {
        super("Direct Session Login", backTarget, 0, 0);
        this.successTarget = successTarget;
        // The saved token fills the box, and the name last seen for it shows until it is looked up again.
        typed.put("Session Token", SessionLoginStore.getInstance().getToken());
        this.resolvedName = SessionLoginStore.getInstance().getLastKnownName();
    }

    @Override
    protected void fit() {
        maxW = Math.max(340, font.width(EXPLAIN) + 2 * PAD);
        explain = MenuStyle.wrap(EXPLAIN, Math.min(maxW, this.width - 8) - 2 * PAD, 3);
        maxH = CONTENT_Y + (2 + explain.size()) * LABEL_H + 2 + CONTROL_H + GAP + CONTROL_H + PAD;
    }

    @Override
    protected void build() {
        this.tokenField = box("Session Token", "Session/access token...", 4096, left, top + (1 + explain.size()) * LABEL_H + 2, inner);
        // Credential field: never draw the token itself (screenshots / streams / shoulder-surfing). Paste,
        // clear and the IGN resolve below still work - only the glyphs are replaced.
        this.tokenField.addFormatter((text, offset) -> net.minecraft.util.FormattedCharSequence.forward(
                "*".repeat(text.length()), net.minecraft.network.chat.Style.EMPTY));
        this.tokenField.setResponder(text -> {
            SessionLoginStore store = SessionLoginStore.getInstance();
            if (!text.equals(store.getToken())) {
                // A genuinely different token - the cached IGN no longer applies to it.
                store.setLastKnownName("");
                this.resolvedName = null;
                this.resolveAttempted = false;
            }
            store.setToken(text);
            store.save();
        });
        focus(this.tokenField);

        SettingsButtonWidget connect = primary("Connect", null, right - 80, footer(CONTROL_H), 80, this::onConnect);
        connect.active = !this.busy;
        this.tokenField.pressOnEnter(connect);

        if (!this.resolveAttempted) {
            this.resolveAttempted = true;
            if (!this.tokenField.getValue().isBlank()) {
                resolveIgn(this.tokenField.getValue());
            }
        }
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        ScreenChrome.text(g, MenuStyle.ellipsize(resolvedNameLine(), inner), left, top, MenuStyle.TXT);
        for (int i = 0; i < explain.size(); i++) {
            ScreenChrome.text(g, explain.get(i), left, top + (1 + i) * LABEL_H, MenuStyle.DIM);
        }
    }

    private void onConnect() {
        if (this.busy) {
            return;
        }
        String token = this.tokenField.getValue().trim();
        if (token.isEmpty()) {
            complain("Enter a session token first.");
            return;
        }

        this.busy = true;
        say("Signing in...", MenuStyle.TXT);
        rebuildWidgets();

        CompletableFuture.supplyAsync(() -> {
            try {
                return AccountApplier.ready(AUTH_FLOW.loginWithSessionToken(token));
            } catch (AuthException e) {
                throw new RuntimeException(e);
            }
        }, AUTH_EXECUTOR).whenCompleteAsync((ready, throwable) -> {
            this.busy = false;
            if (throwable != null) {
                Throwable cause = throwable.getCause() != null ? throwable.getCause() : throwable;
                complain("Failed to sign in: " + cause.getMessage());
                rebuildWidgets();
                return;
            }
            SessionLoginStore.getInstance().setLastKnownName(ready.account().name());
            SessionLoginStore.getInstance().save();
            AccountApplier.apply(ready);
            McCompat.setScreen(Minecraft.getInstance(), this.successTarget);
        }, this.screenExecutor);
    }

    /** Resolves and caches the IGN for {@code token} without applying it as the active account -
     *  this is purely to answer "whose session is this". */
    private void resolveIgn(String token) {
        this.resolving = true;

        CompletableFuture.supplyAsync(() -> {
            try {
                return AUTH_FLOW.loginWithSessionToken(token);
            } catch (AuthException e) {
                throw new RuntimeException(e);
            }
        }, AUTH_EXECUTOR).whenCompleteAsync((result, throwable) -> {
            this.resolving = false;
            if (throwable == null) {
                this.resolvedName = result.name();
                SessionLoginStore.getInstance().setLastKnownName(result.name());
                SessionLoginStore.getInstance().save();
            }
        }, this.screenExecutor);
    }

    private String resolvedNameLine() {
        if (this.tokenField != null ? this.tokenField.getValue().isBlank() : SessionLoginStore.getInstance().getToken().isBlank()) {
            return "§7No session token saved.";
        }
        if (this.resolving) {
            return "§7Checking whose session this is...";
        }
        if (this.resolvedName != null && !this.resolvedName.isBlank()) {
            return "Saved session IGN: §e" + this.resolvedName;
        }
        return "§7Couldn't resolve an IGN for this token (may be invalid/expired) - press Connect to retry.";
    }
}
