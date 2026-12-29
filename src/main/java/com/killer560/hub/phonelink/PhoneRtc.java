package com.killer560.hub.phonelink;

import com.killer560.hub.util.BoundedDownload;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.Platform;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/**
 * The direct line between this PC and a phone (webrtc-java, Apache 2.0), fetched when the player first lets a phone play: it is 10 MB, most of
 * it native, and not part of the mod jar. Pinned by SHA-256, kept once per PC beside the pairings, never loaded when it does not match.
 *
 * <p>{@link Line}'s one implementation is compiled against the library but defined by the loader made here, so no other class may name it.
 */
public final class PhoneRtc {

    /** What a log may say of an address: "host4", "srflx6". -private is an IPv6 address that does not reach the internet. */
    public static String kind(String type, String address) {
        String a = address == null ? "" : address.toLowerCase(java.util.Locale.ROOT);
        return (type.matches("host|srflx|prflx|relay") ? type : "other") + (a.isEmpty() || a.endsWith(".local") ? "-hidden" : !a.contains(":") ? "4"
                : a.matches("f[cd].*") ? "6-private" : "6");
    }

    /** One connection. Its own native threads call {@link Events}. */
    public interface Line {
        /** Makes the offer; {@link Events#gathered} follows. */
        void offer();

        /** The finished offer, once; null before there is one and after it was given out. */
        String localOffer();

        void answer(String sdp);

        /** One of the phone's addresses that was found after its answer. */
        void candidate(String mid, int index, String candidate);

        /** A picture, top row first, R G B A. Never on the render thread. */
        void frame(ByteBuffer rgba, int w, int h) throws Exception;

        /** To the phone. @return whether it went out */
        boolean send(String text);

        void stats(Consumer<String> out);

        /** The library's numbers about the picture and the way it takes, by their WebRTC names. */
        void numbers(Consumer<java.util.Map<String, Object>> out);

        /** Tries once, with a few packets, whether the way carries {@code more} bit/s. @param room what it is thought to carry now */
        void seek(int room, int more);

        /** A picture that was made smaller has its full size again at once, not one size after the other. */
        void full();

        /** The ways to the phone that are looked at now, each as its name and {kinds of the two addresses, asked, answered, asked by the phone}. */
        void ways(java.util.function.BiConsumer<String, Object[]> out);

        void close();
    }

    public interface Events {
        /** This PC knows its public address. */
        void found();

        /** How far the two ends are with trying each other. */
        void trying(String state);

        void gathered();

        void up();

        void down();

        void heard(String text);

        void failed(String why);
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");
    private static final String VERSION = "1.0.2", BASE = "https://repo1.maven.org/maven2/dev/onvoid/webrtc/webrtc-java/" + VERSION + "/";
    private static final String JAR = "webrtc-java-" + VERSION + ".jar", NATIVES = "webrtc-java-" + VERSION + "-windows-x86_64.jar",
            DLL = "webrtc-java-windows-x86_64.dll";
    private static final String JAR_SHA = "a4e2ef7b86baa8903b701ddbc889fbab246d48d6a3a7164c1c96db32787a6468", NATIVES_SHA = "8a8107f184e5ef6ca39e523b6207fbef99a32d5fc296e8befc1a72e8204ad25d", DLL_SHA = "d9c2130bca05d7342eab6a206d76c3698198514bc29dcaba226576de99f3b2b2";
    private static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final String IMPL = "com.killer560.hub.phonelink.rtc.RtcLine";
    private static final String[] STUN = {"stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302"};

    public static final boolean SUPPORTED = Platform.isWindows() && System.getProperty("os.arch", "").matches("amd64|x86_64");

    private static Class<?> impl;

    private PhoneRtc() {
    }

    public static boolean cached(Path dir) { return Files.isRegularFile(dir.resolve(DLL)) && Files.isRegularFile(dir.resolve(JAR)); }

    /** Downloads what is missing, checks it and loads it. Blocking: never on the render thread or the link's. */
    static synchronized void load(Path dir) throws IOException {
        if (impl != null) return;
        if (!SUPPORTED) throw new IOException("this needs Windows on a 64-bit Intel or AMD processor");
        Files.createDirectories(dir);
        Path jar = dir.resolve(JAR), dll = dir.resolve(DLL);
        if (!JAR_SHA.equals(sha(jar))) fetch(JAR, JAR_SHA, jar);
        if (!DLL_SHA.equals(sha(dll))) {
            Path natives = dir.resolve(NATIVES);
            fetch(NATIVES, NATIVES_SHA, natives);
            Path part = dir.resolve(DLL + ".part");
            try (ZipFile zip = new ZipFile(natives.toFile()); InputStream in = zip.getInputStream(zip.getEntry(DLL))) {
                Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(part, dll, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(natives);
            if (!DLL_SHA.equals(sha(dll))) throw new IOException("the unpacked file does not match");
        }
        // Without it the library would unpack its 23 MB into a new temporary folder at every start.
        System.setProperty("webrtc.java.library.dir", dir.toAbsolutePath().toString());
        URLClassLoader loader = new URLClassLoader("killer560smod-rtc", new URL[]{jar.toUri().toURL()}, PhoneRtc.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith(IMPL)) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c != null) return c;
                    try (InputStream in = PhoneRtc.class.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
                        if (in == null) throw new ClassNotFoundException(name);
                        byte[] b = in.readAllBytes();
                        return defineClass(name, b, 0, b.length);
                    } catch (IOException e) {
                        throw new ClassNotFoundException(name, e);
                    }
                }
            }
        };
        try {
            Class<?> c = Class.forName(IMPL, true, loader);
            Class.forName("dev.onvoid.webrtc.PeerConnectionFactory", true, loader); // the native part fails here, not at the first call
            impl = c;
        } catch (ReflectiveOperationException | LinkageError e) {
            loader.close();
            throw new IOException("it could not be loaded: " + e, e);
        }
    }

    static Line open(int bitrate, int fps, Events events) throws IOException {
        try {
            return (Line) impl.getConstructor(String[].class, int.class, int.class, Events.class).newInstance(STUN, bitrate, fps, events);
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IOException("the line could not be opened: " + (e.getCause() == null ? e : e.getCause()), e);
        }
    }

    private static void fetch(String name, String sha, Path to) throws IOException {
        String url = ModNet.url("maven-central", BASE + name);
        LOGGER.info("[PhoneApp] downloading {}", url);
        Path part = to.resolveSibling(name + ".part");
        try {
            URLConnection conn = ModNet.open(url);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(60_000);
            if (conn instanceof HttpURLConnection http && http.getResponseCode() != 200) throw new IOException("HTTP " + http.getResponseCode());
            try (InputStream in = conn.getInputStream()) {
                BoundedDownload.toFile(in, part, MAX_BYTES, "phone line download", done -> { });
            }
            if (!sha.equals(sha(part))) throw new IOException("the downloaded file does not match and was thrown away");
            Files.move(part, to, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static String sha(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return null;
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65_536];
            for (int n; (n = in.read(buf)) > 0; ) d.update(buf, 0, n);
            return HexFormat.of().formatHex(d.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
