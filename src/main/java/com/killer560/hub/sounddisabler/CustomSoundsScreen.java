package com.killer560.hub.sounddisabler;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Custom Sounds: every registered sound event plus every id that played this session and has no event (Hypixel's own), a
 * live search, and per row a 0..200% slider, a Mute button and a Preview button. Only the rows drawn are laid out (about
 * 1,700 ids; the list is built once when the screen opens). Changed sounds go in {@link SoundDisablerConfig}; the rest
 * never are.
 */
public final class CustomSoundsScreen extends WindowScreen {

    /** One listed sound: its id, the shown text and the search text ({@code .}, {@code _} and {@code :} read as spaces). */
    private record Row(Identifier id, String shown, String key) {
    }

    private static final int MUTE_W = 44;
    private static final int PLAY_W = 18;

    private final List<Row> all = new ArrayList<>();
    private List<Row> shown = new ArrayList<>();
    /** The row whose slider is held, and that slider's left end. */
    private int dragRow = -1;
    private int dragX;
    private boolean changedOnly;
    private ThemedEditBox search;
    /** Shorter in a narrow window, where the sounds' names need the room. */
    private int sliderW;

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return shown.size();
        }

        @Override
        protected String empty() {
            return "No sounds match.";
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            Identifier id = shown.get(i).id();
            int play = x + w - 2 - PLAY_W;
            int mute = play - 2 - MUTE_W;
            boolean muted = muted(id);
            add(SettingsButtonWidget.builder(Component.literal(muted ? "Muted" : "Mute"), b -> {
                SoundDisablerConfig cfg = SoundDisablerConfig.getInstance();
                cfg.setSound(id, !muted(id), percent(id));
                cfg.save();
                rebuildWidgets();
            }).toggle(muted), "Turns this one sound off, or on again. Its slider keeps its place.", mute, y, MUTE_W);
            button(">", "Plays this sound once, as loud as its slider is set.", play, y, PLAY_W,
                    () -> SoundDisabler.preview(id, percent(id)));
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            Row r = shown.get(i);
            boolean muted = muted(r.id());
            int pct = percent(r.id());
            int sx = sliderX(x, w);
            ScreenChrome.text(g, MenuStyle.ellipsize(r.shown(), sx - x - 12), x + 6, y + 7,
                    muted ? MenuStyle.RED : MenuStyle.TXT);
            ScreenChrome.progress(g, sx, y + 11, sliderW, 6, pct / (double) SoundDisablerConfig.MAX_PERCENT,
                    muted ? MenuStyle.DIM2 : MenuStyle.OR);
            g.fill(sx + sliderW / 2, y + 9, sx + sliderW / 2 + 1, y + 19, MenuStyle.DIM);
            String label = pct + "%";
            ScreenChrome.text(g, label, sx + sliderW - font.width(label), y + 2, MenuStyle.TXT_SOFT);
            if (hover) {
                hovered = r.id().toString();
            }
        }
    };
    /** The id under the mouse, for the footer; set by the rows as they draw. */
    private String hovered;

    public CustomSoundsScreen(Screen parent) {
        super("Custom Sounds", parent, 400, 332);
        TreeSet<Identifier> ids = new TreeSet<>(BuiltInRegistries.SOUND_EVENT.keySet());
        ids.addAll(SoundDisabler.unregisteredSeen());
        ids.addAll(SoundDisablerConfig.getInstance().changedIds());
        for (Identifier id : ids) {
            String text = "minecraft".equals(id.getNamespace()) ? id.getPath() : id.toString();
            all.add(new Row(id, text, normalize(text)));
        }
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[._:/]+", " ").strip();
    }

    @Override
    protected String backTip() {
        return "Closes the sound list and goes back. Changes are already saved.";
    }

    @Override
    protected void build() {
        int y = top;
        sliderW = inner < 360 ? 56 : 96;
        search = bareBox("Search sounds", "search sounds, e.g. note block or villager", 64, left, y, inner);
        search.setResponder(text -> {
            refilter();
            list.reset();
        });
        ScreenTip.tip(search, "Filters the sound list to names that contain what you type.");
        y += CONTROL_H + GAP;
        int half = (inner - GAP) / 2;
        onOff("Changed only", changedOnly, "ON: lists only the sounds you have muted or changed. OFF: lists every sound.",
                left, y, half, () -> {
                    changedOnly = !changedOnly;
                    list.scrollTo(0);
                    rebuildWidgets();
                });
        add(SettingsButtonWidget.confirming("Reset all", () -> {
            SoundDisablerConfig cfg = SoundDisablerConfig.getInstance();
            cfg.clearSounds();
            cfg.save();
            rebuildWidgets();
        }), "Puts every sound back to normal. Click once, then again within a few seconds to confirm.",
                left + half + GAP, y, inner - half - GAP);
        refilter();
        y += CONTROL_H + GAP;
        footer(8);
        list.place(left, y, inner, bottom - y);
        focus(search);
    }


    /** Rebuilds {@link #shown} from the search text and Changed only; the list is short enough to scan on a keystroke. */
    private void refilter() {
        String q = normalize(search.getValue());
        SoundDisablerConfig cfg = SoundDisablerConfig.getInstance();
        List<Row> out = new ArrayList<>();
        for (Row r : all) {
            if ((q.isEmpty() || r.key().contains(q)) && (!changedOnly || cfg.sound(r.id()) != null)) {
                out.add(r);
            }
        }
        shown = out;
    }

    /** The rows currently listed, for the testkit. */
    public List<Identifier> listedIds() {
        List<Identifier> out = new ArrayList<>(shown.size());
        for (Row r : shown) {
            out.add(r.id());
        }
        return out;
    }

    private static boolean muted(Identifier id) {
        SoundDisablerConfig.Setting s = SoundDisablerConfig.getInstance().sound(id);
        return s != null && s.muted();
    }

    private static int percent(Identifier id) {
        SoundDisablerConfig.Setting s = SoundDisablerConfig.getInstance().sound(id);
        return s == null ? 100 : s.percent();
    }

    /** The slider's left end in a row: before its two buttons. */
    private int sliderX(int x, int w) {
        return x + w - 2 - PLAY_W - 2 - MUTE_W - GAP - sliderW;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {

        SoundDisablerConfig cfg = SoundDisablerConfig.getInstance();
        say(hovered != null ? hovered : shown.size() + " of " + all.size() + " sounds, " + cfg.soundCount()
                + " changed" + (cfg.isEnabled() ? "" : " (Sound Disabler is OFF)"), MenuStyle.DIM);
        hovered = null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int i = McInput.button(event) == 0 ? list.rowAt(event.x(), event.y()) : -1;
        if (i >= 0) {
            int[] row = list.rowBox(i);
            dragX = sliderX(row[0], row[2]);
            if (event.x() >= dragX && event.x() < dragX + sliderW) {
                dragRow = i;
                setPercent(event.x());
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void setPercent(double x) {
        Identifier id = shown.get(dragRow).id();
        double t = Math.max(0, Math.min(1, (x - dragX) / sliderW));
        int step = SoundDisablerConfig.STEP_PERCENT;
        SoundDisablerConfig.getInstance().setSound(id, muted(id), (int) Math.round(t * SoundDisablerConfig.MAX_PERCENT / step) * step);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (dragRow >= 0 && dragRow < shown.size()) {
            setPercent(event.x());
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragRow >= 0) {
            dragRow = -1;
            SoundDisablerConfig.getInstance().save();
            if (changedOnly) {
                rebuildWidgets();
            }
            return true;
        }
        return super.mouseReleased(event);
    }
}
