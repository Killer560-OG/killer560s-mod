package com.killer560.hub.autoupdate;

import java.io.IOException;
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
 * Order, so mods/ never holds two copies nor none for longer than a rename: wait for the parent PID; copy the staged jar to {@code mods/<name>.part}; move the old jar to {@code previous.jar.bak} (retry 30 s); rename the .part (else restore the old jar); rename staged.json to installed.json.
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
        if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar)).equals(sha256)) {
            log("refused: the staged jar is not the one that was checked - deleted, nothing changed");
            Files.deleteIfExists(newJar);
            Files.deleteIfExists(staging.resolve("staged.json"));
            return 6;
        }
        Path part = mods.resolve(newName + ".part");
        Files.write(part, jar);

        Path backup = staging.resolve("previous.jar.bak");
        boolean moved = false;
        for (int i = 0; i < 60 && !moved; i++) {
            try {
                Files.move(oldJar, backup, StandardCopyOption.REPLACE_EXISTING);
                moved = true;
            } catch (IOException e) {
                if (i == 0) {
                    log("old jar busy (" + e + "), retrying for 30 s");
                }
                Thread.sleep(500);
            }
        }
        if (!moved) {
            Files.deleteIfExists(part);
            log("could not move the old jar out of mods/ - nothing changed");
            return 4;
        }

        try {
            try {
                Files.move(part, dest, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomic) {
                Files.move(part, dest);
            }
        } catch (IOException e) {
            log("could not put the new jar in place (" + e + ") - restoring the old jar");
            Files.deleteIfExists(dest);
            Files.move(backup, oldJar, StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(part);
            return 5;
        }
        log("swapped: " + oldJar.getFileName() + " -> " + newName);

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
        int count = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(mods, "killer560smod*.jar")) {
            for (Path p : ds) {
                count++;
            }
        }
        log("mod jars in mods/ now: " + count);
        return 0;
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
