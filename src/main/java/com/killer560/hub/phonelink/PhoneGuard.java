package com.killer560.hub.phonelink;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * What the router's open port leads to: a socket that drops everything in silence until a sender has shown a connection check (STUN) signed
 * with this session's password, which only the paired phone was told, inside the encrypted messages. Only then do its packets go on to the
 * library, which itself would answer any stranger with an error and read what he sends. The line's own encryption hangs on the phone's key
 * as before: this is a door before the lock, not the lock.
 */
final class PhoneGuard {

    /** A phone changes its address when it moves between networks; more than this is not one phone. */
    private static final int MAX_PEERS = 4, IDLE_MS = 15_000, BATCH = 64;
    private static final int COOKIE = 0x2112A442, USERNAME = 0x0006, INTEGRITY = 0x0008, SHA1 = 20;

    private static final class Peer {
        private final SocketAddress at;
        private final DatagramChannel in;
        private long heardAt;

        private Peer(SocketAddress at, DatagramChannel in) {
            this.at = at;
            this.in = in;
        }
    }

    private final InetAddress lan;
    private final Selector selector = Selector.open();
    private final DatagramChannel out;
    private final int port;
    private final Map<SocketAddress, Peer> peers = new HashMap<>();
    private final ByteBuffer buf = ByteBuffer.allocate(2048);
    private volatile byte[] user;
    private Mac mac;
    private InetSocketAddress to;
    private volatile boolean closed;
    private volatile long dropped, passed, heardAt;

    PhoneGuard(InetAddress lan) throws IOException {
        this.lan = lan;
        out = DatagramChannel.open();
        out.bind(new InetSocketAddress(lan, 0));
        port = ((InetSocketAddress) out.getLocalAddress()).getPort();
        out.setOption(StandardSocketOptions.SO_RCVBUF, 1 << 19);
        out.configureBlocking(false);
        out.register(selector, SelectionKey.OP_READ);
        Thread t = new Thread(this::run, "killer560smod-phoneguard");
        t.setDaemon(true);
        t.start();
    }

    /** Also after the end: the router's entry is told apart by it. */
    int port() { return port; }

    /** From now on the phone may pass: {@code user} is "ours:its", both from the encrypted offer and answer. */
    void let(String user, String password, InetSocketAddress to) throws GeneralSecurityException {
        mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(password.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        this.to = to;
        this.user = user.getBytes(StandardCharsets.UTF_8);
    }

    /** Whether the phone came by here lately, and still can. */
    boolean usedWithin(long ms) { return !closed && heardAt != 0 && System.currentTimeMillis() - heardAt < ms; }

    long dropped() { return dropped; }

    long passed() { return passed; }

    void close() {
        closed = true;
        selector.wakeup();
    }

    private void run() {
        try (selector; out) {
            while (!closed) {
                selector.select();
                var keys = selector.selectedKeys().iterator();
                while (keys.hasNext() && !closed) {
                    SelectionKey k = keys.next();
                    keys.remove();
                    if (!k.isValid()) continue;
                    if (k.attachment() instanceof Peer p) back(p);
                    else in();
                }
            }
        } catch (IOException | RuntimeException e) {
            // no way in is the safe side
        } finally {
            closed = true;
            for (Peer p : peers.values()) shut(p);
        }
    }

    private static void shut(Peer p) {
        try {
            p.in.close();
        } catch (IOException e) {
            // gone either way
        }
    }

    private void in() throws IOException {
        for (int i = 0; i < BATCH; i++) {
            buf.clear();
            SocketAddress from;
            try {
                from = out.receive(buf);
            } catch (java.net.SocketException e) {
                continue; // Windows tells here that an earlier packet of ours did not arrive
            }
            if (from == null) return;
            buf.flip();
            Peer p = peers.get(from);
            if (p == null && (!signed(buf.array(), buf.limit()) || (p = admit(from)) == null)) {
                dropped++;
                continue;
            }
            heardAt = p.heardAt = System.currentTimeMillis();
            passed++;
            try {
                p.in.write(buf);
            } catch (IOException e) {
                // the library's socket is closing
            }
        }
    }

    private void back(Peer p) {
        try {
            for (int i = 0; i < BATCH; i++) {
                buf.clear();
                if (p.in.read(buf) <= 0) return;
                buf.flip();
                out.send(buf, p.at);
            }
        } catch (IOException e) {
            // one packet less
        }
    }

    private Peer admit(SocketAddress from) throws IOException {
        long now = System.currentTimeMillis();
        if (peers.size() >= MAX_PEERS) {
            peers.values().removeIf(p -> {
                if (now - p.heardAt < IDLE_MS) return false;
                shut(p);
                return true;
            });
            if (peers.size() >= MAX_PEERS) return null;
        }
        DatagramChannel c = DatagramChannel.open();
        try {
            c.bind(new InetSocketAddress(lan, 0));
            c.connect(to);
            c.configureBlocking(false);
            Peer p = new Peer(from, c);
            c.register(selector, SelectionKey.OP_READ, p);
            peers.put(from, p);
            return p;
        } catch (IOException e) {
            c.close();
            return null;
        }
    }

    /** A STUN connection check for this session: its name, and its signature over everything before it (RFC 8489 14.5). */
    private boolean signed(byte[] b, int n) {
        byte[] want = user;
        if (want == null || n < 20 + 4 + want.length + 4 + SHA1 || u16(b, 0) != 0x0001 || u16(b, 2) != n - 20
                || (u16(b, 4) << 16 | u16(b, 6)) != COOKIE) return false;
        boolean named = false;
        for (int at = 20; at + 4 <= n; ) {
            int type = u16(b, at), len = u16(b, at + 2);
            if (at + 4 + len > n) return false;
            if (type == USERNAME) {
                if (len != want.length || !Arrays.equals(b, at + 4, at + 4 + len, want, 0, len)) return false;
                named = true;
            } else if (type == INTEGRITY) {
                if (!named || len != SHA1) return false;
                mac.update(b, 0, 2);
                int upTo = at + 4 + SHA1 - 20; // the length as it was when it was signed
                mac.update((byte) (upTo >> 8));
                mac.update((byte) upTo);
                mac.update(b, 4, at - 4);
                return MessageDigest.isEqual(mac.doFinal(), Arrays.copyOfRange(b, at + 4, at + 4 + SHA1));
            }
            at += 4 + (len + 3 & ~3);
        }
        return false;
    }

    private static int u16(byte[] b, int at) { return (b[at] & 0xff) << 8 | b[at + 1] & 0xff; }
}
