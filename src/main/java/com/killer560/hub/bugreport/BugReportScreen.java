package com.killer560.hub.bugreport;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.DragScrollbar;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * /bugreport's screen: a Title box, a multi-line Description box, and Save / Save and Post. Save writes the zip as
 * /bugreport always did; Save and Post also sends it through the relay to the Discord's bug report forum
 * ({@link BugReportPost}). The status line shows each step and the result (the post's link or why it was not posted);
 * chat says the same.
 */
public final class BugReportScreen extends WindowScreen {

    static final int TITLE_MAX = 100;
    static final int DESCRIPTION_MAX = 3000;
    private static final int TITLE_MIN_FOR_POST = 4;
    private static final int BUTTON_W = 96;
    /** The one line under the description (tested by 1122-ui-bugreport-menu). */
    static final String PRIVACY_LINE = "Friends, chat, logins and other players' names are left out.";

    private String descText = "";
    private String state = "";
    private int stateColor;
    private boolean busy;
    private int descY;
    private int descH;
    private int lineY;
    private MultiLineEditBox desc;
    private final DragScrollbar bar = new DragScrollbar();
    private List<String> privacy = List.of();
    private String counter = "";
    private ThemedEditBox titleBox;
    private SettingsButtonWidget save;
    private SettingsButtonWidget post;

    public BugReportScreen(Screen parent) {
        super("Bug Report", parent, 470, 340);
    }

    /** Starts with {@code title} in the Title box (/bugreport &lt;text&gt;). */
    public BugReportScreen title(String title) {
        typed.put("Title", title == null ? "" : title.strip());
        return this;
    }

    @Override
    protected void build() {
        titleBox = box("Title", "What is wrong, in a few words", TITLE_MAX, left, top, inner);
        ScreenTip.tip(titleBox, "A short name for the problem. It becomes the post's title in the Discord. Enter moves to the "
                + "description.");

        int foot = footer(CONTROL_H);
        privacy = MenuStyle.wrap(PRIVACY_LINE, inner - this.font.width(counter(DESCRIPTION_MAX)) - PAD, 2);
        lineY = bottom - 8 - LABEL_H * privacy.size();
        descY = top + LABEL_H + CONTROL_H + GAP;
        label("Description", left, descY);
        descY += LABEL_H;
        descH = Math.max(30, lineY - GAP - descY);
        desc = MultiLineEditBox.builder().setX(left + 2).setY(descY + 2)
                .setPlaceholder(Component.literal("What happened, what you expected, and the steps to make it happen again. "
                        + "Add as much as you can."))
                .setTextColor(MenuStyle.TXT).setCursorColor(MenuStyle.OR).setTextShadow(MenuStyle.TEXT_SHADOW)
                .setShowBackground(false)
                .build(this.font, inner - 3 - DragScrollbar.W, descH - 4, Component.literal("Description"));
        desc.setCharacterLimit(DESCRIPTION_MAX);
        desc.setValue(descText);
        desc.setValueListener(v -> {
            descText = v;
            counter = counter(v.length());
        });
        counter = counter(descText.length());
        addWidget(desc); // drawn by draw(), without vanilla's counter and scrollbar
        titleBox.onEnter(() -> setFocused(desc));

        BugReportConfig cfg = BugReportConfig.getInstance();
        int w = Math.min(BUTTON_W, (inner - 2 * GAP) / 3);
        onOff("Event Log", cfg.isRecordEvents(), "Keeps the last hour of what the mod and the game did (positions, clicks "
                + "sent, server corrections, settings changed, lag) in memory only, so a report made after a run can show it. "
                + "Leaves your PC only when you send a report. Off: nothing is recorded and the memory (8 MB) is freed.",
                left, foot, w, () -> {
                    cfg.setRecordEvents(!cfg.isRecordEvents());
                    cfg.save();
                    rebuildWidgets();
                });
        save = button("Save", "Saves the zip in your bug-reports folder and opens it, so you can drag it into Discord yourself.",
                right - 2 * w - GAP, foot, w, () -> start(false));
        post = primary("Save and Post", "Saves the zip, then posts it with your title and description in the Discord's bug "
                + "report forum under your Minecraft name.", right - w, foot, w, () -> start(true));
        if (BugReportFeature.running()) { // a send started earlier (screen closed meanwhile) is still going
            busy = true;
            setStatus(BugReportFeature.statusNow(), MenuStyle.DIM);
        }
        save.active = post.active = !busy;
        McInput.textInputWhileOpen(this);
        if (titleBox.getValue().isEmpty()) {
            focus(titleBox);
        } else {
            setFocused(desc);
        }
    }

    private static String counter(int typed) {
        return typed + "/" + DESCRIPTION_MAX;
    }

    private void start(boolean andPost) {
        if (busy) {
            return;
        }
        String title = titleBox.getValue();
        if (andPost && title.strip().length() < TITLE_MIN_FOR_POST) {
            setStatus("Type a title (at least " + TITLE_MIN_FOR_POST + " characters) to post it.", ScreenChrome.bad());
            setFocused(titleBox);
            return;
        }
        busy = true;
        save.active = post.active = false;
        BugReportFeature.save(title, descText, andPost, (text, done, ok) -> {
            setStatus(text, done ? (ok ? ScreenChrome.good() : ScreenChrome.bad()) : MenuStyle.DIM);
            if (done) {
                busy = false;
                save.active = post.active = true;
            }
        });
    }

    private void setStatus(String text, int color) {
        state = text;
        stateColor = color;
    }

    /** What the status line says now, for the testkit. */
    public String status() {
        return state;
    }

    public boolean busy() {
        return busy;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (busy) { // follows a send this screen did not start (reopened while one runs); a plain read per frame
            state = BugReportFeature.statusNow();
            if (!BugReportFeature.running()) {
                busy = false;
                save.active = post.active = true;
            }
        }
        ScreenChrome.well(g, left, descY, inner, descH);
        g.enableScissor(left, descY + 1, desc.getRight(), descY + descH - 1);
        desc.extractRenderState(g, mouseX, mouseY, 0f);
        g.disableScissor();
        // Drawn only: its thumb is where vanilla's own takes the drag.
        bar.draw(g, 0, right - 1, descY + 1, descH - 2, (int) desc.scrollAmount(), desc.maxScrollAmount() + desc.getHeight(),
                desc.getHeight());
        ScreenChrome.text(g, counter, right - this.font.width(counter), lineY, MenuStyle.DIM);
        for (int i = 0; i < privacy.size(); i++) {
            ScreenChrome.text(g, privacy.get(i), left, lineY + i * LABEL_H, MenuStyle.DIM);
        }
        if (!state.isEmpty()) {
            ScreenChrome.text(g, MenuStyle.ellipsize(state, inner), left, bottom - 8, stateColor);
        }
    }
}
