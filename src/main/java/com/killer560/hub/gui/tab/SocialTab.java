package com.killer560.hub.gui.tab;

import java.util.List;

/** The Social category: the README's "Social & Supporters" features. */
public class SocialTab extends FolderTab {

    public SocialTab() {
        super("Social", List.of(
                new AutoAcceptInvitesTab(),
                new BestFriendsTab(),
                new FriendsListTab(),
                new ProfileViewerTab()
                // Cosmetics and Nickhider are in the Cosmetics category.
        ));
    }
}
