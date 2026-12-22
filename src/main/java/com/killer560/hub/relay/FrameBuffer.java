package com.killer560.hub.relay;

/** Joins one WebSocket text message's parts; a message over {@link #MAX_CHARS} is dropped whole, never held. */
final class FrameBuffer {

    /** Far above the largest relay message (a big room's welcome list). */
    static final int MAX_CHARS = 1 << 20;

    private final StringBuilder buffer = new StringBuilder();
    private boolean overflow;

    /** The whole message once {@code last} arrives, else null; null too for a dropped one. */
    String add(CharSequence data, boolean last) {
        if (!overflow && buffer.length() + data.length() > MAX_CHARS) {
            overflow = true;
            buffer.setLength(0);
            buffer.trimToSize();
        }
        if (!overflow) buffer.append(data);
        if (!last) return null;
        String text = overflow ? null : buffer.toString();
        buffer.setLength(0);
        overflow = false;
        return text;
    }
}
