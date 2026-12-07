package com.killer560.hub.profileviewer.data;

/** Which total the networth page and the Basic Info line show. Non-Soulbound leaves out what cannot be traded: Soulbound /
 *  Co-op Soulbound items, donated items and the Museum category. Its own file so the settings need not load Networth. */
public enum NetworthView {
    ALL("All Value"), NON_COSMETIC("Non-Cosmetic"), NON_SOULBOUND("Non-Soulbound");

    public final String label;

    NetworthView(String label) {
        this.label = label;
    }
}
