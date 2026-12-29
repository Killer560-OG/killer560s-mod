package com.killer560.hub.phonelink;

import com.google.common.net.InetAddresses;
import com.killer560.hub.util.Igd;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Open a Router Port: one UDP port of the home router, for as long as one phone's direct line is tried or stands, for networks that give the
 * phone another door for every connection. It leads to a {@link PhoneGuard} on this PC and nowhere else.
 *
 * <p>The router is asked for a lease of two minutes that is renewed every 45 s while the phone comes in by it, so it closes by itself when
 * the game dies. A port is taken only when the router says it is free, and touched again only while the router still says it is ours. A
 * router that does not confirm a short lease when asked again gets its port taken away at once. A note on the disk stands for every port
 * the router may hold and goes only once the router said the port is gone. The outside address is never logged.
 *
 * <p>A test client asks only the stand-in router named by {@link #TEST}.
 */
final class PhonePort {

    static final String TEST = "killer560.phoneport.gateway";
    private static final int LEASE_S = 120, LONGEST_S = 180, RENEW_S = 45, TRIES = 4, QUIET_MS = 30_000;
    /** A request the router was still busy with may take effect after its answer was given up; how often it is looked at again; how long the game waits at its end. */
    private static final int SETTLE_MS = 15_000, SETTLES = 4, EXIT_S = 10;
    private static final long OLD_MS = 24 * 3_600_000L;
    private static final String NAME = "killer560smod phone ";
    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ScheduledExecutorService ROUTER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-phoneport");
        t.setDaemon(true);
        return t;
    });

    /** The one port of this game. */
    private static volatile PhonePort open;
    private static boolean hooked;
    /** What came of the last one, for the card; never an address. */
    private static volatile String said = "";

    /** Done when it is known whether there is a port. */
    final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final byte[] mark = new byte[4];
    private volatile String why = "it did not answer";
    private volatile PhoneGuard guard;
    private volatile String outside;
    private volatile boolean closed;
    private InetAddress lan;
    private Igd router;
    /** The outside port while the router may hold it for us, else 0. */
    private int port;
    /** Whether the router showed the entry as ours after it was made. */
    private boolean confirmed;
    private ScheduledFuture<?> renewal;

    /** For the log: the numbers of the router's last answers, an error or the seconds of a lease. */
    private final StringBuilder numbers = new StringBuilder();

    private PhonePort() { RANDOM.nextBytes(mark); }

    /** A port for one phone's line, or null while another phone has it. One that is just being given back does not count: its end comes first. */
    static synchronized PhonePort ask() {
        if (open != null && !open.closed) return null;
        PhonePort p = open = new PhonePort();
        if (!hooked) {
            hooked = true;
            Runtime.getRuntime().addShutdownHook(new Thread(PhonePort::exit, "killer560smod-phoneport-exit"));
        }
        ROUTER.execute(() -> {
            try {
                if (!p.closed) p.map();
            } catch (Throwable e) { // whatever it was, the port is given back and the phone gets an answer
                p.why = "it did not answer (" + e.getClass().getSimpleName() + ")";
            }
            boolean ended = p.closed;
            if (p.outside == null || ended) p.shut();
            LOGGER.info("[PhoneApp] router port: {};{}", p.state(), p.numbers.isEmpty() ? " no number from it" : p.numbers);
            p.ready.complete(null);
            if (!ended) tell(p.outside != null ? "open" : "not used, " + p.why);
        });
        return p;
    }

    /** The router's thread finishes what it is at, then gives the port back; a router that hangs is not waited for, the note is there. */
    private static void exit() {
        PhonePort last = open;
        if (last == null) return;
        last.close();
        CompletableFuture<Void> done = new CompletableFuture<>();
        ROUTER.execute(() -> done.complete(null));
        try {
            done.get(EXIT_S, TimeUnit.SECONDS);
        } catch (Exception e) {
            // the next start looks after it
        }
    }

    private static void tell(String what) {
        if (what.equals(said)) return;
        said = what;
        PhoneApp.changed();
    }

    static String said() { return said; }

    /** For the log and the phone: never an address. */
    String state() { return outside == null ? why : closed ? "closed" : "open"; }

    boolean isOpen() { return outside != null && !closed; }

    static void closeAny() {
        PhonePort p = open;
        if (p != null) p.close();
    }

    /** No packet comes in from here on; the router is told next. */
    void close() {
        closed = true;
        PhoneGuard g = guard;
        if (g != null) g.close();
        ROUTER.execute(this::shut);
    }

    // ---- the offer and the answer ------------------------------------------------------------------------------------------

    /** The offer with this port as one more address of this PC. */
    String into(String sdp) {
        if (!isOpen()) return sdp;
        Matcher m = Pattern.compile("(?m)^a=candidate:\\S+ 1 udp \\d+ " + Pattern.quote(lan.getHostAddress()) + " \\d+ typ host.*\\R").matcher(sdp);
        return m.find() ? sdp.substring(0, m.end()) + "a=candidate:560 1 udp 1677729535 " + outside + " typ srflx raddr 0.0.0.0 rport 0\r\n" + sdp.substring(m.end()) : sdp;
    }

    /** The phone's answer is here: its packets may pass, nobody else's. */
    void let(String offer, String answer) {
        PhoneGuard g = guard;
        String ours = attribute(offer, "ice-ufrag"), its = attribute(answer, "ice-ufrag"), password = attribute(offer, "ice-pwd");
        Matcher m = Pattern.compile("(?m)^a=candidate:\\S+ 1 udp \\d+ " + Pattern.quote(lan.getHostAddress()) + " (\\d+) typ host").matcher(offer);
        if (g == null || ours == null || its == null || password == null || !m.find()) return;
        try {
            g.let(ours + ":" + its, password, new InetSocketAddress(lan, Integer.parseInt(m.group(1))));
        } catch (java.security.GeneralSecurityException e) {
            close();
        }
    }

    private static String attribute(String sdp, String name) {
        Matcher m = Pattern.compile("(?m)^a=" + name + ":(\\S+)").matcher(sdp);
        return m.find() ? m.group(1) : null;
    }

    // ---- the router --------------------------------------------------------------------------------------------------------

    private static Igd find(InetAddress lan) throws Exception {
        String test = System.getProperty(TEST);
        InetSocketAddress target;
        InetAddress only;
        if (test != null) {
            int c = test.lastIndexOf(':');
            target = new InetSocketAddress(test.substring(0, c), Integer.parseInt(test.substring(c + 1)));
            only = target.getAddress();
        } else {
            if (ModNet.offline() || System.getProperty("fabric.client.gametest") != null) return null;
            only = gateway(lan);
            if (only == null) return null;
            target = new InetSocketAddress("239.255.255.250", 1900);
        }
        String at = Igd.search(target, only);
        return at == null ? null : Igd.describe(at);
    }

    /** The default gateway behind {@code lan}, when it is a private address: Java does not know it, Windows' own table does. */
    private static InetAddress gateway(InetAddress lan) throws Exception {
        String windows = System.getenv("SystemRoot");
        if (windows == null) return null;
        Process p = new ProcessBuilder(Path.of(windows, "System32", "route.exe").toString(), "print", "-4", "0.0.0.0").redirectErrorStream(true).start();
        CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS).execute(p::destroyForcibly);
        String table = new String(p.getInputStream().readNBytes(64 * 1024), StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("(?m)^\\s*0\\.0\\.0\\.0\\s+0\\.0\\.0\\.0\\s+([\\d.]+)\\s+" + Pattern.quote(lan.getHostAddress()) + "\\s").matcher(table);
        if (!m.find() || !InetAddresses.isInetAddress(m.group(1))) return null;
        InetAddress g = InetAddresses.forString(m.group(1));
        return g.isSiteLocalAddress() ? g : null;
    }

    private static InetAddress lan() throws IOException {
        return Igd.localFor(InetAddress.getByName("192.0.2.1")); // TEST-NET: picks the default route, sends nothing
    }

    /** {@link #ROUTER} only. */
    private void map() throws Exception {
        lan = lan();
        if (!(lan instanceof Inet4Address) || !lan.isSiteLocalAddress()) {
            why = "this PC has no home network address";
            return;
        }
        router = find(lan);
        if (router == null) {
            why = "it does not offer it (UPnP)";
            return;
        }
        String[] r = heard("address", router.soap("GetExternalIPAddress", ""));
        String ip = r[0] == null ? null : Igd.tag(r[0], "NewExternalIPAddress");
        if (ip == null || !InetAddresses.isInetAddress(ip.trim())) {
            why = "it does not know its own address";
            return;
        }
        if (closed) return;
        InetAddress a = InetAddresses.forString(ip.trim());
        if (!(a instanceof Inet4Address) || a.isAnyLocalAddress() || a.isMulticastAddress() || Igd.carrierNat(a)
                || (a.isSiteLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()) && System.getProperty(TEST) == null) {
            why = "it is itself behind another network";
            return;
        }
        if (closed) return;
        guard = new PhoneGuard(lan);
        for (int i = 0; i < TRIES && !closed; i++) {
            int p = 30_000 + RANDOM.nextInt(35_000);
            Entry e = entry(p);
            if (e == null) {
                why = "it does not say which ports are taken";
                return;
            }
            if (e != Entry.NONE) {
                why = "every port it was asked for is taken";
                continue;
            }
            if (closed) return;
            port = p;
            remember(name());
            String[] added = add();
            if (added[0] == null) {
                why = added[1].startsWith("error 725") ? "it only opens ports for good" : "it refused (" + number(added[1]) + ")";
                if (!added[1].startsWith("error ")) return; // not the router's own no: it may have opened it
                port = 0;
                forget(p);
                if (added[1].startsWith("error 718")) continue;
                return;
            }
            Entry now = entry(p);
            confirmed = now != null && mine(now);
            if (!confirmed || now.lease < 1 || now.lease > LONGEST_S) {
                why = !confirmed ? "it does not show what it opened" : now.lease < 0 ? "it does not say when it closes a port"
                        : now.lease == 0 ? "it only opens ports for good" : "it keeps ports open too long";
                return; // shut() follows and takes it away
            }
            if (!now.name.equals(name())) remember(now.name);
            outside = a.getHostAddress() + " " + p;
            renewal = ROUTER.scheduleWithFixedDelay(this::renew, RENEW_S, RENEW_S, TimeUnit.SECONDS);
            return;
        }
    }

    /** The number alone: the router's own words may hold an address. */
    private static String number(String error) {
        Matcher m = Pattern.compile("(?:error|HTTP) \\d{1,5}").matcher(error);
        return m.lookingAt() ? m.group() : "no reason";
    }

    /** What the router has at one outside UDP port. {@code lease} -1: it does not say. */
    private record Entry(String client, String inside, String name, long lease) {
        private static final Entry NONE = new Entry("", "", "", 0);
    }

    /** {@link Entry#NONE} when the port is free, null when the router gives no clear answer. */
    private Entry entry(int p) throws IOException {
        String[] r = heard("look", router.soap("GetSpecificPortMappingEntry", where(p)));
        Entry e = entry(r);
        if (r[0] != null) numbers.append(e == null ? " unclear" : " taken" + (mine(e) ? " by us" : "") + " lease " + e.lease);
        return e;
    }

    /** Keeps the number of a refusal for the log. */
    private String[] heard(String what, String[] r) {
        if (numbers.length() > 300) numbers.setLength(0);
        numbers.append(' ').append(what).append(':');
        numbers.append(r[0] == null ? " " + number(r[1]) : " ok");
        return r;
    }

    private static Entry entry(Igd router, int p) throws IOException { return entry(router.soap("GetSpecificPortMappingEntry", where(p))); }

    private static Entry entry(String[] r) {
        if (r[0] == null) return r[1].startsWith("error 714") ? Entry.NONE : null;
        String client = Igd.tag(r[0], "NewInternalClient"), inside = Igd.tag(r[0], "NewInternalPort"), name = Igd.tag(r[0], "NewPortMappingDescription"),
                lease = Igd.tag(r[0], "NewLeaseDuration");
        if (client == null || inside == null) return null;
        return new Entry(client.trim(), inside.trim(), name == null ? "" : name.trim(),
                lease == null || !lease.trim().matches("\\d{1,9}") ? -1 : Long.parseLong(lease.trim()));
    }

    /** Ours: this PC and the socket held for it. The name does not count, a router may cut it. */
    private boolean mine(Entry e) { return e != Entry.NONE && e.client.equals(lan.getHostAddress()) && e.inside.equals(String.valueOf(guard.port())); }

    private String name() { return NAME + HexFormat.of().formatHex(mark); }

    private static String where(int p) {
        return "<NewRemoteHost></NewRemoteHost><NewExternalPort>" + p + "</NewExternalPort><NewProtocol>UDP</NewProtocol>";
    }

    private String[] add() throws IOException {
        return heard("open", router.soap("AddPortMapping", where(port) + "<NewInternalPort>" + guard.port() + "</NewInternalPort><NewInternalClient>" + lan.getHostAddress()
                + "</NewInternalClient><NewEnabled>1</NewEnabled><NewPortMappingDescription>" + name() + "</NewPortMappingDescription><NewLeaseDuration>"
                + LEASE_S + "</NewLeaseDuration>"));
    }

    /** {@link #ROUTER} only. */
    private synchronized void renew() {
        if (closed || port == 0) return;
        if (!guard.usedWithin(QUIET_MS)) {
            LOGGER.info("[PhoneApp] router port: the phone does not come in by it");
            close();
            return;
        }
        try {
            Entry e = entry(port);
            if (e != null && e != Entry.NONE && !mine(e)) {
                notOurs();
                close();
            } else if (e != null) {
                String[] again = add();
                if (again[0] == null) LOGGER.info("[PhoneApp] router port: not renewed;{}", numbers);
                Entry now = entry(port);
                if (now != null && mine(now) && (now.lease < 1 || now.lease > LONGEST_S)) {
                    why = "it does not keep to a short time";
                    tell("not used, " + why);
                    close();
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.info("[PhoneApp] router port: not renewed ({})", e.getClass().getSimpleName());
        }
    }

    private void notOurs() {
        LOGGER.info("[PhoneApp] router port: someone else has it now, left alone");
        forget(port);
        port = 0;
    }

    /** {@link #ROUTER} only: after whatever was asked before. */
    private synchronized void shut() {
        closed = true;
        if (guard != null) guard.close();
        if (renewal != null) renewal.cancel(false);
        if (port != 0) {
            boolean gone = false;
            try {
                Entry e = entry(port);
                if (e != null && e != Entry.NONE && !mine(e)) {
                    notOurs();
                    gone = true;
                } else {
                    // Free although it was never seen open: the router may still be at it, so that is no proof.
                    if (!confirmed || e != null && e != Entry.NONE) heard("close", router.soap("DeletePortMapping", where(port)));
                    gone = (confirmed || e != Entry.NONE) && entry(port) == Entry.NONE;
                }
            } catch (IOException | RuntimeException e) {
                // looked at again
            }
            if (gone && port != 0) {
                forget(port);
                LOGGER.info("[PhoneApp] router port closed");
            } else if (!gone) {
                LOGGER.warn("[PhoneApp] router port: the router did not say that it is closed; looked at again;{}", numbers);
                again(note(port), SETTLES);
            }
            port = 0;
        }
        if (said.equals("open")) tell("");
        synchronized (PhonePort.class) {
            if (open == this) open = null;
        }
    }

    // ---- what is left ------------------------------------------------------------------------------------------------------

    private static final Pattern NOTE = Pattern.compile("port-(\\d+)-(\\d+)-\\d+\\.txt");

    /** "port-(process)-(its start)-(outside port).txt": outside port, inside port, this PC's home address, the name as the router shows it. */
    private static Path note(int p) {
        ProcessHandle me = ProcessHandle.current();
        return dir().resolve("port-" + me.pid() + "-" + started(me) + "-" + p + ".txt");
    }

    private static Path dir() { return PhoneStore.library().getParent(); }

    private static long started(ProcessHandle h) { return h.info().startInstant().map(Instant::toEpochMilli).orElse(0L); }

    private void remember(String name) throws IOException {
        Files.createDirectories(dir());
        Files.writeString(note(port), port + " " + guard.port() + " " + lan.getHostAddress() + " " + name);
    }

    private static void forget(int p) { forget(note(p)); }

    private static void forget(Path f) {
        try {
            Files.deleteIfExists(f);
        } catch (IOException e) {
            // looked at again at the next start
        }
    }

    /** Looks after the ports of games that ended without doing so. Talks to the router only when there is such a note. Any thread but the render one. */
    static void sweep() {
        List<Path> left = new ArrayList<>();
        try (var all = Files.list(dir())) {
            all.filter(f -> {
                Matcher m = NOTE.matcher(f.getFileName().toString());
                return m.matches() && ProcessHandle.of(Long.parseLong(m.group(1))).filter(h -> started(h) == Long.parseLong(m.group(2))).isEmpty();
            }).forEach(left::add);
        } catch (IOException | RuntimeException e) {
            return; // nothing was ever kept there
        }
        for (Path f : left) ROUTER.execute(() -> settle(f, SETTLES));
    }

    private static void again(Path f, int tries) {
        if (tries > 0) ROUTER.schedule(() -> settle(f, tries - 1), SETTLE_MS, TimeUnit.MILLISECONDS);
    }

    /** Takes the port of a note away. The note stays until the router says that the port is free or another's; after a day it means nothing. */
    private static void settle(Path f, int tries) {
        try {
            if (!Files.exists(f)) return;
            long age = System.currentTimeMillis() - Files.getLastModifiedTime(f).toMillis();
            String[] w = Files.readString(f).split(" ", 4);
            InetAddress lan = lan();
            Igd router = w.length == 4 && lan.getHostAddress().equals(w[2]) ? find(lan) : null;
            Entry e = router == null ? null : entry(router, Integer.parseInt(w[0]));
            boolean taken = e != null && ours(e, w);
            if (taken) {
                router.soap("DeletePortMapping", where(Integer.parseInt(w[0])));
                e = entry(router, Integer.parseInt(w[0]));
            }
            if (e != null && !ours(e, w) && (taken || e != Entry.NONE || age > SETTLE_MS) || age > OLD_MS || w.length != 4) {
                forget(f);
                LOGGER.info("[PhoneApp] router port left before: gone");
                return;
            }
            LOGGER.info("[PhoneApp] router port left before: not known to be gone yet");
        } catch (Exception e) {
            LOGGER.info("[PhoneApp] router port left before: not looked at ({})", e.getClass().getSimpleName());
        }
        again(f, tries);
    }

    private static boolean ours(Entry e, String[] note) {
        return e != Entry.NONE && e.client.equals(note[2]) && e.inside.equals(note[1]) && note[3].startsWith(e.name);
    }

    /** {dropped, let through} of the open port, or null. */
    static long[] countsForTest() {
        PhonePort p = open;
        PhoneGuard g = p == null ? null : p.guard;
        return g == null ? null : new long[]{g.dropped(), g.passed()};
    }
}
