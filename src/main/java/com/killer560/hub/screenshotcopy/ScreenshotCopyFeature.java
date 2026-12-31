package com.killer560.hub.screenshotcopy;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.util.HiddenProcess;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.Platform;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** When enabled, copies the screenshot vanilla's own screenshot key just took to the system clipboard as an image, via {@link com.killer560.hub.screenshotcopy.mixin.ScreenshotMixin}
 *  (which wraps the completion callback {@code Screenshot.grab} hands back once the PNG is written).
 *  <p>
 *  Does not use {@code java.awt.Toolkit}/{@code Clipboard}: Minecraft's {@code Main} sets {@code java.awt.headless}, so AWT clipboard access always throws {@code HeadlessException}.
 *  Each OS gets its own helper program instead ({@link #copyCommand}). */
public final class ScreenshotCopyFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-screenshotcopy");

    private static final String COMMAND = "k560screenshot";

    private ScreenshotCopyFeature() {
    }

    /** Called from {@link com.killer560.hub.screenshotcopy.mixin.ScreenshotMixin} once vanilla confirms the screenshot is written; runs on vanilla's IO worker thread,
     *  so file IO and spawning a process are safe here. */
    public static void onVanillaScreenshotSaved() {
        if (!ScreenshotCopyConfig.getInstance().isEnabled()) return;
        // own thread: PowerShell takes a second or more, and this is one of vanilla's shared IO pool threads
        Thread worker = new Thread(ScreenshotCopyFeature::copyNewestScreenshotToClipboard, "killer560smod-screenshotcopy");
        worker.setDaemon(true);
        worker.start();
    }

    private static void copyNewestScreenshotToClipboard() {
        Path dir = ScreenshotEdit.folder();
        Optional<Path> newest = findNewestPng(dir);
        if (newest.isEmpty()) {
            LOGGER.warn("Screenshot copy: no .png found in {}", dir);
            return;
        }
        if (copyToClipboard(newest.get())) {
            notifySuccess(newest.get().getFileName().toString());
        }
    }

    /** Puts a PNG on the system clipboard as an image (blocking, a second or more: never on the render thread). The
     *  Screenshot Editor's Copy goes through here too. With {@code killer560smod.test.clipboardfile} set (docs/TESTING-HOOKS.md)
     *  the file is copied there instead and no clipboard is touched. */
    public static boolean copyToClipboard(Path png) {
        String fake = System.getProperty("killer560smod.test.clipboardfile");
        if (fake != null) {
            try {
                Files.copy(png, Path.of(fake), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        Path log = null;
        try {
            log = Files.createTempFile("killer560smod-screenshot-", ".log");
            String path = png.toAbsolutePath().toString();
            int exit = HiddenProcess.run(copyCommand(System.getProperty("os.name", ""), path),
                    Map.of("KILLER560SMOD_SCREENSHOT_PATH", path), log, 10_000L);
            if (exit == -2) {
                LOGGER.warn("Screenshot copy: the copy program timed out");
                return false;
            }
            if (exit != 0) {
                LOGGER.warn("Screenshot copy: the copy program exited {} - {}", exit, Files.readString(log, StandardCharsets.UTF_8));
                return false;
            }
            return true;
        } catch (IOException e) {
            LOGGER.warn("Screenshot copy failed for {}", png, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Screenshot copy interrupted for {}", png, e);
        } finally {
            if (log != null) {
                try {
                    Files.deleteIfExists(log);
                } catch (IOException ignored) {
                    // a temp file the OS will clear anyway
                }
            }
        }
        return false;
    }

    /** JavaScript for Automation: the file is argv[0], never part of the script. ASCII only, so no locale can garble it. */
    private static final String MAC_COPY = """
            ObjC.import('AppKit');
            function run(argv) {
                var data = $.NSData.dataWithContentsOfFile(argv[0]);
                if (data.isNil()) throw new Error('cannot read ' + argv[0]);
                var board = $.NSPasteboard.generalPasteboard;
                board.clearContents;
                if (!board.setDataForType(data, 'public.png')) throw new Error('the clipboard refused the picture');
            }
            """;

    /** The OS's own way to put a PNG on the clipboard. The path is data: an argument on macOS, the environment elsewhere. */
    private static List<String> copyCommand(String osName, String png) {
        if (Platform.mac(osName)) {
            return List.of("/usr/bin/osascript", "-l", "JavaScript", "-e", MAC_COPY, png);
        }
        if (!Platform.windows(osName)) {
            boolean wayland = System.getenv("WAYLAND_DISPLAY") != null;
            return wayland ? List.of("sh", "-c", Platform.tool("wl-copy") + " --type image/png < \"$KILLER560SMOD_SCREENSHOT_PATH\"")
                    : List.of("sh", "-c", Platform.tool("xclip") + " -selection clipboard -t image/png -i \"$KILLER560SMOD_SCREENSHOT_PATH\"");
        }
        return List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "Add-Type -AssemblyName System.Windows.Forms; Add-Type -AssemblyName System.Drawing; "
                        + "$img = [System.Drawing.Image]::FromFile($env:KILLER560SMOD_SCREENSHOT_PATH); "
                        + "[System.Windows.Forms.Clipboard]::SetImage($img); $img.Dispose()");
    }

    private static void notifySuccess(String fileName) {
        // The chat message below is the only confirmation; clicking it opens the Screenshot Editor.
        Minecraft.getInstance().execute(() -> {
            var player = Minecraft.getInstance().player;
            if (player != null) {
                MutableComponent line = ModChat.line("Killer560's Mod", ModChat.text("Screenshot copied to clipboard!"));
                player.sendSystemMessage(ScreenshotCopyConfig.getInstance().isEditorEnabled() ? editable(line, fileName) : line);
            }
        });
    }

    /** The command a click on a screenshot line runs: the file name only, so nothing outside the screenshots folder opens. */
    static String editCommand(String fileName) {
        return "/" + COMMAND + " edit " + fileName;
    }

    /** {@code line} with a click that opens the editor on {@code fileName} and a hover that says so. */
    static MutableComponent editable(MutableComponent line, String fileName) {
        return line.withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(editCommand(fileName)))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to edit this screenshot"))));
    }

    /** Vanilla's "Saved screenshot as ..." line made clickable: the file name keeps vanilla's open-file click, the rest of
     *  the line and an added [Edit] open the editor. Unchanged when the Screenshot Editor is off or no file is found in it. */
    public static Component withEdit(Component saved) {
        if (!ScreenshotCopyConfig.getInstance().isEditorEnabled()) {
            return saved;
        }
        String name = savedName(saved);
        if (name == null) {
            return saved;
        }
        MutableComponent edit = Component.literal(" [Edit]").withStyle(s -> s.withColor(ThemeAccent.onDark(ThemeAccent.light(0xFFAA00))));
        return editable(saved.copy().append(edit), name);
    }

    /** The file name in vanilla's saved-screenshot line: the part carrying the open-file click. */
    private static String savedName(Component c) {
        if (c.getStyle().getClickEvent() instanceof ClickEvent.OpenFile open) {
            return open.file().getName();
        }
        if (c.getContents() instanceof TranslatableContents t) {
            for (Object arg : t.getArgs()) {
                if (arg instanceof Component inner && savedName(inner) != null) {
                    return savedName(inner);
                }
            }
        }
        return c.getSiblings().stream().map(ScreenshotCopyFeature::savedName).filter(n -> n != null).findFirst().orElse(null);
    }

    /** Client entrypoint: the {@code /k560screenshot edit <file name>} command the chat clicks run. */
    public static void register() {
        com.killer560.hub.util.OffCommands.gate(COMMAND, "Screenshot Editor", () -> ScreenshotCopyConfig.getInstance().isEditorEnabled());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal(COMMAND)
                        .then(ClientCommands.literal("edit")
                                .then(ClientCommands.argument("file", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            openEditor(StringArgumentType.getString(ctx, "file"));
                                            return 1;
                                        }))), () -> ScreenshotCopyConfig.getInstance().isEditorEnabled())));
    }

    private static void openEditor(String name) {
        Path file = ScreenshotEdit.resolve(name);
        Minecraft mc = Minecraft.getInstance();
        if (file == null) {
            ModChat.send("Screenshot", ModChat.bad("No screenshot called " + name + " in the screenshots folder."));
            return;
        }
        // after the click that ran this has finished with the chat screen
        mc.execute(() -> McCompat.setScreen(mc, new ScreenshotEditorScreen(file)));
    }

    private static Optional<Path> findNewestPng(Path dir) {
        if (!Files.isDirectory(dir)) return Optional.empty();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".png"))
                    .max(Comparator.comparingLong(ScreenshotCopyFeature::lastModified));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static long lastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return -1;
        }
    }
}
