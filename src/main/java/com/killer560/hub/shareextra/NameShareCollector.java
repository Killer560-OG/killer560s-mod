package com.killer560.hub.shareextra;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.killer560.hub.util.AttackCooldown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Share Extra Data's "player-names" collector: a few seconds after a Hypixel lobby is joined it copies the names of the
 * accounts in its tab list, for name suggestions. Names only, each once a session, never your own, and never sent beside
 * who saw them ({@link ShareExtra} leaves the account block out). It has its own switch, {@link ShareExtraConfig#isShareNames}.
 */
final class NameShareCollector implements ShareCollector {

    static final String ID = "player-names";
    static final NameShareCollector INSTANCE = new NameShareCollector();
    /** The tab list fills in over the first seconds of a lobby. */
    private static final long DELAY_S = 10;
    private static final int KEEP = 4096;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

    /** The names already copied this session, in lower case. Client thread. */
    private static final Set<String> COPIED = new LinkedHashSet<>();
    private static int joins;

    private NameShareCollector() {
    }

    /** A world join while Share Extra Data is on: one read later, unless another join came first. */
    static void joined() {
        int mine = ++joins;
        CompletableFuture.delayedExecutor(DELAY_S, TimeUnit.SECONDS, Minecraft.getInstance()).execute(() -> {
            if (mine == joins) {
                read();
            }
        });
    }

    static void read() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() != null && AttackCooldown.onHypixel(mc) && !ShareExtra.namesNotice()) {
            ShareExtra.offer(INSTANCE);
        }
    }

    static void readForTest(boolean fresh) {
        if (fresh) {
            COPIED.clear();
        }
        read();
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void collect(Sink sink) {
        Minecraft mc = Minecraft.getInstance();
        String own = mc.getUser().getName();
        JsonArray names = new JsonArray();
        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
            String name = info.getProfile().name();
            if (info.getProfile().id().version() == 4 // v4 only: a nick is no account's name
                    && NAME.matcher(name).matches() && !name.equalsIgnoreCase(own) && COPIED.add(name.toLowerCase(Locale.ROOT))) {
                names.add(name);
            }
        }
        while (COPIED.size() > KEEP) {
            COPIED.remove(COPIED.iterator().next());
        }
        if (!names.isEmpty()) {
            JsonObject item = new JsonObject();
            item.add("names", names);
            sink.add(item);
        }
    }
}
