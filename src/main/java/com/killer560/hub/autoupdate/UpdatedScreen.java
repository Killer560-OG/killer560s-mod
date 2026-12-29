package com.killer560.hub.autoupdate;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.WindowScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.List;

/** The one-time "Updated to <hash>" popup after Auto Update installed a new jar, with the release notes. */
public class UpdatedScreen extends WindowScreen {

    /** This screen's own Theme setting (Theme Default follows the menu). */
    public static final String THEME_ID = "autoupdate";

    private final String tag;
    private final String notes;
    private final List<String> lines = new ArrayList<>();

    private final Page page = new Page() {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            return lines(g, lines, x, y, w, 10, notes.isEmpty() ? MenuStyle.DIM : MenuStyle.TXT);
        }
    };

    public UpdatedScreen(Screen parent, String hash, String tag, String notes) {
        super("Killer560's Mod updated to " + (hash == null ? "?" : hash), parent, 420, 260);
        this.tag = tag == null ? "" : tag;
        this.notes = notes == null ? "" : plain(notes).strip();
    }

    /** Release notes are Markdown; drop the markup that reads as noise in plain text. */
    static String plain(String md) {
        return md.replace("**", "").replace("`", "").replace("\r", "").replaceAll("(?m)^#+\\s*", "")
                .replaceAll("(?m)^\\s*[-*]\\s+", "- ");
    }

    @Override
    protected String headerNote() {
        return tag;
    }

    @Override
    protected void build() {
        lines.clear();
        for (String raw : (notes.isEmpty() ? "No release notes." : notes).split("\\R")) {
            List<String> wrapped = MenuStyle.wrap(raw, inner - PAGE_PAD, 40);
            lines.addAll(wrapped.isEmpty() ? List.of("") : wrapped);
        }
        page.place(left, top, inner, bottom - top);
    }

    @Override
    public String themeId() {
        return THEME_ID;
    }
}
