package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.MenuRowWidget;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A top-level tab that is a folder of other tabs, shown as collapsible accordion sections (several can be open at once). */
public abstract class FolderTab extends BaseTab {

    private static final int HEADER_HEIGHT = 20;
    private static final int HEADER_GAP = 4;
    private static final int INDENT = 10;
    private static final int SECTION_GAP = 10;

    private List<BaseTab> subTabs;
    // Empty by default so everything starts collapsed.
    private final Set<Integer> expanded = new HashSet<>();
    /** When true, sub-tab 0 renders inline at the top with no accordion header and cannot be collapsed. */
    private int pinnedCount;
    // Set by ModScreen right before buildWidgets: a FolderTab cannot otherwise see the menu's search text, so its accordion
    // would list every sub-tab regardless of the query.
    private String activeSearchQuery = "";

    /** Marks sub-tab 0 as always-open and header-less. Call from the subclass constructor. */
    protected void pinFirstSection() {
        this.pinnedCount = Math.max(this.pinnedCount, 1);
    }

    /** Every section renders inline with no accordion headers, for a folder short enough that a dropdown only costs a click. Each
     *  sub-tab draws its own heading. Call from the subclass constructor. */
    protected void pinAllSections() {
        this.pinnedCount = subTabs.size();
    }

    protected FolderTab(String name, List<BaseTab> subTabs) {
        super(name);
        this.subTabs = subTabs;
    }

    /** The sections of this folder, in order (read-only view). */
    public List<BaseTab> subTabs() {
        return java.util.Collections.unmodifiableList(subTabs);
    }

    /**
     * Replace the sections (the testing build's menu takes untested tabs out of their categories). Pinned sections
     * stay pinned only while they are still the leading ones; open/closed state is reset.
     */
    public void replaceSubTabs(List<BaseTab> sections) {
        int stillPinned = pinnedCount == subTabs.size() ? sections.size() : 0;   // all pinned stays all pinned
        while (stillPinned < pinnedCount && stillPinned < sections.size()
                && stillPinned < subTabs.size() && sections.get(stillPinned) == subTabs.get(stillPinned)) {
            stillPinned++;
        }
        this.subTabs = new ArrayList<>(sections);
        this.pinnedCount = stillPinned;
        this.expanded.clear();
    }

    /** Testing build only: a Mark tested / Mark untested row above a feature tab's own rows. */
    private static int markRow(BaseTab sub, int x, int y, int width, List<AbstractWidget> widgets) {
        if (com.killer560.hub.BuildVariant.TESTING && !(sub instanceof FolderTab)) {
            widgets.addAll(com.killer560.hub.testing.TestingMenu.markButtons(sub, x, y, width));
            return y + com.killer560.hub.testing.TestingMenu.MARK_ROW_HEIGHT;
        }
        return y;
    }

    public void setSearchQuery(String query) {
        this.activeSearchQuery = query == null ? "" : query;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        boolean searching = !activeSearchQuery.isBlank();
        int pinned = searching ? 0 : Math.min(pinnedCount, subTabs.size());
        for (int p = 0; p < pinned; p++) {
            if (com.killer560.hub.BuildVariant.TESTING) {
                y = markRow(subTabs.get(p), contentX, y, contentWidth, widgets);
            }
            List<AbstractWidget> pinnedWidgets = subTabs.get(p).buildWidgets(contentX, y, contentWidth, requestRebuild);
            for (AbstractWidget w : pinnedWidgets) {
                com.killer560.hub.gui.SettingTooltips.scope(w, subTabs.get(p).name);
            }
            widgets.addAll(pinnedWidgets);
            int bottom = y;
            for (AbstractWidget w : pinnedWidgets) {
                bottom = Math.max(bottom, w.getY() + w.getHeight());
            }
            y = bottom + SECTION_GAP;
        }
        for (int i = pinned; i < subTabs.size(); i++) {
            if (searching && !subTabs.get(i).matchesSearch(activeSearchQuery)) {
                continue;
            }
            int index = i;
            boolean isExpanded = expanded.contains(index);
            String arrow = isExpanded ? "▼ " : "▶ ";
            widgets.add(new MenuRowWidget(contentX, y, contentWidth, HEADER_HEIGHT,
                    arrow + subTabs.get(index).name, isExpanded, true, subTabs.get(index).isCheatOnly(), () -> {
                        if (!expanded.add(index)) {
                            expanded.remove(index);
                        }
                        requestRebuild.run();
                    }));
            y += HEADER_HEIGHT + HEADER_GAP;

            if (isExpanded) {
                if (com.killer560.hub.BuildVariant.TESTING) {
                    y = markRow(subTabs.get(index), contentX + INDENT, y, contentWidth - INDENT, widgets);
                }
                List<AbstractWidget> subWidgets = subTabs.get(index)
                        .buildWidgets(contentX + INDENT, y, contentWidth - INDENT, requestRebuild);
                // Remember which sub-tab owns each widget so its tooltip can be scoped to the feature and
                // not just to this folder - see SettingTooltips#scope for the collision that motivated it.
                for (AbstractWidget w : subWidgets) {
                    com.killer560.hub.gui.SettingTooltips.scope(w, subTabs.get(index).name);
                }
                widgets.addAll(subWidgets);
                int bottom = y;
                for (AbstractWidget w : subWidgets) {
                    bottom = Math.max(bottom, w.getY() + w.getHeight());
                }
                y = bottom + SECTION_GAP;
            }
        }
        return widgets;
    }

    /** A folder is cheat-only only if every sub-tab in it is. */
    @Override
    public boolean isCheatOnly() {
        if (subTabs.isEmpty()) {
            return false;
        }
        for (BaseTab sub : subTabs) {
            if (!sub.isCheatOnly()) {
                return false;
            }
        }
        return true;
    }

    /** Matches if this folder's name or any sub-tab's name does, so the folder stays visible in the sidebar while something inside matches. */
    @Override
    public boolean matchesSearch(String query) {
        if (ownNameMatches(query)) {
            return true;
        }
        for (BaseTab sub : subTabs) {
            if (sub.matchesSearch(query)) {
                return true;
            }
        }
        return false;
    }

    /** Just this folder's own name, ignoring sub-tabs. Calls {@link #nameMatches} rather than {@link #matchesSearch}, which would also
     *  scan the accordion headers (the sub-tabs' names again). */
    public boolean ownNameMatches(String query) {
        return !query.isBlank() && nameMatches(query);
    }

    /** @return the currently expanded sub-tab listening for a keybind capture, or null. A folder is never a {@link KeyCaptureTab}
     *  itself, so {@code ModScreen#keyPressed} needs this. */
    public KeyCaptureTab findListeningKeyCaptureTab() {
        // Pinned sections are always open but never in `expanded`, so they must be asked too (Home's "Edit HUD Keybind" button lives in one).
        for (int index = 0; index < Math.min(pinnedCount, subTabs.size()); index++) {
            if (subTabs.get(index) instanceof KeyCaptureTab captureTab && captureTab.isListeningForKey()) {
                return captureTab;
            }
        }
        for (int index : expanded) {
            if (subTabs.get(index) instanceof KeyCaptureTab captureTab && captureTab.isListeningForKey()) {
                return captureTab;
            }
        }
        return null;
    }
}
