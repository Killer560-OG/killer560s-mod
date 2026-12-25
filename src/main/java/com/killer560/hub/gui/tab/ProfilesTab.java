package com.killer560.hub.gui.tab;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.PaintedPanel;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.profiles.ProfileManager;
import com.killer560.hub.util.ExternalOpen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Custom settings profiles, see {@link ProfileManager} for which files every profile excludes. Import opens a drop folder whose zips
 *  are imported automatically; while a profile is active, setting changes are saved into it ({@link ProfileManager#syncActiveProfile}).
 *  The page: an Active Profile card, a New Profile card, then a card per saved profile, {@link PaintedPanel}s under the real buttons
 *  (Delete asks for a second click). What a button does to files runs in the background, in the order clicked; it says so meanwhile. */
public class ProfilesTab extends BaseTab {

    private static String newProfileName = "";
    /** The profile whose Delete was pressed once and now reads "Confirm" (cleared by any other action on the page). */
    private static String armedDelete;
    private static long armedAt;
    /** The profile whose Rename was pressed and is being edited in place on its card, and the text typed so far. */
    private static String renaming;
    private static String renameText = "";
    /** The actions that are not done yet, with the profile each one is about: "save/<name>", "load/<name>"... */
    private static final Set<String> RUNNING = new HashSet<>();
    /** The profile whose held command binds were listed; a second click within ARM_MS takes them. */
    private static String armedBinds;
    /** How long a "Confirm" stays armed: past it (or on coming back to the page later) Delete asks again. */
    private static final long ARM_MS = 10_000L;

    private static final int CARD_MIN_W = 190;
    private static final int GAP = 8;
    private static final int HEADER_H = 58;
    private static final int NEW_H = 52;
    private static final int CARD_H = 58;
    private static final int BTN_H = 16;

    public ProfilesTab() {
        super("Profiles");
    }

    /** Starts a page action, unless it is running already; its message shows for {@code ms}, a success only when {@code sayDone}. */
    private void start(String key, Supplier<ProfileManager.Result> work, boolean sayDone, int ms, Consumer<ProfileManager.Result> done) {
        armedDelete = null;
        if (!RUNNING.add(key)) return;
        ProfileManager.inBackground(work, result -> {
            RUNNING.remove(key);
            if (sayDone || !result.success()) {
                ModOverlayMessage.show(result.message(), ms);
            }
            done.accept(result);
            if (McCompat.screen(Minecraft.getInstance()) instanceof ModScreen screen) {
                if (key.startsWith("load/")) {
                    screen.refresh(); // every card's switch may have changed
                } else {
                    screen.rebuildIfShown(this);
                }
            }
        });
    }

    /** {@code running} while the action {@code key} is ("save/": for any name), else {@code label}. */
    private static Component label(String key, String running, String label) {
        boolean busy = key.endsWith("/") ? RUNNING.stream().anyMatch(k -> k.startsWith(key)) : RUNNING.contains(key);
        return Component.literal(busy ? running : label);
    }

    /** Empties the name box once {@code name} is a profile, unless something else was typed since. */
    private static Consumer<ProfileManager.Result> clearName(String name) {
        return result -> {
            if (result.success() && newProfileName.equals(name)) {
                newProfileName = "";
            }
        };
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        MenuStyle.use(); // the name box takes the theme's text color and shadow when built
        List<AbstractWidget> widgets = new ArrayList<>();
        Font font = MenuStyle.font();
        int x = contentX;
        int w = contentWidth;
        int y = contentY;

        String active = ProfileManager.getActiveProfile();
        List<String> profiles = ProfileManager.listProfiles();
        if (renaming != null && !profiles.contains(renaming)) {
            renaming = null;
        }
        if (armedDelete != null && (!profiles.contains(armedDelete)
                || System.currentTimeMillis() - armedAt > ARM_MS)) {
            armedDelete = null;
        }

        // Import opens the drop folder; the background poll in ProfileManager imports any .zip dropped there within two seconds.
        String importLabel = "Import Profile (Open Folder)";
        int importW = font.width(importLabel) + 16;
        widgets.add(new PaintedPanel(x, y, w, HEADER_H,
                Component.literal("Active profile: " + (active != null ? active : "none")),
                (g, px, py, pw, ph, hov) -> paintHeader(g, px, py, pw, ph, active, importW)));
        widgets.add(SettingsButtonWidget.builder(Component.literal(importLabel), btn -> {
                    armedDelete = null;
                    try {
                        ExternalOpen.path(ProfileManager.importFolder());
                    } catch (Exception e) {
                        ModOverlayMessage.show("§c[Profiles] Couldn't open the import folder: " + e.getMessage(), 4000);
                    }
                }).bounds(x + w - 10 - importW, y + 24, importW, 18).build());
        y += HEADER_H + 10;

        String saveLabel = "Save Current As New";
        String blankLabel = "New Blank Profile";
        int saveW = font.width(saveLabel) + 18;
        int blankW = font.width(blankLabel) + 18;
        int buttonsW = saveW + 6 + blankW;
        boolean oneLine = w - 20 - buttonsW - 8 >= 120;
        int boxW = oneLine ? w - 20 - buttonsW - 8 : w - 20;
        int newH = oneLine ? NEW_H : NEW_H + 22;
        int boxY = y + 22;
        widgets.add(new PaintedPanel(x, y, w, newH, Component.literal("New profile"),
                (g, px, py, pw, ph, hov) -> paintNewCard(g, px, py, pw, ph, boxW)));
        CommitEditBox nameField = new CommitEditBox(font, x + 10 + 5, boxY + 5, boxW - 10, 10, Component.literal("Profile name"));
        nameField.setBordered(false);
        nameField.setMaxLength(32);
        nameField.setTextColor(MenuStyle.TXT);
        nameField.setTextShadow(MenuStyle.TEXT_SHADOW);
        nameField.setValue(newProfileName);
        // The hint is painted by the card (paintNewCard): EditBox draws its hint with a text shadow, which smears dark
        // text on the Light theme.
        nameField.setResponder(text -> newProfileName = text);
        widgets.add(nameField);
        int bx = oneLine ? x + 10 + boxW + 8 : x + 10;
        int by = oneLine ? boxY : boxY + 22;
        SettingsButtonWidget nameFieldSet = SettingsButtonWidget.builder(label("save/", "Saving...", saveLabel), btn -> {
                    String name = newProfileName;
                    if (name.isBlank()) {
                        armedDelete = null;
                        ModOverlayMessage.show("§cType a profile name first.", 2500);
                        return;
                    }
                    start("save/" + name, () -> ProfileManager.saveCurrentAsProfile(name), true, 4000, clearName(name));
                    requestRebuild.run();
                }).bounds(bx, by, saveW, 20).primary().build();
        widgets.add(nameFieldSet);
        nameField.pressOnEnter(nameFieldSet);
        // Named from the box when something is typed there, "Blank" otherwise; made beside the others, not switched to.
        widgets.add(SettingsButtonWidget.builder(label("blank/", "Creating...", blankLabel), btn -> {
                    String name = newProfileName;
                    if (!RUNNING.contains("blank/" + name)) {
                        start("blank/" + name, () -> ProfileManager.blankProfile(name), true, 5000, clearName(name));
                    }
                    requestRebuild.run();
                }).bounds(bx + saveW + 6, by, blankW, 20).build());
        y += newH + 12;

        int count = profiles.size();
        widgets.add(new PaintedPanel(x, y, w, 14, Component.literal("Saved profiles"),
                (g, px, py, pw, ph, hov) -> paintHeading(g, px, py, pw, ph, count)));
        y += 20;

        if (profiles.isEmpty()) {
            widgets.add(new PaintedPanel(x, y, w, 40, Component.literal("No saved profiles yet."),
                    (g, px, py, pw, ph, hov) -> paintEmpty(g, px, py, pw, ph)));
            y += 40;
            return widgets;
        }

        int cols = Math.max(1, Math.min(3, (w + GAP) / (CARD_MIN_W + GAP)));
        int cw = (w - (cols - 1) * GAP) / cols;
        for (int i = 0; i < profiles.size(); i++) {
            String profile = profiles.get(i);
            boolean isActive = profile.equals(active);
            int cx = x + (i % cols) * (cw + GAP);
            int cy = y + (i / cols) * (CARD_H + GAP);
            widgets.add(new PaintedPanel(cx, cy, cw, CARD_H, Component.literal(profile),
                    (g, px, py, pw, ph, hov) -> paintCard(g, px, py, pw, ph, hov, profile, isActive, profile.equals(renaming))));

            int bw = (cw - 16 - 2 * 5) / 3;
            int rowY = cy + CARD_H - BTN_H - 8;
            int b0 = cx + 8;
            if (profile.equals(renaming)) {
                // Rename in place: the name becomes a box, Enter or clicking away renames, Cancel (or Escape elsewhere) leaves it.
                CommitEditBox box = new CommitEditBox(font, cx + 8 + 4, cy + 6, cw - 16 - 8, 12, Component.literal("New name"));
                box.setBordered(false);
                box.setMaxLength(32);
                box.setTextColor(MenuStyle.TXT);
                box.setTextShadow(MenuStyle.TEXT_SHADOW);
                box.setValue(renameText);
                box.setResponder(text -> renameText = text);
                widgets.add(box);
                box.appliesOnFinish(() -> {
                    String name = renameText;
                    start("rename/" + profile, () -> ProfileManager.renameProfile(profile, name), false, 4000, result -> {
                        if (result.success() && profile.equals(renaming)) {
                            renaming = null;
                        }
                    });
                });
                widgets.add(SettingsButtonWidget.builder(Component.literal("Cancel"), btn -> {
                            CommitEditBox.discardPending();
                            renaming = null;
                            requestRebuild.run();
                        }).bounds(b0, rowY, cw - 16, BTN_H).build());
                continue;
            }
            if (!isActive) {
                widgets.add(SettingsButtonWidget.builder(label("load/" + profile, "Loading...", "Load"), btn -> {
                            // The success line is only logged.
                            start("load/" + profile, () -> ProfileManager.applyProfile(profile), false, 5000, result -> { });
                            requestRebuild.run();
                        }).bounds(b0, rowY, bw, BTN_H).build());
            }
            widgets.add(SettingsButtonWidget.builder(label("export/" + profile, "Exporting...", "Export"), btn -> {
                        start("export/" + profile, () -> ProfileManager.shareProfile(profile), true, 6000, result -> { });
                        requestRebuild.run();
                    }).bounds(b0 + bw + 5, rowY, bw, BTN_H).build());
            boolean armed = profile.equals(armedDelete);
            widgets.add(SettingsButtonWidget.builder(label("delete/" + profile, "Deleting...", armed ? "Confirm" : "Delete"), btn -> {
                        if (!profile.equals(armedDelete) || System.currentTimeMillis() - armedAt > ARM_MS) {
                            armedDelete = profile;
                            armedAt = System.currentTimeMillis();
                            requestRebuild.run();
                            return;
                        }
                        start("delete/" + profile, () -> ProfileManager.deleteProfile(profile), true, 3000, result -> { });
                        requestRebuild.run();
                    }).bounds(b0 + 2 * (bw + 5), rowY, bw, BTN_H).danger(armed).build());
            // After Delete so the card's widgets stay panel, Load, Export, Delete in that order (testkit 618 reads them so).
            widgets.add(SettingsButtonWidget.builder(Component.literal("Rename"), btn -> {
                        armedDelete = null;
                        renaming = profile;
                        renameText = profile;
                        requestRebuild.run();
                    }).bounds(b0, cy + 20, 54, 12).build());
            // An imported profile's command binds wait here: the first click lists them, the second takes them.
            List<String> held = ProfileManager.heldBinds(profile);
            if (!held.isEmpty()) {
                boolean bindsArmed = profile.equals(armedBinds) && System.currentTimeMillis() - armedAt <= ARM_MS;
                widgets.add(SettingsButtonWidget.builder(Component.literal((bindsArmed ? "Take " : "Review ") + held.size() + " Binds"), btn -> {
                            if (!profile.equals(armedBinds) || System.currentTimeMillis() - armedAt > ARM_MS) {
                                armedBinds = profile;
                                armedAt = System.currentTimeMillis();
                                ModOverlayMessage.show("§e[Profiles] Held binds (each sends this as you): §f" + String.join(" §7|§f ", held)
                                        + " §e- click again to take them.", 9000);
                                requestRebuild.run();
                                return;
                            }
                            armedBinds = null;
                            start("binds/" + profile, () -> ProfileManager.takeHeldBinds(profile), true, 4000, result -> { });
                            requestRebuild.run();
                        }).bounds(cx + cw - 8 - 96, cy + 20, 96, 12).danger(bindsArmed).build());
            }
        }
        return widgets;
    }

    /** A Home-style box: drop shadow, bevel, the title band with its heading. */
    private static void box(GuiRects r, int x, int y, int w, int h) {
        MenuStyle.dropShadow(r, x, y, w, h, 3);
        MenuStyle.bevel(r, x, y, w, h, MenuStyle.BOX_TOP, MenuStyle.BOX_BOTTOM);
        r.gradient(x + 1, y + 1, x + w - 1, y + 15, MenuStyle.TITLE_TOP, MenuStyle.TITLE_BOTTOM);
        r.fill(x + 1, y + 15, x + w - 1, y + 16, MenuStyle.BLACK);
    }

    private static void paintHeader(GuiGraphicsExtractor g, int x, int y, int w, int h, String active, int importW) {
        GuiRects r = GuiRects.begin(g);
        box(r, x, y, w, h);
        // the accent bar beside the name
        r.fill(x + 1, y + 16, x + 4, y + h - 1, active != null ? MenuStyle.OR : MenuStyle.DIM2);
        r.submit();
        MenuStyle.text(g, "ACTIVE PROFILE", x + 8, y + 4, MenuStyle.OR2);
        Font font = MenuStyle.font();
        int textMax = w - importW - 34;
        float scale = 1.5f;
        if (active != null) {
            String name = MenuStyle.ellipsize(active, (int) (textMax / scale));
            MenuStyle.gradientText(g, name, x + 12, y + 21, scale, MenuStyle.BRAND_TOP, MenuStyle.BRAND_BOTTOM);
        } else {
            g.pose().pushMatrix();
            g.pose().translate(x + 12, y + 21);
            g.pose().scale(scale, scale);
            g.text(font, "Default settings", 0, 0, MenuStyle.TXT, MenuStyle.TEXT_SHADOW);
            g.pose().popMatrix();
            MenuStyle.text(g, MenuStyle.ellipsize("No profile loaded. Load one below, or save these settings as one.",
                    textMax), x + 12, y + 41, MenuStyle.DIM);
        }
    }

    private static void paintNewCard(GuiGraphicsExtractor g, int x, int y, int w, int h, int boxW) {
        GuiRects r = GuiRects.begin(g);
        box(r, x, y, w, h);
        MenuStyle.well(r, x + 10, y + 22, boxW, 20, MenuStyle.WELL_DEEP);
        r.submit();
        if (newProfileName.isEmpty()) {
            MenuStyle.flat(g, "New profile name...", x + 15, y + 27, MenuStyle.DIM2);
        }
        MenuStyle.text(g, "NEW PROFILE", x + 8, y + 4, MenuStyle.OR2);
    }

    private static void paintHeading(GuiGraphicsExtractor g, int x, int y, int w, int h, int count) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.sectionBand(r, x, y, w, h, false);
        r.submit();
        MenuStyle.text(g, "SAVED PROFILES", x + 6, y + 4, MenuStyle.OR2);
    }

    private static void paintEmpty(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.well(r, x, y, w, h, MenuStyle.WELL);
        r.submit();
        MenuStyle.text(g, "No saved profiles yet.", x + 10, y + 9, MenuStyle.TXT);
        MenuStyle.flat(g, MenuStyle.ellipsize("Name one above and press Save Current As New, or drop a .zip in Import Profile's folder.",
                w - 20), x + 10, y + 22, MenuStyle.DIM);
    }

    private static void paintCard(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover, String name,
                                  boolean isActive, boolean isRenaming) {
        Font font = MenuStyle.font();
        String badge = "ACTIVE";
        int badgeW = font.width(badge) + 10;
        GuiRects r = GuiRects.begin(g);
        MenuStyle.dropShadow(r, x, y, w, h, 3);
        if (isActive) {
            MenuStyle.glow(r, x, y, w, h, MenuStyle.OR, 0x50);
        }
        MenuStyle.bevel(r, x, y, w, h, hover ? MenuStyle.CARD_HOVER_TOP : MenuStyle.CARD_TOP,
                hover ? MenuStyle.CARD_HOVER_BOTTOM : MenuStyle.CARD_BOTTOM);
        if (isActive) {
            r.outline(x - 1, y - 1, w + 2, h + 2, MenuStyle.OR);
            MenuStyle.pill(r, x + w - 8 - badgeW, y + 6, badgeW, 12, true, false);
        } else if (hover) {
            r.outline(x - 1, y - 1, w + 2, h + 2, MenuStyle.ACCENT_EDGE);
        }
        r.submit();
        int nameMax = w - 16 - (isActive ? badgeW + 6 : 0);
        if (isRenaming) {
            GuiRects well = GuiRects.begin(g);
            MenuStyle.well(well, x + 8, y + 4, w - 16, 16, MenuStyle.WELL_DEEP);
            well.submit();
            return;
        } else {
            MenuStyle.text(g, Component.literal(MenuStyle.ellipsize(name, nameMax - 4)).withStyle(ChatFormatting.BOLD),
                    x + 8, y + 8, hover ? MenuStyle.TXT_HOVER : MenuStyle.TXT);
        }
        if (isActive) {
            int colour = MenuStyle.luminance(MenuStyle.OR) > 0.55f ? 0xFF160C02 : 0xFFFFFFFF;
            g.text(font, badge, x + w - 8 - badgeW + 5, y + 8, colour, false);
        }
        if (isActive) {
            // where Load sits on the other cards
            int bw = (w - 16 - 2 * 5) / 3;
            String in = "In use";
            MenuStyle.flat(g, in, x + 8 + (bw - font.width(in)) / 2, y + h - BTN_H - 8 + 4, MenuStyle.OR2);
        }
    }
}
