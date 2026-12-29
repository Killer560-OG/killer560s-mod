package com.killer560.hub.modlist;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.GuiImages;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.util.ExternalOpen;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The Mods screen, opened from the Themed Main Menu and the pause menu. Left: a live-filter search box and every installed
 * mod by name (no libraries, built-ins or bundled jars: ModList.top), children folded under their parent. Right: the
 * selected mod's icon, name, version, id, authors, description, Configure ({@link ModList#configScreen}) and its links.
 * <p>
 * Nothing is laid out per frame: rows and text are built when the filter changes, the description when the selection does.
 * Icons are read from each jar on Minecraft's IO pool only when their row is drawn, uploaded on the render thread, and
 * released when the screen closes (a late read after that is dropped).
 */
public final class ModsScreen extends WindowScreen {

    private static final int ICON = 16;
    private static final int BIG_ICON = 32;
    private static final int INDENT = 12;
    private static final int FOLD_W = 30;
    private static final int MAX_ICON_BYTES = 2 << 20;

    private record Row(ModList.Entry entry, int depth, FormattedCharSequence name, FormattedCharSequence version,
                       FormattedCharSequence fold) {
    }

    private final Set<String> expanded = new HashSet<>();
    private final GuiImages icons = new GuiImages("modlist/", false);
    private final List<Row> rows = new ArrayList<>();
    private List<FormattedCharSequence> descLines = List.of();
    private int listW;
    private int detailW;
    private String query = "";
    private ModList.Entry selected;
    private SettingsButtonWidget configure;
    private SettingsButtonWidget website;
    private SettingsButtonWidget source;
    private SettingsButtonWidget issues;
    /** The selected mod's name, version, id and authors lines, fitted once per selection. */
    private FormattedCharSequence[] head = new FormattedCharSequence[0];

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return rows.size();
        }

        @Override
        protected String empty() {
            return "No mod matches.";
        }

        @Override
        protected boolean selected(int i) {
            return rows.get(i).entry() == selected;
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            Row r = rows.get(i);
            int ix = x + 4 + r.depth() * INDENT;
            drawIcon(g, r.entry(), ix, y + 3, ICON);
            ScreenChrome.text(g, r.name(), ix + ICON + 4, y + 2, MenuStyle.TXT);
            ScreenChrome.text(g, r.version(), ix + ICON + 4, y + 12, MenuStyle.DIM);
            if (r.fold() != null) {
                ScreenChrome.text(g, r.fold(), x + w - FOLD_W + 2, y + 7, MenuStyle.OR);
            }
        }

        /** Selects the mod; the fold mark, or a second click, opens or closes what is bundled in it. */
        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            Row r = rows.get(i);
            int[] box = rowBox(i);
            if (r.fold() != null && query.isEmpty() && (event.x() >= box[0] + box[2] - FOLD_W || r.entry() == selected)) {
                if (!expanded.remove(r.entry().id)) {
                    expanded.add(r.entry().id);
                }
                rebuildRows();
                refill();
            }
            if (r.entry() != selected) {
                select(r.entry());
            }
            return true;
        }
    };

    private final Page details = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            if (selected == null) {
                return 0;
            }
            drawIcon(g, selected, x, y, BIG_ICON);
            int tx = x + BIG_ICON + PAD;
            ScreenChrome.text(g, head[0], tx, y + 1, MenuStyle.OR);
            ScreenChrome.text(g, head[1], tx, y + 12, MenuStyle.TXT);
            ScreenChrome.text(g, head[2], tx, y + 23, MenuStyle.DIM);
            int ly = y + BIG_ICON + PAD;
            if (head[3] != null) {
                ScreenChrome.text(g, head[3], x, ly, MenuStyle.TXT_SOFT);
                ly += LINE_H;
            }
            for (int i = 0; i < descLines.size(); i++) {
                if (inView(ly + i * 10, 10)) {
                    ScreenChrome.text(g, descLines.get(i), x, ly + i * 10, MenuStyle.TXT);
                }
            }
            return ly + descLines.size() * 10 - y;
        }
    };

    /** Opens the list over {@code parent}. Other modules call this, never the constructor: a class that hands a new
     *  ModsScreen on as a Screen is verified against this class, so it cannot load in a jar without the module. */
    public static void open(Screen parent) {
        McCompat.setScreen(Minecraft.getInstance(), new ModsScreen(parent));
    }

    public ModsScreen(Screen parent) {
        super("Mods", parent, 620, 360);
        for (ModList.Entry e : ModList.top()) {
            if (ModList.OWN_ID.equals(e.id)) {
                selected = e;
            }
        }
    }

    @Override
    protected String headerNote() {
        int n = ModList.count();
        return n + (n == 1 ? " mod" : " mods");
    }

    @Override
    protected void build() {
        listW = Math.max(140, inner * 2 / 5);
        int x = left + listW + PAD;
        detailW = right - x;
        ThemedEditBox search = bareBox("Search", "Search mods", 64, left, top, listW);
        ScreenTip.tip(search, "Filters the list to mods whose name, id or description contains what you type.");
        search.setResponder(s -> {
            query = s.trim().toLowerCase(Locale.ROOT);
            rebuildRows();
            list.reset();
        });
        int by = bottom - CONTROL_H;
        int step = CONTROL_H + GAP;
        // select() places these: Configure over a row of the links the mod has.
        configure = button("Configure", "Opens the selected mod's own settings screen, when it has one.",
                x, by, detailW, this::configureSelected);
        website = button("Website", "Opens the selected mod's website in your browser.", x, by, detailW, () -> link(selected.homepage));
        source = button("Source", "Opens the selected mod's source code page in your browser.", x, by, detailW, () -> link(selected.sources));
        issues = button("Issues", "Opens the selected mod's bug report page in your browser.", x, by, detailW, () -> link(selected.issues));
        rebuildRows();
        list.place(left, top + step, listW, bottom - top - step);
        select(selected);
        focus(search);
    }

    /** The rows for the current filter: a parent with a matching child is shown with that child opened under it. */
    private void rebuildRows() {
        rows.clear();
        for (ModList.Entry e : ModList.top()) {
            addRows(e, 0);
        }
    }

    /** Adds {@code e} (and its open children) when it or a child passes the filter; returns whether anything was added. */
    private boolean addRows(ModList.Entry e, int depth) {
        int at = rows.size();
        rows.add(null); // placeholder, filled in below once the children are known
        boolean childShown = false;
        boolean searching = !query.isEmpty();
        if (searching || expanded.contains(e.id)) {
            for (ModList.Entry c : e.children) {
                childShown |= addRows(c, depth + 1);
            }
        }
        if (!e.matches(query) && !childShown) {
            rows.remove(at);
            return false;
        }
        int textW = listW - 20 - depth * INDENT - ICON - 4 - (e.children.isEmpty() ? 0 : FOLD_W);
        String name = MenuStyle.ellipsize(e.name, textW);
        String version = MenuStyle.ellipsize(e.version, textW);
        FormattedCharSequence fold = e.children.isEmpty() ? null
                : seq((searching || expanded.contains(e.id) ? "▾ " : "▸ ") + e.children.size());
        rows.set(at, new Row(e, depth, seq(name), seq(version), fold));
        return true;
    }

    private static FormattedCharSequence seq(String s) {
        return Component.literal(s).getVisualOrderText();
    }

    private void select(ModList.Entry e) {
        if (selected != e) {
            details.scrollTo(0);
        }
        selected = e;
        boolean has = e != null;
        configure.visible = has;
        configure.active = has && ModList.configurable(e);
        website.visible = has && e.homepage != null;
        source.visible = has && e.sources != null;
        issues.visible = has && e.issues != null;
        SettingsButtonWidget[] links = {website, source, issues};
        int n = 0;
        for (SettingsButtonWidget b : links) {
            n += b.visible ? 1 : 0;
        }
        int x = right - detailW;
        int at = 0;
        for (SettingsButtonWidget b : links) {
            if (b.visible) {
                int from = at * (detailW + GAP) / n;
                b.setX(x + from);
                b.setWidth(++at * (detailW + GAP) / n - GAP - from);
            }
        }
        configure.setY(bottom - CONTROL_H - (n == 0 ? 0 : CONTROL_H + GAP));
        details.place(x, top, detailW, configure.getY() - GAP - top);
        if (!has) {
            descLines = List.of();
            head = new FormattedCharSequence[0];
            return;
        }
        int w = detailW - PAGE_PAD;
        int tw = w - BIG_ICON - PAD;
        head = new FormattedCharSequence[]{seq(MenuStyle.ellipsize(e.name, tw)),
                seq(MenuStyle.ellipsize(e.version, tw)), seq(MenuStyle.ellipsize(e.id, tw)),
                e.authors.isEmpty() ? null : seq(MenuStyle.ellipsize("By " + e.authors, w))};
        StringBuilder text = new StringBuilder(e.description.isEmpty() ? "No description." : e.description);
        if (!e.children.isEmpty()) {
            text.append("\n\nIncludes ").append(e.children.size()).append(e.children.size() == 1 ? " mod." : " mods.");
        }
        descLines = this.font.split(Component.literal(text.toString()), w);
    }

    private void configureSelected() {
        if (selected == null) {
            return;
        }
        Screen s = ModList.configScreen(selected, this);
        if (s != null) {
            McCompat.setScreen(Minecraft.getInstance(), s);
        }
    }

    private static void link(String url) {
        if (url != null && (url.startsWith("https://") || url.startsWith("http://"))) {
            ExternalOpen.uri(url);
        }
    }

    /** The icon of {@code e} once loaded, else null; asks for it on the first call. */
    private GuiImages.Image icon(ModList.Entry e) {
        String path = e.iconPath();
        return path == null ? null : icons.get(e.id, () -> {
            Path p = e.container.findPath(path).orElse(null);
            return p != null && Files.size(p) <= MAX_ICON_BYTES ? NativeImage.read(new ByteArrayInputStream(Files.readAllBytes(p))) : null;
        });
    }

    private void drawIcon(GuiGraphicsExtractor g, ModList.Entry e, int x, int y, int size) {
        GuiImages.Image i = icon(e);
        if (i != null) {
            GuiImages.draw(g, i, x, y, size, size);
            return;
        }
        g.fill(x, y, x + size, y + size, MenuStyle.OR_DARK);
        String letter = e.name.isEmpty() ? "?" : e.name.substring(0, 1).toUpperCase(Locale.ROOT);
        ScreenChrome.centered(g, letter, x + size / 2, y + (size - 8) / 2, MenuStyle.TXT);
    }

    @Override
    public void removed() {
        icons.close();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return parent != null && parent.isPauseScreen();
    }
}
