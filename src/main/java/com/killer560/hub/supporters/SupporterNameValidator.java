package com.killer560.hub.supporters;

/**
 * Client mirror of the relay's {@code POST /supporters/me} rules (32 visible characters, only {@code &0-9a-fk-or},
 * slur filter), so a bad name is caught before the round trip. The relay stays the authority.
 */
public final class SupporterNameValidator {

    public static final int MAX_VISIBLE_CHARS = 32;
    private static final String VALID_CODES = "0123456789abcdefklmnorABCDEFKLMNOR";

    private SupporterNameValidator() {
    }

    /** @return {@code null} if valid to send, else a short reason. */
    public static String validate(String rawName) {
        String name = rawName == null ? "" : rawName;
        int visible = 0;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '&') {
                if (i + 1 >= name.length() || VALID_CODES.indexOf(name.charAt(i + 1)) < 0) {
                    return "Unknown color code - only &0-9, &a-f, &k-o and &r are allowed.";
                }
                i++;
                continue;
            }
            visible++;
        }
        if (visible == 0) return "Name can't be empty - use Clear to remove it instead.";
        if (visible > MAX_VISIBLE_CHARS) return "Too long (" + visible + "/" + MAX_VISIBLE_CHARS + " visible characters).";
        if (SlurFilter.isBlocked(name)) return "That name isn't allowed.";
        return null;
    }
}
