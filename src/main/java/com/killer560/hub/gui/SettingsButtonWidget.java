package com.killer560.hub.gui;

import com.killer560.hub.killswitch.KillSwitch;
import com.killer560.hub.killswitch.Switch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/** The mod's settings button: a drop-in for vanilla {@link net.minecraft.client.gui.components.Button} with the same
 *  builder shape ({@code builder(Component, OnPress).bounds(x, y, w, h).build()}), drawn in the menu theme because
 *  vanilla's 9-slice texture cannot be recolored. Its border is dimmer than {@link MenuRowWidget}'s headers so the
 *  headers lead. Right-click does nothing unless the call site opts in with {@code .secondaryPress(...)} (the
 *  cycling buttons step back with it). */
public final class SettingsButtonWidget extends AbstractWidget implements MenuAnim.Animated {

    private static final int BORDER = 0xFF663D1A;
    private static final int BORDER_HOVER = 0xFFCC6600;
    private static final int BG = 0xFF1A1A1A;
    private static final int BG_HOVER = 0xFF262626;
    private static final int TEXT = 0xFFFFFFFF;
    /** The {@link Builder#primary()} style: an amber-filled box with a full-amber border, for a screen's one main
     *  action (the Auto Routes node editor's Go To) so it reads first among plain buttons. */
    private static final int PRIMARY_BORDER = 0xFFCC6600;
    private static final int PRIMARY_BORDER_HOVER = 0xFFFFA040;
    private static final int PRIMARY_BG = 0xFF4A2A08;
    private static final int PRIMARY_BG_HOVER = 0xFF63380B;
    /** The {@link Builder#danger(boolean)} style: a red box for a destructive action waiting on its confirming click
     *  (a Reset button turns red while it asks to confirm). */
    private static final int DANGER_BORDER = 0xFFCC2222;
    private static final int DANGER_BORDER_HOVER = 0xFFFF4444;
    private static final int DANGER_BG = 0xFF5A1010;
    private static final int DANGER_BG_HOVER = 0xFF741616;

    public interface OnPress {
        void onPress(SettingsButtonWidget button);
    }

    private final OnPress onPress;
    /** The setting this row shows, while the block list blocks any. */
    private final Switch shown;
    private final OnPress onSecondaryPress;
    /** Built through {@link #cycling}: a setting that steps through values (a right-click handler alone is not one). */
    private final boolean cycling;
    private final boolean primary;
    private boolean danger;
    /**
     * A chip that is either chosen or not (the sim's filter chips, a nav entry): null for an ordinary button. In a themed
     * screen a chosen one is drawn lit in the accent with bright text, an unchosen one recessed with dim text, so which
     * are on reads at a glance.
     */
    private Boolean toggled;
    /** A cycling pill drawn alone across the whole widget, no label (a column of a grid row); the label stays in the
     *  message for tooltips, search and tests. */
    private final boolean compact;
    /** Drawn dimmed (the setting is kept but does nothing now); still clickable. */
    private final boolean dim;
    /** Its animation in the mod menu (hover, switch, press, value); handed to its rebuilt copy by ModScreen. */
    private final MenuAnim.RowAnim anim = new MenuAnim.RowAnim();

    @Override
    public MenuAnim.RowAnim anim() {
        return anim;
    }

    @Override
    public String animKey() {
        Parts p = parts();
        return "B|" + p.look() + "|" + p.label();
    }

    private SettingsButtonWidget(Component message, OnPress onPress, OnPress onSecondaryPress, boolean cycling,
            boolean primary, boolean danger, Boolean toggled, boolean compact, boolean dim, Switch shown, int x, int y, int width, int height) {
        super(x, y, width, height, message);
        this.shown = shown;
        this.compact = compact;
        this.dim = dim;
        this.onPress = onPress;
        this.onSecondaryPress = onSecondaryPress;
        this.cycling = cycling;
        this.primary = primary;
        this.danger = danger;
        this.toggled = toggled;
    }

    private Runnable after;
    /** On a card's switch row: its module, whose switched-off handlers a press brings back; null on any other row. */
    String module;
    /** Built with {@link #back}. */
    private boolean headerBack;

    /** Runs {@code r} after every click that changes this setting (a tab rebuild, for rows that hang on it). */
    public void after(Runnable r) {
        this.after = r;
    }

    /** The on/off setting behind this row, or null when it is not one (or nothing is blocked). */
    public Switch shownSwitch() {
        return isSwitch() ? shown : null;
    }

    /** Why the block list keeps this row off, or null. */
    public String blockedReason() {
        return shown == null || !isSwitch() ? null : KillSwitch.reason(shown);
    }

    private void fire(OnPress action) {
        String blocked = blockedReason();
        if (blocked != null) {
            KillSwitch.show(blocked);
            return;
        }
        action.onPress(this);
        if (module != null) {
            com.killer560.hub.util.FeatureGuard.switched(module);
        }
        if (after != null) {
            after.run();
        }
    }

    /** For a {@link Builder#toggle} chip: whether it is chosen; null for an ordinary button. Read by the testkit. */
    public Boolean toggleState() {
        return toggled;
    }

    /** Re-chooses a {@link Builder#toggle} chip in place (a segmented selector). */
    public void setToggle(boolean on) {
        this.toggled = on;
    }

    /** Built with {@link Builder#compact()} (read by the testkit). */
    public boolean isCompact() {
        return compact;
    }

    /** Built with {@link Builder#dim(boolean)} on (read by the testkit). */
    public boolean isDim() {
        return dim;
    }

    /** Whether this is drawn red ({@link Builder#danger(boolean)}; read by the testkit). */
    public boolean isDanger() {
        return danger;
    }

    /** Red or not from now on: a button that asks before it acts is red while it asks. */
    public void setDanger(boolean on) {
        this.danger = on;
    }

    public static Builder builder(Component message, OnPress onPress) {
        return new Builder(message, onPress);
    }

    /** One step of a {@link #cycling} button: {@code dir} is +1 for a left click and -1 for a right click. */
    public interface OnStep {
        void onStep(SettingsButtonWidget button, int dir);
    }

    /** A destructive button: the first press turns it red and asks "Sure?" for 3 s; a second in that time runs {@code action}. */
    public static Builder confirming(String label, Runnable action) {
        Component plain = Component.literal(label);
        return builder(plain, btn -> {
            boolean go = btn.asking != null && System.currentTimeMillis() < btn.askingUntil;
            btn.ask(plain, !go);
            if (go) {
                action.run();
            }
        });
    }

    /** What a {@link #confirming} button is called while it asks, and until when it asks. */
    private Component asking;
    private long askingUntil;

    private void ask(Component label, boolean on) {
        asking = on ? label : null;
        askingUntil = System.currentTimeMillis() + 3000L;
        danger = on;
        setMessage(on ? Component.literal("Sure? " + label.getString()) : label);
    }

    /** Back: the left end of a window's header bar ({@link ScreenChrome#header}), drawn as part of the bar. It has a hover
     *  text; a screen whose Back does more than close gives its own. */
    public static SettingsButtonWidget back(int panelX, int panelY, Runnable press) {
        SettingsButtonWidget b = builder(Component.literal("Back"), w -> press.run())
                .bounds(panelX + 4, panelY + 4, ScreenChrome.BACK_W, ScreenChrome.HEADER_H).build();
        b.headerBack = true;
        return ScreenTip.tip(b, "Goes back to where you were. Esc closes this window too.");
    }

    /**
     * A button that steps through a setting's values: left click forward, right click back, both wrapping.
     * Every cycling setting is built through this, so
     * {@link #isCycling()} names them all (the testkit's 806 walks the menu by it).
     */
    public static Builder cycling(Component message, OnStep onStep) {
        Builder b = new Builder(message, w -> onStep.onStep(w, 1)).secondaryPress(w -> onStep.onStep(w, -1));
        b.cycling = true;
        return b;
    }

    /** A cycling button over an enum setting: each click steps it, saves, and redraws the label from {@code text}. */
    public static <E extends Enum<E>> Builder cycleEnum(java.util.function.Supplier<Component> text,
            java.util.function.Supplier<E> get, java.util.function.Consumer<E> set, Runnable save) {
        return cycling(text.get(), (btn, dir) -> {
            set.accept(step(get.get(), dir));
            save.run();
            btn.setMessage(text.get());
        });
    }

    /** The constant {@code dir} steps away from {@code current} in declaration order, wrapping at both ends. */
    public static <E extends Enum<E>> E step(E current, int dir) {
        E[] all = current.getDeclaringClass().getEnumConstants();
        return all[Math.floorMod(current.ordinal() + dir, all.length)];
    }

    /** {@code index} moved by {@code dir} in a list of {@code size}, wrapping at both ends. */
    public static int step(int index, int dir, int size) {
        return Math.floorMod(index + dir, size);
    }

    /**
     * A value on the grid {@code min, min + step, ...} up to {@code max}, moved one grid step by {@code dir} and wrapped
     * at both ends (past the top goes to {@code min}, below {@code min} to the top grid value). An off-grid value snaps
     * to the nearest grid point first.
     */
    public static double step(double value, double step, double min, double max, int dir) {
        int count = (int) Math.floor((max - min) / step + 1e-6) + 1;
        int idx = (int) Math.round((value - min) / step);
        idx = Math.floorMod(Math.max(0, Math.min(count - 1, idx)) + dir, count);
        return Math.round((min + idx * step) * 1e6) / 1e6;
    }

    /** True for a button that steps through values (built with {@link #cycling}). A plain button with a right-click
     *  handler of its own (Door Keys' color rows: right click sets Auto) is not one. Read by the testkit. */
    public boolean isCycling() {
        return cycling;
    }

    public static final class Builder {
        private final Component message;
        private final OnPress onPress;
        private final Switch shown;
        private final List<Switch> read = KillSwitch.rowReads();
        private OnPress onSecondaryPress;
        private boolean cycling;
        private boolean primary;
        private boolean danger;
        private Boolean toggled;
        private boolean compact;
        private boolean dim;
        private int x;
        private int y;
        private int width = 150;
        private int height = 20;

        private Builder(Component message, OnPress onPress) {
            this.message = message;
            this.onPress = onPress;
            this.shown = KillSwitch.rowSwitch();
        }

        public Builder bounds(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            return this;
        }

        /** Right-click handler - used by cycling/toggle buttons to step backward instead of forward.
         *  Left unset (the default) for ordinary buttons, so right-click on them stays a no-op. */
        public Builder secondaryPress(OnPress onSecondaryPress) {
            this.onSecondaryPress = onSecondaryPress;
            return this;
        }

        /** Draws this as the screen's primary action (amber fill and border) instead of the plain dark box. */
        public Builder primary() {
            this.primary = true;
            return this;
        }

        /** Draws this red when {@code on}: a destructive action asking for its confirming click (a two-click button
         *  passes its armed state straight in). Wins over {@link #primary()}. */
        public Builder danger(boolean on) {
            this.danger = on;
            return this;
        }

        /** Draws this as a chip that is chosen ({@code on}) or not: lit in the accent, or recessed and dim. */
        public Builder toggle(boolean on) {
            this.toggled = on;
            return this;
        }

        /** In the menu, draws only the value pill across the whole widget (no label, no row band): a grid column. */
        public Builder compact() {
            this.compact = true;
            return this;
        }

        /** Draws the value dimmed when {@code on} (kept but not in effect now); it stays clickable. */
        public Builder dim(boolean on) {
            this.dim = on;
            return this;
        }

        public SettingsButtonWidget build() {
            SettingsButtonWidget w = new SettingsButtonWidget(message, onPress, onSecondaryPress, cycling, primary, danger, toggled, compact, dim, shown,
                    x, y, width, height);
            KillSwitch.built(w, read);
            return w;
        }
    }

    /** How the mod menu draws this button, read from its message and flags. */
    public enum Look {
        /** "Label: ON" / "Label: OFF" - a label and a switch. */
        SWITCH,
        /** A {@link #cycling} button - a label and its value in a pill with step arrows. */
        PILL,
        /** "Label: value" on a plain button (a key bind, a status) - a label and a value chip. */
        CHIP,
        /** A {@code CollapsibleSection} header ("▶ Title" / "▼ Title"). */
        HEADER,
        /** Anything else - a raised orange-ringed button. */
        ACTION
    }

    private static final java.util.regex.Pattern SWITCH_TEXT =
            java.util.regex.Pattern.compile("^(.+?):\\s*(ON|OFF)(?:\\s+(.*))?$");

    /** The parts of a message as the menu draws them: label, value (ON/OFF or the cycling value) and a trailing note. */
    public record Parts(Look look, String label, String value, String note, boolean on, boolean dimLabel) {
    }

    private String partsFor;
    /** {@link #partsFor} without its color codes. */
    private String plain;
    private Parts parts;
    /** The message object {@link #parts} was last read from: the same object needs no {@code getString} (which builds a
     *  new String every call - several per row per frame in the menu). Messages are replaced with
     *  {@code setMessage}, never edited in place, anywhere in the mod. */
    private Component partsMsg;
    private boolean partsCycling;

    /** This button's message read the way the menu draws it. Cached per message (object, then text). */
    public Parts parts() {
        Component msg = getMessage();
        boolean cycling = isCycling();
        if (parts != null && msg == partsMsg && cycling == partsCycling) {
            return parts;
        }
        String raw = msg.getString();
        partsMsg = msg;
        if (parts != null && raw.equals(partsFor) && cycling == partsCycling) {
            return parts;
        }
        partsFor = raw;
        plain = net.minecraft.ChatFormatting.stripFormatting(raw);
        partsCycling = cycling;
        parts = parse(raw, cycling);
        return parts;
    }

    /** True when the menu draws this as an on/off switch. */
    public boolean isSwitch() {
        return parts().look() == Look.SWITCH;
    }

    /** For a switch: whether it reads ON. */
    public boolean isOn() {
        Parts p = parts();
        return p.look() == Look.SWITCH && p.on();
    }

    static Parts parse(String raw, boolean cycling) {
        String plain = net.minecraft.ChatFormatting.stripFormatting(raw);
        if (plain == null) {
            plain = raw;
        }
        plain = plain.trim();
        boolean dim = raw.startsWith("§7") || raw.startsWith("§8");
        if (plain.length() > 1 && (plain.charAt(0) == '▶' || plain.charAt(0) == '▼')) {
            return new Parts(Look.HEADER, plain.substring(1).trim(), plain.charAt(0) == '▼' ? "open" : "closed", "",
                    plain.charAt(0) == '▼', false);
        }
        java.util.regex.Matcher m = SWITCH_TEXT.matcher(plain);
        if (m.matches()) {
            String note = m.group(3) == null ? "" : m.group(3).trim();
            return new Parts(Look.SWITCH, m.group(1).trim(), m.group(2), note, "ON".equals(m.group(2)), dim);
        }
        int colon = plain.indexOf(':');
        boolean split = colon > 0 && colon < plain.length() - 1;
        if (cycling) {
            return split ? new Parts(Look.PILL, plain.substring(0, colon).trim(), plain.substring(colon + 1).trim(), "", false, dim)
                    : new Parts(Look.PILL, "", plain, "", false, dim);
        }
        if (split) {
            // The value keeps its own color codes (a key bind's §b, a status's §a/§c).
            int rawColon = raw.indexOf(':');
            String value = rawColon >= 0 ? raw.substring(rawColon + 1).trim() : plain.substring(colon + 1).trim();
            return new Parts(Look.CHIP, plain.substring(0, colon).trim(), value, "", false, dim);
        }
        return new Parts(Look.ACTION, plain, "", "", false, dim);
    }

    /** Whether a widget is being drawn inside the mod menu right now, where it takes the menu's row look. Elsewhere (the
     *  title screen, the AR editor, every other screen that uses this button) it keeps its plain box. */
    static boolean inMenu() {
        if (ModScreen.drawingClosed) {
            return true;
        }
        var screen = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
        return screen instanceof ModScreen || screen instanceof MenuThemedScreen t && t.rowLook();
    }

    /** Whether the open screen is one of the mod's screens drawn in the menu theme ({@link MenuThemedScreen}). There the
     *  button keeps its full label (no row look) but draws as the menu's raised, themed button. */
    static boolean inThemedScreen() {
        return com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance()) instanceof MenuThemedScreen;
    }

    /** The button on one of the mod's own windows: the menu's raised button, its switch for an on/off setting. */
    private void renderThemed(GuiGraphicsExtractor graphics) {
        MenuStyle.use();
        anim.hover.set(isHovered && active ? 1f : 0f);
        if (headerBack) {
            renderBack(graphics);
        } else if (toggled != null && !danger) {
            renderToggle(graphics, com.killer560.hub.hud.GuiRects.begin(graphics), getX(), getY(), getWidth(), getHeight(),
                    isHovered && active);
        } else if (!danger && parts().look() == Look.SWITCH && parts().note().isEmpty()) {
            renderSwitch(graphics);
        } else {
            renderAction(graphics, !danger && !primary);
        }
    }

    private final ButtonText text = new ButtonText();

    /** The raised button with its text in the middle, in the menu and on every window; there {@code setting} gives what it
     *  is called and what it is set to their own colors. */
    private void renderAction(GuiGraphicsExtractor graphics, boolean setting) {
        int x0 = getX();
        int y0 = getY();
        int w = getWidth();
        int h = getHeight();
        float hv = anim.hover.get();
        float pr = anim.press.get();
        com.killer560.hub.hud.GuiRects r = com.killer560.hub.hud.GuiRects.begin(graphics);
        if (danger) {
            MenuStyle.dangerButton(r, x0 + 1, y0 + 1, w - 2, h - 2, isHovered && active);
        } else {
            MenuStyle.raisedButton(r, x0 + 1, y0 + 1, w - 2, h - 2, hv, primary ? 1f : pr);
        }
        r.submit();
        parts();
        Integer swatch = swatchColour();
        text.fit(danger ? plain : partsFor, w - 8, setting || swatch != null, swatch != null);
        text.draw(graphics, x0 + (w - text.width()) / 2, y0 + (h - 8) / 2,
                faded(!active ? MenuStyle.DIM2 : MenuStyle.ease(MenuStyle.TXT, MenuStyle.TXT_HOVER, hv)),
                faded(swatch != null ? 0xFF000000 | swatch : !active ? MenuStyle.DIM2 : danger ? 0xFFFFD0D0
                        : MenuStyle.ease(MenuStyle.OR, MenuStyle.OR_HOVER, primary ? 1f : Math.max(hv, pr))),
                MenuStyle.TEXT_SHADOW);
    }

    /** An on/off setting on a window: the raised button with the label at its left and the menu's switch at its right. */
    private void renderSwitch(GuiGraphicsExtractor graphics) {
        Parts p = parts();
        int x0 = getX();
        int y0 = getY();
        int w = getWidth();
        int h = getHeight();
        float hv = anim.hover.get();
        float on = p.on() ? 1f : 0f;
        anim.on.set(on);
        anim.onColour.set(on);
        com.killer560.hub.hud.GuiRects r = com.killer560.hub.hud.GuiRects.begin(graphics);
        MenuStyle.raisedButton(r, x0 + 1, y0 + 1, w - 2, h - 2, hv, anim.press.get());
        MenuStyle.toggle(r, x0 + w - 5 - MenuStyle.SWITCH_W, y0 + (h - MenuStyle.SWITCH_H) / 2, anim.on.get(),
                anim.onColour.get(), hv);
        r.submit();
        text.fit(p.label(), w - MenuStyle.SWITCH_W - 16, false, false);
        text.draw(graphics, x0 + 6, y0 + (h - 8) / 2, 0,
                faded(!active ? MenuStyle.DIM2 : MenuStyle.ease(MenuStyle.TXT, MenuStyle.TXT_HOVER, hv)),
                MenuStyle.TEXT_SHADOW);
    }

    /** The header bar's Back: a chevron and the word on the bar itself, a groove after them, lit under the mouse. */
    private void renderBack(GuiGraphicsExtractor graphics) {
        int x0 = getX();
        int y0 = getY();
        int x1 = x0 + getWidth();
        int y1 = y0 + getHeight();
        float lit = Math.max(anim.hover.get(), anim.press.get());
        com.killer560.hub.hud.GuiRects r = com.killer560.hub.hud.GuiRects.begin(graphics);
        if (lit > 0f) {
            int a = Math.round(0xFF * lit);
            r.gradient(x0 + 1, y0 + 2, x1 - 1, y1 - 2, MenuStyle.alpha(MenuStyle.BTN_HOVER_TOP, a),
                    MenuStyle.alpha(MenuStyle.BTN_HOVER_BOTTOM, a));
        }
        r.fill(x1 - 1, y0 + 1, x1, y1 - 1, MenuStyle.BLACK);
        r.fill(x1, y0 + 2, x1 + 1, y1 - 2, MenuStyle.HILITE);
        r.submit();
        var font = Minecraft.getInstance().font;
        int color = faded(MenuStyle.ease(MenuStyle.OR, MenuStyle.OR_HOVER, lit));
        int y = y0 + (getHeight() - 8) / 2;
        graphics.text(font, "‹", x0 + 8, y, color, MenuStyle.TEXT_SHADOW);
        graphics.text(font, "Back", x0 + 16, y, color, MenuStyle.TEXT_SHADOW);
    }

    /** The color this button's text has now, for one that shows an icon instead. */
    public int inkColor() {
        boolean over = isHovered && active;
        if (!active) {
            return faded(MenuStyle.DIM2);
        }
        if (toggled == null) {
            return faded(over ? MenuStyle.OR_HOVER : MenuStyle.OR);
        }
        return faded(toggled ? MenuStyle.luminance(MenuStyle.OR) > 0.55f ? 0xFF1A120A : 0xFFFFFFFF
                : over ? MenuStyle.TXT_HOVER : MenuStyle.DIM);
    }

    /**
     * A toggle chip: the Filters panel's chip look ({@code SimRoomFilterScreen.Chip}) - the value pill lit in the accent
     * with dark-or-white text when chosen, recessed with dim text when not (hover brightens it).
     */
    private void renderToggle(GuiGraphicsExtractor graphics, com.killer560.hub.hud.GuiRects r, int x0, int y0, int w, int h,
            boolean hover) {
        boolean on = toggled && active;
        MenuStyle.pill(r, x0, y0, w, h, on, hover);
        if (on) {
            MenuStyle.glow(r, x0, y0, w, h, MenuStyle.OR, hover ? 0x40 : 0x28);
        }
        r.submit();
        parts();
        text.fit(plain, w - 8, false, false);
        text.draw(graphics, x0 + (w - text.width()) / 2, y0 + (h - 8) / 2, 0, inkColor(), MenuStyle.TEXT_SHADOW && !on);
    }

    /** A left click, as the menu's card and search switches send it: the same {@code onPress} a real click runs. */
    public void press() {
        if (active && visible && onPress != null) {
            anim.pressed();
            anim.valueDir = 1;
            fire(onPress);
        }
    }

    /** Where the switch / pill sits inside this row, in screen units: {x, y, w, h}. */
    public int[] controlBounds() {
        Parts p = parts();
        int h = getHeight();
        int right = getX() + getWidth() - 4;
        return switch (p.look()) {
            case SWITCH -> new int[]{right - MenuStyle.SWITCH_W, getY() + (h - MenuStyle.SWITCH_H) / 2,
                    MenuStyle.SWITCH_W, MenuStyle.SWITCH_H};
            case PILL, CHIP -> {
                if (compact) {
                    yield new int[]{getX(), getY() + 2, getWidth(), h - 4};
                }
                int w = pillWidth(p);
                yield new int[]{right - w, getY() + 3, w, h - 6};
            }
            default -> new int[]{getX(), getY(), getWidth(), h};
        };
    }

    private int pillWidth(Parts p) {
        var font = Minecraft.getInstance().font;
        int labelMin = p.label().isEmpty() ? 0 : Math.min(font.width(p.label()), 40) + 12;
        int max = Math.max(24, getWidth() - 8 - labelMin);
        int want = font.width(p.value()) + (p.look() == Look.PILL ? 22 : 10);
        return p.label().isEmpty() ? getWidth() - 8 : Math.min(max, Math.max(30, want));
    }

    private String boldFor;
    private Component bold;

    /** {@code label} in bold, the same Component while the label is the same, so its visual order (an ICU Bidi) is
     *  computed once, not every frame (MutableComponent keeps it per language). */
    private Component boldLabel(String label) {
        if (bold == null || !label.equals(boldFor)) {
            boldFor = label;
            bold = Component.literal(label).withStyle(net.minecraft.ChatFormatting.BOLD);
        }
        return bold;
    }

    private void renderMenu(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        Parts p = parts();
        int x0 = getX();
        int y0 = getY();
        int w = getWidth();
        int h = getHeight();
        var font = Minecraft.getInstance().font;
        boolean hover = isHovered && active;
        // Eased in the menu (gui/MenuAnim): hover shades, a press flash, the switch's knob and color.
        anim.hover.set(hover ? 1f : 0f);
        float hv = anim.hover.get();
        float pr = anim.press.get();
        int textY = y0 + (h - 8) / 2;
        if (danger || primary || p.look() == Look.ACTION) {
            renderAction(graphics, false);
            return;
        }
        com.killer560.hub.hud.GuiRects r = com.killer560.hub.hud.GuiRects.begin(graphics);
        if (p.look() == Look.HEADER) {
            boolean red = partsFor.contains("§c"); // the message text parts() just read
            MenuStyle.sectionBand(r, x0, y0 + 1, w, h - 2, red);
            float band = Math.max(hv, pr);
            if (band > 0f) {
                r.fill(x0, y0 + 2, x0 + w, y0 + h - 1, MenuStyle.alpha(MenuStyle.TXT, Math.round(0x10 * band)));
            }
            r.submit();
            int color = red ? MenuStyle.RED_TITLE : MenuStyle.ease(MenuStyle.OR, MenuStyle.OR_HOVER, hv);
            graphics.text(font, p.on() ? "▼" : "▶", x0 + 5, textY, faded(color), MenuStyle.TEXT_SHADOW);
            graphics.text(font, boldLabel(p.label()), x0 + 16, textY, faded(color), MenuStyle.TEXT_SHADOW);
            return;
        }
        // A setting row: faint hover band and a separator under it, label left, control right. A press washes the row
        // in the accent for a moment.
        int[] c = controlBounds();
        if (compact) {
            if (pr > 0f) {
                r.fill(c[0], c[1], c[0] + c[2], c[1] + c[3], MenuStyle.alpha(MenuStyle.OR, Math.round(0x22 * pr)));
            }
        } else {
            if (hv > 0f) {
                r.fill(x0, y0, x0 + w, y0 + h - 1, MenuStyle.alpha(MenuStyle.TXT, Math.round(0x0E * hv)));
            }
            if (pr > 0f) {
                r.fill(x0, y0, x0 + w, y0 + h - 1, MenuStyle.alpha(MenuStyle.OR, Math.round(0x22 * pr)));
            }
            MenuStyle.separator(r, x0, x0 + w, y0 + h - 2);
        }
        switch (p.look()) {
            case SWITCH -> {
                float on = p.on() ? 1f : 0f;
                anim.on.set(on);
                anim.onColour.set(on);
                MenuStyle.toggle(r, c[0], c[1], anim.on.get(), anim.onColour.get(), hv);
            }
            case PILL -> MenuStyle.pill(r, c[0], c[1], c[2], c[3], false, dim ? hv * 0.5f : hv);
            default -> {
                r.outline(c[0], c[1], c[2], c[3], MenuStyle.ease(MenuStyle.BLACK, MenuStyle.OR2, hv));
                r.fill(c[0] + 1, c[1] + 1, c[0] + c[2] - 1, c[1] + c[3] - 1, MenuStyle.PILL_BG);
                r.fill(c[0] + 1, c[1] + 1, c[0] + c[2] - 1, c[1] + 2, MenuStyle.shadow(0xC0));
            }
        }
        r.submit();
        int labelColor = !active ? MenuStyle.DIM2 : (p.dimLabel() ? MenuStyle.DIM
                : MenuStyle.ease(MenuStyle.TXT, MenuStyle.TXT_HOVER, hv));
        int labelMax = c[0] - x0 - 10;
        String label = p.label();
        if (compact) {
            // no label: the grid row's name and its column heads say what this is
        } else if (!p.note().isEmpty() && font.width(label + " " + p.note()) <= labelMax) {
            graphics.text(font, label, x0 + 4, textY, faded(labelColor), MenuStyle.TEXT_SHADOW);
            graphics.text(font, p.note(), x0 + 4 + font.width(label) + 4, textY, faded(MenuStyle.DIM2), MenuStyle.TEXT_SHADOW);
        } else {
            graphics.text(font, MenuStyle.ellipsize(label, labelMax), x0 + 4, textY, faded(labelColor), MenuStyle.TEXT_SHADOW);
        }
        int vy = c[1] + (c[3] - 8) / 2;
        if (p.look() == Look.PILL) {
            // The arrow on the half the mouse is over lights up: that half is what a click steps (pillStep).
            int half = hover ? pillHalf(mouseX, c) : 0;
            int arrow = dim ? MenuStyle.DIM2 : MenuStyle.ease(MenuStyle.DIM2, MenuStyle.OR, hv);
            graphics.text(font, "‹", c[0] + 3, vy, faded(half < 0 ? MenuStyle.OR_HOVER : arrow), false);
            graphics.text(font, "›", c[0] + c[2] - 3 - font.width("›"), vy,
                    faded(half > 0 ? MenuStyle.OR_HOVER : arrow), false);
            // A new value fades in, sliding a few units in from the side it was stepped toward.
            anim.value(p.value());
            float in = anim.valueIn.get();
            String v = MenuStyle.ellipsize(p.value(), c[2] - 18);
            int slide = in < 1f && MenuAnim.mode() == MenuAnim.Mode.SMOOTH ? Math.round((1f - in) * 4f) * anim.valueDir : 0;
            float prevFade = MenuAnim.pushFade(0.2f + 0.8f * in);
            try {
                graphics.text(font, v, c[0] + (c[2] - font.width(v)) / 2 + slide, vy,
                        faded(dim ? MenuStyle.ease(MenuStyle.DIM2, MenuStyle.DIM, hv)
                                : MenuStyle.ease(MenuStyle.OR, MenuStyle.OR_HOVER, hv)), MenuStyle.TEXT_SHADOW);
            } finally {
                MenuAnim.popFade(prevFade);
            }
        } else if (p.look() == Look.CHIP) {
            Integer swatch = swatchColour();
            if (swatch != null) {
                // A color setting ("Color: ■" from ColorSwatch): the chip shows the color itself.
                com.killer560.hub.hud.GuiRects sw = com.killer560.hub.hud.GuiRects.begin(graphics);
                sw.fill(c[0] + 3, c[1] + 3, c[0] + c[2] - 3, c[1] + c[3] - 3, 0xFF000000 | swatch);
                sw.outline(c[0] + 2, c[1] + 2, c[2] - 4, c[3] - 4, MenuStyle.BLACK);
                sw.submit();
                return;
            }
            boolean gold = p.value().startsWith("§6") && ThemeAccent.themed() != null;
            String v = MenuStyle.ellipsize(gold ? p.value().substring(2) : p.value(), c[2] - 8);
            int plainW = font.width(v);
            graphics.text(font, MenuStyle.LIGHT ? MenuStyle.lightReadable(v) : v, c[0] + (c[2] - plainW) / 2, vy,
                    faded(gold ? MenuStyle.OR : MenuStyle.TXT_SOFT), MenuStyle.TEXT_SHADOW);
        }
    }

    /** The RGB of a {@code ColorSwatch} label's "■", or null when this is not a color setting. */
    private Integer swatchColour() {
        for (net.minecraft.network.chat.Component part : getMessage().getSiblings()) {
            if ("■".equals(part.getString()) && part.getStyle().getColor() != null) {
                return part.getStyle().getColor().getValue();
            }
        }
        return null;
    }

    /** When set, decides each frame whether this row can be pressed (grayed out when not). */
    private java.util.function.BooleanSupplier activeWhen;

    /** Grays this row out whenever {@code when} says false, checked every frame; returns this. */
    public SettingsButtonWidget activeWhen(java.util.function.BooleanSupplier when) {
        this.activeWhen = when;
        if (when != null) {
            this.active = when.getAsBoolean();
        }
        return this;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (activeWhen != null) {
            active = activeWhen.getAsBoolean();
        }
        if (asking != null && System.currentTimeMillis() >= askingUntil) {
            ask(asking, false);
        }
        if (inMenu() && !headerBack && !(toggled != null && inThemedScreen())) {
            renderMenu(graphics, mouseX, mouseY);
            return;
        }
        if (inThemedScreen()) {
            renderThemed(graphics);
            return;
        }
        int x0 = getX();
        int y0 = getY();
        int bg = primary ? ThemeAccent.fill(isHovered ? PRIMARY_BG_HOVER : PRIMARY_BG) : (isHovered ? BG_HOVER : BG);
        int border = primary ? (isHovered ? ThemeAccent.light(PRIMARY_BORDER_HOVER) : ThemeAccent.accent(PRIMARY_BORDER))
                : (isHovered ? ThemeAccent.accent(BORDER_HOVER) : ThemeAccent.dim(BORDER));
        if (danger) {
            bg = isHovered ? DANGER_BG_HOVER : DANGER_BG;
            border = isHovered ? DANGER_BORDER_HOVER : DANGER_BORDER;
        }
        graphics.fill(x0, y0, x0 + getWidth(), y0 + getHeight(), faded(bg));
        graphics.outline(x0, y0, getWidth(), getHeight(), faded(border));
        graphics.centeredText(Minecraft.getInstance().font, getMessage(), x0 + getWidth() / 2,
                y0 + (getHeight() - 8) / 2, faded(TEXT));
    }

    /**
     * This color at the widget's current opacity.
     *
     * <p>Every color here was a hardcoded {@code 0xFF......}, so the widget drew fully opaque no matter what
     * {@link #setAlpha} had been told. That is why the Dungeon Sim button did not fade in with the rest of the
     * title screen.
     *
     * <p>Checked against the mapped 26.1.2 jar rather than assumed, because the first look was misleading:
     * {@code TitleScreen} contains no {@code setAlpha} call at all. It calls {@code Screen.fadeWidgets(float)},
     * and THAT walks {@code children()} calling {@code AbstractWidget.setAlpha} on every one. Our button is in
     * that list and was being handed the right number every frame - it just threw it away.
     *
     * <p>Fixed here rather than on the menu, because it is true of the button everywhere it is used - anything
     * that fades a screen holding one had the same problem.
     */
    private int faded(int argb) {
        float a = Math.max(0f, Math.min(1f, this.alpha));
        if (a >= 1f) {
            return argb;
        }
        int base = (argb >>> 24) & 0xFF;
        return (Math.round(base * a) << 24) | (argb & 0x00FFFFFF);
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (onPress != null) {
            anim.pressed();
            anim.valueDir = 1;
            fire(onPress);
        }
    }

    /** Vanilla's own {@code mouseClicked} only ever calls {@code onClick} above for the left button
     *  (button 0), so left-click behavior here is completely untouched - this only adds a right-click
     *  (button 1) path, and only when a {@code secondaryPress} was actually set, so a plain button with
     *  no cycling behavior can never have right-click do anything. The right click plays the same click sound
     *  vanilla's left click does ({@code AbstractWidget.mouseClicked} -> {@code playDownSound}, javap 26.1.2 and 26.2). */
    /** -1 when {@code mouseX} is on the pill's left half (the ‹ side), +1 on its right half, 0 off the pill. */
    private static int pillHalf(double mouseX, int[] c) {
        if (mouseX < c[0] || mouseX >= c[0] + c[2]) {
            return 0;
        }
        return mouseX < c[0] + c[2] / 2.0 ? -1 : 1;
    }

    /**
     * In the mod menu a cycling row steps only from its value pill: a left click on the left
     * half (‹) goes back, on the right half (›) forward, and a right click anywhere on the pill goes back. A click on
     * the label does nothing, so a stray click on a row no longer changes it. Everywhere else (the plain box, no
     * arrows) left click forward and right click back on the whole button, as before.
     */
    private boolean pillClick(MouseButtonEvent event) {
        int button = com.killer560.hub.compat.McInput.button(event);
        return onSecondaryPress != null && active && visible && inMenu() && parts().look() == Look.PILL
                && (button == 0 || button == 1) && isMouseOver(event.x(), event.y());
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (pillClick(event)) {
            int half = pillHalf(event.x(), controlBounds());
            if (half == 0) {
                return false;
            }
            playDownSound(Minecraft.getInstance().getSoundManager());
            boolean back = com.killer560.hub.compat.McInput.button(event) == 1 || half < 0;
            anim.pressed();
            anim.valueDir = back ? -1 : 1;
            fire(back ? onSecondaryPress : onPress);
            return true;
        }
        if (onSecondaryPress != null && active && visible && com.killer560.hub.compat.McInput.button(event) == 1
                && isMouseOver(event.x(), event.y())) {
            playDownSound(Minecraft.getInstance().getSoundManager());
            anim.pressed();
            anim.valueDir = -1;
            fire(onSecondaryPress);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, getMessage());
    }
}
