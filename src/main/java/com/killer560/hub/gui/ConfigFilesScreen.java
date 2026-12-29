package com.killer560.hub.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;

/** The config files of a cheat feature: a click uses one, and a new, empty one is named under the list. */
public abstract class ConfigFilesScreen extends WindowScreen {

    private static final int MAX_ROWS = 10;
    private static final int DELETE_W = 50;

    private final String themeId;
    /** "AP3 route config": what the hover texts call a file. */
    private final String what;
    private List<String> names = List.of();
    private String folder = "";
    private ThemedEditBox nameBox;

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return names.size();
        }

        @Override
        protected String empty() {
            return "";
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            String name = names.get(i);
            boolean active = name.equalsIgnoreCase(active());
            int nameW = w - 4 - (canDelete() ? DELETE_W + GAP : 0);
            add(SettingsButtonWidget.builder(Component.literal(name), b -> {
                if (!active) {
                    use(name);
                    say("Using " + name, ScreenChrome.good());
                    rebuildWidgets();
                }
            }).toggle(active), active ? "The " + what + " in use now."
                    : "Click to use this " + what + " instead of the one in use.", x + 2, y, nameW);
            if (canDelete()) {
                // Refused on the one in use and on the last one left, the same rules the store enforces.
                danger("Delete", "Deletes this config file. The one in use and the last one left cannot be deleted.",
                        x + w - 2 - DELETE_W, y, DELETE_W, () -> {
                            String error = delete(name);
                            say(error == null ? "Deleted " + name : error, error == null ? ScreenChrome.good() : ScreenChrome.bad());
                            rebuildWidgets();
                        }).active = !active && names.size() > 1;
            }
        }
    };

    protected ConfigFilesScreen(String title, Screen parent, String themeId, String what) {
        super(title, parent, 300, 0);
        this.themeId = themeId;
        this.what = what;
    }


    protected abstract List<String> names();

    /** The name of the file in use. */
    protected abstract String active();

    protected abstract void use(String name);

    /** Makes an empty file of that name and uses it; returns what went wrong, or null. */
    protected abstract String create(String name);

    protected abstract int maxName();

    /** Where the files are; creates the folder. */
    protected abstract Path directory();

    protected boolean canDelete() {
        return false;
    }

    /** Deletes a file; returns what went wrong, or null. */
    protected String delete(String name) {
        return null;
    }

    @Override
    protected boolean cheat() {
        return true;
    }

    @Override
    protected String headerNote() {
        return folder;
    }

    @Override
    protected void fit() {
        names = names();
        folder = directory().getFileName() + "/";
        maxH = CONTENT_Y + 4 + Math.min(MAX_ROWS, names.size()) * ROW_H + GAP + LABEL_H + CONTROL_H + GAP + 8 + PAD;
    }

    @Override
    protected void build() {
        footer(8);
        int y = bottom - CONTROL_H - LABEL_H;
        nameBox = ScreenTip.tip(box("New config name", "new config name", maxName() + 5, left, y, inner - 80 - GAP), // room for ".json"
                "Name for a new, empty " + what + ". Press Enter or New Config to make it.");
        nameBox.onEnter(this::create);
        primary("New Config", "Makes an empty " + what + " with the name in the box and switches to it.", right - 80, y + LABEL_H, 80,
                this::create);
        list.place(left, top, inner, y - GAP - top);
    }

    private void create() {
        String error = create(nameBox.getValue());
        if (error != null) {
            complain(error);
            return;
        }
        say("Created and using " + active(), ScreenChrome.good());
        nameBox.setValue("");
        list.scrollTo(0);
        rebuildWidgets();
    }

    @Override
    public String themeId() {
        return themeId;
    }
}
