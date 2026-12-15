package com.killer560.hub.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An "IP address" box and a narrow "Port" box on one row; pasting "host:port" into the first fills both. */
public final class HostPortBoxes {

    private static final int GAP = 6;
    /** A host with no colon of its own, or a bracketed IPv6 one, then ":port". A bare IPv6 address does not match. */
    private static final Pattern WITH_PORT = Pattern.compile("^(\\[[^\\]]*\\]|[^:\\[]*):([^:]*)$");

    public final ThemedEditBox host;
    public final ThemedEditBox port;
    private int lastLength;

    public HostPortBoxes(Font font, int x, int y, int w, int h, int portW, String hostValue, String portValue,
            Consumer<ThemedEditBox> add) {
        host = new ThemedEditBox(font, x, y, w - portW - GAP, h, Component.literal("IP address"));
        host.setMaxLength(256);
        host.setValue(hostValue);
        port = new ThemedEditBox(font, x + w - portW, y, portW, h, Component.literal("Port"));
        port.setMaxLength(5);
        port.setValue(portValue);
        lastLength = hostValue.length();
        host.setResponder(this::splitPaste);
        port.setResponder(v -> {
            String digits = v.replaceAll("[^0-9]", "");
            if (!digits.equals(v)) {
                port.setValue(digits);
            }
        });
        add.accept(host);
        add.accept(port);
    }

    /** Only a paste adds several characters at once; splitting on each typed one would take the port's first digit. */
    private void splitPaste(String value) {
        boolean pasted = value.length() > lastLength + 1;
        lastLength = value.length();
        Matcher m = WITH_PORT.matcher(value.trim());
        if (pasted && m.matches() && m.group(2).matches("[0-9]{1,5}")) {
            host.setValue(m.group(1));
            port.setValue(m.group(2));
        }
    }

    /** The host, without a ":port" that was typed after it. */
    public String host() {
        Matcher m = WITH_PORT.matcher(host.getValue().trim());
        return m.matches() ? m.group(1).trim() : host.getValue().trim();
    }

    /** The port typed after the host, else the Port box; "" when neither has one. */
    public String port() {
        Matcher m = WITH_PORT.matcher(host.getValue().trim());
        return m.matches() ? m.group(2).trim() : port.getValue();
    }

    public boolean badPort() {
        String p = port();
        if (p.isEmpty()) {
            return false;
        }
        return !p.matches("[0-9]{1,5}") || Integer.parseInt(p) < 1 || Integer.parseInt(p) > 65535;
    }

    /** "host:port", or the host alone without a port; "" without a host. A bare IPv6 host is bracketed. */
    public String address() {
        String h = host();
        String p = port();
        if (h.isEmpty() || p.isEmpty()) {
            return h;
        }
        return (h.indexOf(':') >= 0 && !h.startsWith("[") ? "[" + h + "]" : h) + ":" + p;
    }

    public void onEnter(Runnable action) {
        host.onEnter(action);
        port.onEnter(action);
    }

    public void appliesOnFinish(Runnable action) {
        host.appliesOnFinish(action);
        port.appliesOnFinish(action);
    }

    public void clear() {
        host.setValue("");
        port.setValue("");
    }
}
