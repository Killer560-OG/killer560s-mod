package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.commandshortcuts.CommandShortcutsConfig;
import com.killer560.hub.commandshortcuts.CommandShortcutsConfig.CustomShortcut;
import com.killer560.hub.commandshortcuts.CommandShortcutsFeature;
import com.killer560.hub.commandshortcuts.CommandShortcutsFeature.Group;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Custom Commands: the typed commands. Its own switch covers one row per built-in {@link Group} (what it sends is in its
 * tooltip) and Custom Shortcuts (a name is saved only when {@link CommandShortcutsFeature#nameProblem} accepts it; a
 * refused one stays red in its box with the reason under the list). Then the sections other modules add, each with its
 * own switch ({@link #reparty}).
 */
public class CustomCommandsTab extends KeyRowsTab {

    /** Reparty's section, set by its module; null in a jar without it. */
    public static Supplier<BaseTab> reparty;

    private static final List<Group> CATACOMBS = List.of(
            Group.CATA_F0, Group.CATA_F1, Group.CATA_F2, Group.CATA_F3,
            Group.CATA_F4, Group.CATA_F5, Group.CATA_F6, Group.CATA_F7);
    private static final List<Group> KUUDRA = List.of(
            Group.KUUDRA_BASIC, Group.KUUDRA_HOT, Group.KUUDRA_BURNING,
            Group.KUUDRA_FIERY, Group.KUUDRA_INFERNAL);

    /** EditBox's own default text color (javap, 26.1.2 and 26.2: {@code textColor = -2039584}). */
    private static final int TEXT = 0xFFE0E0E0;
    private static final int REFUSED = 0xFFFF5555;

    /** A name he typed that was refused, kept across rebuilds so the box does not snap back while he fixes it. */
    private final Map<CustomShortcut, String> refusedName = new IdentityHashMap<>();
    private final BaseTab repartySection = reparty == null ? null : reparty.get();

    public CustomCommandsTab() {
        super("Custom Commands");
    }

    /** Two features side by side, so the card is ON while either is. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Custom Commands", "Reparty");
    }

    @Override
    void applyCapture(Object row, int code) {
        CommandShortcutsConfig sc = CommandShortcutsConfig.getInstance();
        sc.setCustomKey((CustomShortcut) row, code);
        sc.save();
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        CommandShortcutsConfig sc = CommandShortcutsConfig.getInstance();
        int y = contentY + 26;
        boolean closed = masterClosed(widgets, "Custom Commands", sc::isEnabledRaw, sc::setEnabled,
                () -> { sc.save(); CommandShortcutsFeature.customsChanged(); }, requestRebuild, contentX, contentY, contentWidth);
        if (!closed) {
            y = section(widgets, "Catacombs / Master Mode", CATACOMBS, sc, contentX, y, contentWidth) + 6;
            y = section(widgets, "Kuudra", KUUDRA, sc, contentX, y, contentWidth) + 6;
        }
        if (repartySection != null) {
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Reparty", false));
            y += 16;
            for (AbstractWidget w : repartySection.buildWidgets(contentX, y, contentWidth, requestRebuild)) {
                widgets.add(w);
                y = Math.max(y, w.getY() + w.getHeight());
            }
            y += 6;
        }
        if (!closed) {
            custom(widgets, sc, contentX, y, contentWidth, requestRebuild);
        }
        dependents(widgets, requestRebuild, "Reparty", "Invite Delay");
        dependents(widgets, requestRebuild, "Auto Rejoin", "Rejoin Window");
        dependents(widgets, requestRebuild, "Rejoin After Kick", "Reinv Delay");
        return widgets;
    }

    private int section(List<AbstractWidget> widgets, String title, List<Group> groups,
                        CommandShortcutsConfig sc, int contentX, int y, int contentWidth) {
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, title, false));
        y += 16;
        for (Group g : groups) {
            widgets.add(SettingsButtonWidget.builder(onOff(g.label, sc.isGroupOn(g)), btn -> {
                        sc.setGroupOn(g, !sc.isGroupOn(g));
                        sc.save();
                        btn.setMessage(onOff(g.label, sc.isGroupOn(g)));
                    }).bounds(contentX, y, contentWidth, 18).build());
            y += 21;
        }
        return y;
    }

    private int custom(List<AbstractWidget> widgets, CommandShortcutsConfig sc, int contentX, int y,
                       int contentWidth, Runnable requestRebuild) {
        var font = Minecraft.getInstance().font;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Custom Shortcuts", false));
        y += 16;

        refusedName.keySet().retainAll(sc.customs());
        SettingsButtonWidget add = SettingsButtonWidget.builder(Component.literal("+ Add Shortcut"), btn -> {
                    if (sc.addCustom() != null) {
                        sc.save();
                        requestRebuild.run();
                    }
                }).bounds(contentX, y, (contentWidth - GAP) / 2, 18).build();
        add.active = sc.customs().size() < CommandShortcutsConfig.MAX_CUSTOMS;
        widgets.add(add);
        y += 24;

        int keyW = keyWidth(contentWidth);
        int nameW = Math.max(60, Math.min(96, contentWidth / 5));
        int commandW = contentWidth - TOGGLE_W - keyW - nameW - DELETE_W - GAP * 4;
        // A narrow menu takes the width from the name box, so the command box keeps at least 60 px.
        int commandShort = 60 - commandW;
        if (commandShort > 0) {
            int newNameW = Math.max(44, nameW - commandShort);
            commandW += nameW - newNameW;
            nameW = newNameW;
        }
        // Built after the rows (its y is below them); the rows' responders reach it through this holder.
        StringWidget[] status = new StringWidget[1];
        String firstProblem = null;
        for (CustomShortcut c : new ArrayList<>(sc.customs())) {
            int x = contentX;
            widgets.add(SettingsButtonWidget.builder(toggleText(c.isEnabled()), btn -> {
                        sc.setCustomEnabled(c, !c.isEnabled());
                        sc.save();
                        CommandShortcutsFeature.customsChanged();
                        btn.setMessage(toggleText(c.isEnabled()));
                    }).bounds(x, y, TOGGLE_W, 18).build());
            x += TOGGLE_W + GAP;

            widgets.add(SettingsButtonWidget.builder(keyText(c, c.key()), btn -> {
                        capturing = c;
                        btn.setMessage(Component.literal("Press any key..."));
                    }).bounds(x, y, keyW, 18).build());
            x += keyW + GAP;

            CommitEditBox nameField = new CommitEditBox(font, x, y, nameW, 18, Component.literal("Shortcut Name"));
            nameField.setMaxLength(CommandShortcutsConfig.MAX_CUSTOM_NAME);
            String pending = refusedName.get(c);
            nameField.setValue(pending != null ? pending : c.name());
            nameField.setHint(Component.literal("§8name"));
            String problem = pending != null ? CommandShortcutsFeature.nameProblem(pending, c) : standingProblem(c);
            nameField.setTextColor(problem != null ? REFUSED : TEXT);
            if (problem != null && firstProblem == null) {
                firstProblem = problem;
            }
            nameField.setResponder(text -> {
                String refused = sc.setCustomName(c, text.isEmpty() ? "" : text);
                if (refused == null) {
                    refusedName.remove(c);
                    nameField.setTextColor(TEXT);
                    status[0].setMessage(Component.empty());
                    sc.save();
                    CommandShortcutsFeature.customsChanged();
                } else {
                    refusedName.put(c, text);
                    nameField.setTextColor(REFUSED);
                    status[0].setMessage(Component.literal("§c" + refused));
                }
            });
            widgets.add(nameField);
            nameField.enterRunsResponder();
            x += nameW + GAP;

            CommitEditBox commandField = new CommitEditBox(font, x, y, commandW, 18, Component.literal("Sends Command"));
            commandField.setMaxLength(CommandShortcutsConfig.MAX_CUSTOM_COMMAND);
            commandField.setValue(c.command());
            commandField.setHint(Component.literal("§8/warp dh"));
            commandField.setResponder(text -> {
                sc.setCustomCommand(c, text);
                sc.save();
                CommandShortcutsFeature.customsChanged();
            });
            widgets.add(commandField);
            Runnable saveRow = () -> {
                nameField.runResponder();
                commandField.runResponder();
            };
            nameField.onEnter(saveRow);
            commandField.onEnter(saveRow);
            x += commandW + GAP;

            widgets.add(SettingsButtonWidget.builder(Component.literal("§cDelete"), btn -> {
                        sc.removeCustom(c);
                        refusedName.remove(c);
                        if (capturing == c) {
                            capturing = null;
                        }
                        sc.save();
                        CommandShortcutsFeature.customsChanged();
                        requestRebuild.run();
                    }).bounds(x, y, DELETE_W, 18).build());
            y += 22;
        }
        status[0] = new StringWidget(contentX, y, contentWidth, 12,
                firstProblem == null ? Component.empty() : Component.literal("§c" + firstProblem), font);
        widgets.add(status[0]);
        return y + 12;
    }

    /** A saved name that should be registered and is not, because something else took the word (found at join). */
    private static String standingProblem(CustomShortcut c) {
        if (c.name().isEmpty() || !CommandShortcutsFeature.isLive(c) || CommandShortcutsFeature.isRegistered(c.name())) {
            return null;
        }
        return CommandShortcutsFeature.nameProblem(c.name(), c);
    }
}
