import com.killer560.hub.util.Platform;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Standalone check of the OS logic with faked os.name values and of the compiled classes (cross-platform-launchers).
 * Usage: tools/platform-check/run.sh [classes dir]. Exit 1 on any failure.
 */
public final class PlatformCheck {
    private static int failed;

    private static void eq(Object got, Object want, String what) {
        if (!want.equals(got)) {
            failed++;
            System.out.println("FAIL " + what + ": got " + got + " want " + want);
        }
    }

    public static void main(String[] args) throws IOException {
        for (String os : List.of("Windows 11", "Windows Server 2022", "Windows 10")) {
            eq(Platform.windows(os), true, os + " is windows");
            eq(Platform.mac(os), false, os + " is not mac");
        }
        for (String os : List.of("Mac OS X", "macOS")) {
            eq(Platform.mac(os), true, os + " is mac");
            eq(Platform.windows(os), false, os + " is not windows");
        }
        // "Darwin" contains "win": a contains("win") test would call it Windows.
        eq(Platform.windows("Darwin"), false, "Darwin is not windows");
        for (String os : List.of("Linux", "FreeBSD", "SunOS")) {
            eq(Platform.windows(os) || Platform.mac(os), false, os + " is neither");
        }
        String home = "C:\\Users\\a";
        String roaming = home + "\\AppData\\Roaming";
        eq(Platform.dataHome("Windows 11", home, roaming, null), Path.of(roaming), "windows data home");
        eq(Platform.dataHome("Windows 11", home, null, null), Path.of(home), "windows without APPDATA");
        eq(Platform.dataHome("Mac OS X", "/Users/a", null, null), Path.of("/Users/a", "Library", "Application Support"), "mac data home");
        eq(Platform.dataHome("Linux", "/home/a", null, null), Path.of("/home/a", ".local", "share"), "linux data home");
        eq(Platform.dataHome("Linux", "/home/a", null, "/data"), Path.of("/data"), "linux XDG_DATA_HOME");
        eq(Platform.dataHome("Linux", "/home/a", null, " "), Path.of("/home/a", ".local", "share"), "blank XDG_DATA_HOME");

        if (args.length > 0) scanClasses(Path.of(args[0]));
        System.out.println(failed == 0 ? "platform-check: all passed" : "platform-check: " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }

    /** No class carries an absolute drive path except the two Windows-only fallbacks (installed program folders). */
    private static void scanClasses(Path root) throws IOException {
        Pattern abs = Pattern.compile("[A-Za-z]:\\\\(Users|Program|Windows|km|kmtest)");
        Set<String> allowed = Set.of("shorts/BrowserLauncher.class", "util/HiddenProcess.class");
        int scanned = 0;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".class")).toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                String text = new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1);
                scanned++;
                if (abs.matcher(text).find() && allowed.stream().noneMatch(rel::endsWith)) {
                    failed++;
                    System.out.println("FAIL absolute Windows path in " + rel);
                }
            }
        }
        eq(scanned > 1000, true, "scanned the classes (" + scanned + ")");
    }
}
