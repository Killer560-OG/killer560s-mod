package com.killer560.hub.gui;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.util.Keys;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * The mod's text box: an {@link EditBox} where what is typed saves itself (there are no Set buttons).
 *
 * <p>Nothing commits until the call site says how. {@link #applies(Runnable)}: a harmless value, applied after a short
 * typing pause and on finishing (Enter, clicking away, a tab change, closing the screen).
 * {@link #appliesOnFinish(Runnable)}: only on finishing, for anything a half-typed value would harm (numbers, URLs,
 * names that get registered or renamed). {@link #enterRunsResponder()}: a box whose responder already saves.
 * {@link #onEnter(Runnable)} / {@link #pressOnEnter}: an action (add, create, join) that only Enter or its button runs.
 * A search box's live filter, chat and sign screens are never wired, so Enter there does what it always did.
 *
 * <p>A commit flashes the box's edge green. Enter is read as the stored GLFW code through {@link McInput#key}.
 */
public class CommitEditBox extends EditBox {

    /** How long the green edge stays after a commit. */
    private static final long FLASH_MS = 700L;
    private static final int FLASH = 0xFF55DD55;
    /** How long typing must pause before an {@link #applies} box applies itself. */
    private static final long PAUSE_MS = 600L;

    /** Commits made, mod-wide (read by testkit 1101-ui-textbox-enter). */
    private static int commits;
    /** The auto-applying box typed in whose value is not applied yet, and the screen it was typed in. */
    private static CommitEditBox pending;
    private static Screen pendingScreen;
    /** The box whose commit is running. */
    private static CommitEditBox committing;

    private boolean auto;
    private boolean onPause;
    /** When the last edit was made; 0 = apply on the next tick. */
    private long editedAt;

    private Consumer<String> responder;
    private Runnable onEnter;
    private long flashUntil;

    public CommitEditBox(Font font, int x, int y, int w, int h, Component narration) {
        super(font, x, y, w, h, narration);
    }

    @Override
    public void setResponder(Consumer<String> responder) {
        this.responder = responder;
        super.setResponder(responder);
    }

    /** The one hook per client: pause and click-away applies, and whatever is left when its screen closes. */
    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("CommitEditBox.tick", client -> tick()));
        ScreenEvents.BEFORE_INIT.register((client, screen, w, h) -> {
            ScreenEvents.remove(screen).register(s -> finishPending());
            ScreenMouseEvents.afterMouseClick(screen).register((s, event, handled) -> {
                if (pending != null && !pending.isOver(event.x(), event.y())) {
                    pending.editedAt = 0;
                }
                return handled;
            });
        });
    }

    /** Applies {@code action} after a typing pause and on finishing. */
    public CommitEditBox applies(Runnable action) {
        appliesOnFinish(action);
        onPause = true;
        return this;
    }

    /** Applies {@code action} only on finishing: Enter, clicking away, a tab change, closing the screen. */
    public CommitEditBox appliesOnFinish(Runnable action) {
        onEnter(action);
        auto = true;
        return this;
    }

    /** Enter runs {@code action}. Replaces any earlier commit action. */
    public CommitEditBox onEnter(Runnable action) {
        this.onEnter = action;
        this.auto = false;
        this.onPause = false;
        return this;
    }

    /** Whether a typed value of this box is still waiting to be applied. */
    public boolean isPending() {
        return pending == this;
    }

    /** Applies a typed value that is still waiting, now. */
    public static void finishPending() {
        if (pending != null) {
            pending.commit();
        }
    }

    /** Drops a waiting value unapplied (a Cancel button). */
    public static void discardPending() {
        pending = null;
    }

    /** Runs {@code rebuild} unless the cursor is in another text box, which a rebuild would take away. */
    public static void rebuildWhenIdle(Runnable rebuild) {
        GuiEventListener focused = McCompat.screen(Minecraft.getInstance());
        while (focused instanceof ContainerEventHandler container) {
            focused = container.getFocused();
        }
        if (!(focused instanceof EditBox box && box.isFocused()) || focused == committing) {
            rebuild.run();
        }
    }

    private static void tick() {
        CommitEditBox box = pending;
        if (box != null && (box.editedAt == 0 || box.onPause && System.currentTimeMillis() - box.editedAt >= PAUSE_MS
                || McCompat.screen(Minecraft.getInstance()) != pendingScreen)) {
            box.commit();
        }
    }

    private boolean isOver(double x, double y) {
        int[] b = drawnBox();
        return x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3];
    }

    /** Notes a value the player just typed, deleted or pasted. */
    private void edited(String before) {
        if (!auto || before.equals(getValue())) {
            return;
        }
        if (pending != this) {
            finishPending();
        }
        pending = this;
        pendingScreen = McCompat.screen(Minecraft.getInstance());
        editedAt = System.currentTimeMillis();
    }

    @Override
    public void setFocused(boolean focused) {
        if (!focused && pending == this && isFocused()) {
            editedAt = 0; // next tick, not now: a focus change can arrive in the middle of a rebuild
        }
        super.setFocused(focused);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        String before = getValue();
        boolean handled = super.charTyped(event);
        edited(before);
        return handled;
    }

    /** Enter presses {@code button}, the action button beside the box. */
    public CommitEditBox pressOnEnter(SettingsButtonWidget button) {
        return onEnter(button::press);
    }

    /** Enter presses a vanilla {@code button}, the commit button beside the box. */
    public CommitEditBox pressOnEnter(AbstractButton button) {
        return onEnter(() -> {
            if (button.active && button.visible) {
                button.onPress(lastEnter);
            }
        });
    }

    private KeyEvent lastEnter;

    /** Enter runs the box's own responder on its current value: for a box that saves as it is typed in. Call after
     *  {@link #setResponder}. */
    public CommitEditBox enterRunsResponder() {
        return onEnter(this::runResponder);
    }

    /** Runs the box's responder on its current value (nothing when it has none). */
    public void runResponder() {
        if (responder != null) {
            responder.accept(getValue());
        }
    }

    /** True once a commit action is set. */
    public boolean commits() {
        return onEnter != null;
    }

    /** Runs the commit action as Enter does. False when the box has none. */
    public boolean commit() {
        if (onEnter == null) {
            return false;
        }
        if (pending == this) {
            pending = null;
        }
        commits++;
        flashUntil = System.currentTimeMillis() + FLASH_MS;
        CommitEditBox outer = committing;
        committing = this;
        onEnter.run();
        committing = outer;
        return true;
    }

    /** Called by a commit action that refused the value: no green edge. */
    public void rejected() {
        flashUntil = 0;
    }

    /** Commits made so far, mod-wide. */
    public static int commitCount() {
        return commits;
    }

    /** Enter leaves the screen still holding this box as its focus, so a click must take the cursor back itself. */
    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        setFocused(true);
        super.onClick(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (onEnter != null && isActive() && isFocused()) {
            int key = McInput.key(event);
            if (key == Keys.ENTER || key == Keys.KP_ENTER) {
                lastEnter = event;
                commit();
                setFocused(false);
                return true;
            }
        }
        String before = getValue();
        boolean handled = super.keyPressed(event);
        edited(before);
        return handled;
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
        if (isVisible() && System.currentTimeMillis() < flashUntil) {
            int[] b = drawnBox();
            GuiRects r = GuiRects.begin(g);
            r.outline(b[0] - 1, b[1] - 1, b[2] + 2, b[3] + 2, FLASH);
            r.submit();
        }
    }

    /** {x, y, w, h} of the box as drawn ({@link ThemedEditBox} draws a larger well around its text line). */
    public int[] drawnBox() {
        return new int[]{getX(), getY(), getWidth(), getHeight()};
    }
    /** Makes the drawn box {@code w} wide, keeping its left edge. */
    public void setDrawnWidth(int w) {
        setWidth(w);
    }
}
