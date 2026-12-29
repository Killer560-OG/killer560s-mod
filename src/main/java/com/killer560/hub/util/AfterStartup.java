package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Background work with nothing to wait for at startup (the room library read, AP3's planner warm-up), started once the
 * game has finished loading instead of alongside its resource loading. Neither is needed before the first world: their
 * users wait on {@code RoomLibrary.isReady()} or start the load themselves.
 *
 * <p>Client thread only. A task registered after that point runs on the next tick.
 */
public final class AfterStartup {

    private static final List<Runnable> PENDING = new ArrayList<>();
    private static boolean registered;

    private AfterStartup() {
    }

    /** Runs {@code task} (which should hand its work to its own thread) once loading has finished. */
    public static void run(Runnable task) {
        PENDING.add(task);
        if (!registered) {
            registered = true;
            ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AfterStartup.tick", AfterStartup::tick));
        }
    }

    /**
     * Runs {@code work} on a background thread once loading has finished: what a first world or dungeon would otherwise
     * load in the middle of a frame.
     */
    public static void background(Runnable work) {
        run(() -> Util.backgroundExecutor().execute(() -> {
            try {
                work.run();
            } catch (RuntimeException | LinkageError e) {
                ModLog.get("killer560smod").warn("A preload failed", e);
            }
        }));
    }

    /**
     * Loads and verifies the classes {@code classes} names, in {@link #background}: reading one through the mixin pass
     * takes the frame that first uses it up to a few ms. Not initialized, so no static code runs off the client thread.
     */
    public static void load(java.util.function.Supplier<List<Class<?>>> classes) {
        background(() -> classes.get().forEach(AfterStartup::link));
    }

    /** {@link #load} for every class of the mod's package {@code pkg} ("gui", "livemap.predict"), without the packages in it. */
    public static void loadPackage(String pkg) {
        background(() -> {
            Path dir = FabricLoader.getInstance().getModContainer("killer560smod")
                    .flatMap(mod -> mod.findPath("com/killer560/hub/" + pkg.replace('.', '/'))).orElseThrow();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.class")) {
                for (Path file : files) {
                    String name = file.getFileName().toString();
                    link(Class.forName("com.killer560.hub." + pkg + "." + name.substring(0, name.length() - ".class".length()),
                            false, AfterStartup.class.getClassLoader()));
                }
            } catch (IOException | ClassNotFoundException e) {
                throw new IllegalStateException("package " + pkg, e);
            }
        });
    }

    /** Java verifies a class, and loads what that takes, when it is asked for its constructors. */
    private static void link(Class<?> c) {
        try {
            c.getDeclaredConstructors();
        } catch (LinkageError e) {
            // It uses a part this jar was built without, and is never reached here.
        }
    }

    private static void tick(Minecraft client) {
        // Not "a screen is open": the game shows one while it still loads, and text measured before the font is there is cut wrong.
        if (PENDING.isEmpty() || !client.isGameLoadFinished()) return;
        List<Runnable> now = new ArrayList<>(PENDING);
        PENDING.clear();
        for (Runnable r : now) {
            try {
                r.run();
            } catch (Throwable t) {
                ModLog.get("killer560smod").warn("A startup task failed", t);
            }
        }
    }
}
