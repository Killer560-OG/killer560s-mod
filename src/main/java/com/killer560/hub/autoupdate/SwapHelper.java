package com.killer560.hub.autoupdate;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Auto Update's installer: a separate tiny Java process, started as the game closes, that waits for the game to exit and swaps the mod jar in {@code mods/}.
 * STANDALONE ON PURPOSE: {@link AutoUpdateFeature} runs this one class file from the staging folder (the mod jar would stay open), so JDK only, no nested classes, outside every mixin package.
 * Order, so mods/ holds exactly one whole jar even if this process is killed or the PC goes off at any step: wait for the parent PID; take {@code swap.lock}; copy the old jar to {@code previous.jar.bak}; write the staged jar to {@code mods/<name>.part}; rename it OVER the old jar (retry 30 s), then to its new name.
 * Then look a few times: a jar removed or changed since (an antivirus, say) gets the previous one put back, once (exit 7).
 * Args: {@code <parent pid> <old jar> <staged new jar> <staging dir> <sha256>}; log {@code swap.log}; exit 0 = swapped.
 * The staged jar is read once: the bytes written to mods/ are the ones whose SHA-256 was compared (exit 6 = another jar, deleted).
 */
public final class SwapHelper {

    private static Path log;

    private SwapHelper() {
    }

    public static void main(String[] args) {
        if (args.length != 5) {
            System.err.println("usage: SwapHelper <parent pid> <old jar> <new jar> <staging dir> <sha256>");
            System.exit(64);
            return;
        }
        Path staging = Path.of(args[3]).toAbsolutePath();
        log = staging.resolve("swap.log");
        int code;
        try {
            code = run(Long.parseLong(args[0]), Path.of(args[1]).toAbsolutePath(), Path.of(args[2]).toAbsolutePath(),
                    staging, args[4]);
        } catch (Throwable t) {
            log("failed: " + t);
            code = 70;
        }
        log("exit " + code);
        System.exit(code);
    }

    static int run(long parentPid, Path oldJar, Path newJar, Path staging, String sha256) throws Exception {
        log("start: parent " + parentPid + ", old " + oldJar + ", new " + newJar);
        Optional<ProcessHandle> parent = ProcessHandle.of(parentPid);
        if (parent.isPresent() && parent.get().isAlive()) {
            log("waiting for parent " + parentPid + " to exit");
            // Polled rather than onExit(): onExit completes through the common ForkJoinPool, and a busy or blocked
            // pool would leave this waiting long after the game has gone.
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(30);
            while (parent.get().isAlive()) {
                if (System.nanoTime() > deadline) {
                    log("parent still running after 30 minutes - nothing changed");
                    return 2;
                }
                Thread.sleep(250);
            }
        }
        log("parent " + parentPid + " has exited");

        // Two games closed together start two of these: the second waits, then sees what the first did.
        try (FileChannel lock = FileChannel.open(staging.resolve("swap.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE)) {
            lock.lock();
            return swap(oldJar, newJar, staging, sha256);
        }
    }

    private static int swap(Path oldJar, Path newJar, Path staging, String sha256) throws Exception {
        Path mods = oldJar.getParent();
        String newName = newJar.getFileName().toString();
        Path dest = mods.resolve(newName);
        if (!Files.isRegularFile(newJar)) {
            log("staged jar missing - nothing changed");
            return 3;
        }
        if (!Files.isRegularFile(oldJar)) {
            log("old jar missing - nothing changed");
            return 3;
        }
        if (!dest.equals(oldJar) && Files.exists(dest)) {
            log(dest + " already exists and is not the old jar - nothing changed");
            return 3;
        }

        byte[] jar = Files.readAllBytes(newJar);
        if (!hash(jar).equals(sha256)) {
            log("refused: the staged jar is not the one that was checked - deleted, nothing changed");
            Files.deleteIfExists(newJar);
            Files.deleteIfExists(staging.resolve("staged.json"));
            return 6;
        }
        Path backup = staging.resolve("previous.jar.bak");
        byte[] old = Files.readAllBytes(oldJar);
        if (!hash(old).equals(sha256)) {
            write(backup, old);
        }
        Path part = mods.resolve(newName + ".part");
        write(part, jar);
        if (!replace(part, oldJar)) {
            Files.deleteIfExists(part);
            log("could not replace the old jar - nothing changed");
            return 4;
        }
        if (!dest.equals(oldJar)) {
            try {
                Files.move(oldJar, dest);
            } catch (IOException e) {
                log("could not rename the new jar (" + e + ") - it keeps the old name");
                dest = oldJar;
            }
        }
        log("swapped: " + oldJar.getFileName() + " -> " + dest.getFileName());

        // Nothing in the game can restore a jar that is gone, so this process stays to see that it is still there.
        for (int wait = 1; wait <= 3; wait++) {
            Thread.sleep(wait * 1000L);
            String state = state(dest, sha256);
            if (state == null) {
                continue;
            }
            if (state.equals("removed") && count(mods) > 0) {
                log(dest.getFileName() + " was removed, but mods/ holds another mod jar - left alone");
                return 0;
            }
            log("WARNING: " + dest.getFileName() + " was " + state + " after the install (an antivirus or another program?)"
                    + " - putting the previous jar back, once");
            write(part, old);
            if (!replace(part, oldJar)) {
                log("could not put the previous jar back; it is at " + backup);
                return 8;
            }
            if (!dest.equals(oldJar)) {
                Files.deleteIfExists(dest);
            }
            log("the previous jar is back: " + oldJar.getFileName());
            return 7;
        }

        // The swap is done; a failure in the tidying below must not turn it into "failed" (exit 70).
        try {
            Files.deleteIfExists(newJar);
            Path staged = staging.resolve("staged.json");
            if (Files.exists(staged)) {
                Files.move(staged, staging.resolve("installed.json"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log("swapped, but could not tidy the staging folder: " + e);
        }
        log("mod jars in mods/ now: " + count(mods));
        return 0;
    }

    /** Null while {@code jar} is there with the hash, or cannot be read just now; else what happened to it. */
    private static String state(Path jar, String sha256) throws Exception {
        if (Files.notExists(jar)) {
            return "removed";
        }
        try {
            return hash(Files.readAllBytes(jar)).equals(sha256) ? null : "changed";
        } catch (IOException e) {
            log("could not read " + jar.getFileName() + ": " + e);
            return null;
        }
    }

    private static int count(Path mods) throws IOException {
        int count = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(mods, "killer560smod*.jar")) {
            for (Path p : ds) {
                count++;
            }
        }
        return count;
    }

    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /** Written through to the disk, so a power cut after the rename does not leave an empty file under the jar's name. */
    private static void write(Path file, byte[] bytes) throws IOException {
        Files.write(file, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE,
                StandardOpenOption.SYNC);
    }

    /** One rename over {@code target}, so there is no moment without a jar; retries for 30 s while it is in use. */
    private static boolean replace(Path from, Path target) throws InterruptedException {
        for (int i = 0; i < 60; i++) {
            try {
                Files.move(from, target, StandardCopyOption.ATOMIC_MOVE);
                return true;
            } catch (IOException e) {
                if (i == 0) {
                    log("jar busy (" + e + "), retrying for 30 s");
                }
                Thread.sleep(500);
            }
        }
        return false;
    }

    private static void log(String line) {
        String s = LocalDateTime.now() + " [SwapHelper] " + line + System.lineSeparator();
        System.out.print(s);
        try {
            if (log != null) {
                Files.writeString(log, s, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException ignored) {
        }
    }
}
