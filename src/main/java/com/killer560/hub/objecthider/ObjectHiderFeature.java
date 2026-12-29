package com.killer560.hub.objecthider;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.NoLimit;
import com.killer560.hub.util.PlayerKind;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.objecthider.mixin.ImageButtonSpritesAccessor;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.mixin.AbstractArrowInGroundAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.client.particle.HugeExplosionParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SmokeParticle;
import net.minecraft.client.particle.TerrainParticle;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McEntities;

/**
 * Object Hider pack: independent, client-side render suppressors aimed at M7 P5 / F7 P3, where the screen is saturated
 * with healer fairies, power orbs, soulweaver skulls, stuck arrows, dying-dragon corpses, damage splashes and particle
 * spam. Every toggle defaults to OFF ({@link ObjectHiderConfig}).
 *
 * <h2>Design rule: cancel at render level, never remove entities</h2>
 * Removing an entity from the client world desyncs raycasts, interaction, this mod's own ESP/solver scans and Hypixel's hit
 * registration. Instead every entity hider is a pure predicate evaluated from {@code EntityRenderDispatcher.shouldRender}
 * ({@link com.killer560.hub.objecthider.mixin.ObjectHiderRenderMixin}); when it returns false (and the entity isn't
 * carrying the local player) vanilla skips extraction and submission, and the entity stays in the world. Particles are
 * canceled in {@code ParticleEngine.add} (the single funnel) or, where a position/flag predicate is needed, on the
 * {@code ClientboundLevelParticlesPacket} handler.
 *
 * <h2>Per-hider predicates</h2>
 * <ul>
 * <li><b>Healer Fairy</b>: an {@code ARMOR_STAND} whose {@code MAINHAND} item carries a {@code DataComponents.PROFILE} with
 *     partial-profile id {@code 93c42dbb-15e2-3d18-8a89-770e440e97d2}.</li>
 * <li><b>Power Orbs</b>: an {@code ARMOR_STAND} whose {@code HEAD} item's ExtraAttributes id is a
 *     {@code DUNGEON_*_SUPPORT_ORB}, plus the orb's floating label stand ("ABILITY DAMAGE" / "DAMAGE" / "DEFENSE"). The dust
 *     cloud is a {@code ClientboundLevelParticlesPacket} (DUST, count 0, override-limiter, always-show) within 8 blocks
 *     per axis of {@code (orb.x, orb.y + 2, orb.z)}.</li>
 * <li><b>Keep Nearby Orbs</b>: this mod's own option; there is no client-side way to tell who dropped an orb, so it keeps
 *     an orb (or its dust) within the configured radius of the player.</li>
 * <li><b>Soulweaver Skulls</b>: an {@code ARMOR_STAND} whose {@code HEAD} profile id is
 *     {@code 2134ab1c-7c78-30e1-8513-a6346c2344fd}. <b>Archer Passive</b>: a dropped {@code Items.BONE_MEAL}.
 *     <b>Sheep</b>: {@code instanceof Sheep}.</li>
 * <li><b>Wither Cloak Creepers</b>: a {@link Creeper} that {@code isInvisible() && isPowered() && health == 20f}.</li>
 * <li><b>Witherborn Wither</b>: a {@link WitherBoss} at {@code getInvulnerableTicks == 800} (the full F7 set's minion; the
 *     boss ESP excludes it on the same test, so the real bosses are never hidden). Its particles are client side
 *     ({@code WitherBoss.aiStep}, three {@code Level.addParticle} calls), so {@code ObjectHiderWitherMixin} drops those.</li>
 * <li><b>Wither Shield Hearts</b>: a {@code ParticleTypes.HEART} packet with {@code count == 3}, always-show and
 *     override-limiter.</li>
 * <li><b>Grounded Arrows</b>: an {@link AbstractArrow} whose protected {@code isInGround()} is true, via
 *     {@link AbstractArrowInGroundAccessor}.</li>
 * <li><b>Blindness</b>: cancels {@link ClientboundUpdateMobEffectPacket} for the local player's {@code MobEffects.BLINDNESS}
 *     (the one hider that is not render-level; it drops one client-side effect application).</li>
 * <li><b>Death Animations</b>: a {@link LivingEntity} that is not an {@link EnderDragon} and is
 *     {@code !isAlive() || health <= 0}, except entities named {@code ^\w+ Livid$}. "Hide Dead Nametags" uses Hypixel's
 *     nametag stand id offset ({@code mobId + 1}, {@code + 3} for Withermancers).</li>
 * <li><b>Block Break / Explosion / Smoke Particles</b>: {@code instanceof TerrainParticle / HugeExplosionParticle /
 *     SmokeParticle}. <b>Dying Dragons (P5)</b>: {@code EnderDragon && dragonDeathTime > 0}.</li>
 * <li><b>Wither King Model</b>: on M7, an {@code ARMOR_STAND} with {@code y in 9.0..25.0} and {@code z <= 45.0}, plus
 *     {@code ParticleTypes.WITCH} packets in the same box (live entity position, equivalent for these static stands).</li>
 * <li><b>Boss Damage Splash</b>: in the boss room, an {@link ArmorStand} with {@code tickCount <= 300} and a custom name
 *     whose comma-stripped clean name fully matches {@code [✧✯]?(\d+[⚔+✧❤♞☄✷ﬗ✯]*)}.</li>
 * <li><b>Clean End</b>: once the boss is dead, hide every entity except the local player and cancel every particle; after
 *     the chests spawn, nameless armor stands and other players come back. Optional F3/M3 exception: keep guardians visible
 *     while sneaking. Triggered by the {@code ☠ Defeated <boss> in <time>} chat line (the one Split Timers ends its run on);
 *     "chests spawned" is the re-printed {@code (Master Mode)?The Catacombs - Floor X} header. Note-block sounds are not muted.</li>
 * </ul>
 */
public final class ObjectHiderFeature {

    /** The healer fairy's skull profile id. */
    private static final UUID FAIRY_SKULL = UUID.fromString("93c42dbb-15e2-3d18-8a89-770e440e97d2");
    /** The soulweaver-gloves skull profile id. */
    private static final UUID SOULWEAVER_SKULL = UUID.fromString("2134ab1c-7c78-30e1-8513-a6346c2344fd");

    /** The three dungeon support orbs, by ExtraAttributes id. */
    private static final Set<String> ORB_ITEM_IDS = Set.of(
            "DUNGEON_BLUE_SUPPORT_ORB", "DUNGEON_RED_SUPPORT_ORB", "DUNGEON_GREEN_SUPPORT_ORB");
    /** The orb's floating label stand, matched by name prefix. */
    private static final List<String> ORB_LABEL_PREFIXES = List.of("ABILITY DAMAGE", "DAMAGE", "DEFENSE");

    /** Livid's clones keep rendering while "dead". */
    private static final Pattern LIVID_NAME = Pattern.compile("^\\w+ Livid$");
    /** Boss damage splash text, matched against the comma-stripped clean name. */
    private static final Pattern DAMAGE_SPLASH = Pattern.compile("[✧✯]?(\\d+[⚔+✧❤♞☄✷ﬗ✯]*)");

    /** SplitTimers' own end-of-run line: "  ☠ Defeated Necron in 12m 3s" (optionally "(NEW RECORD!)"). */
    private static final Pattern BOSS_DEFEATED = Pattern.compile("^\\s*☠ Defeated .+ in .+$");
    /** The Clean End "chests spawned" line, formatting-stripped. */
    private static final Pattern CHESTS_SPAWNED = Pattern.compile("^\\s*(?:Master Mode )?The Catacombs - Floor .*$");

    // Chat Replacements patterns: real, generic Hypixel broadcast/system text. Cleaner Dungeons / Cleaner PF / Hide Even More
    // Useless Messages are not attempted (scope not pinned down); see ObjectHiderTab's "Needs his answer" note.
    /** "Hide useless messages" - the debug profile-id line. "There are blocks in the way!" is hidden at display time
     *  ({@code ChatTidy.shouldHide}), because Auto Creeper Beams reads it. */
    private static final Pattern USELESS_MESSAGE = Pattern.compile("^\\s*Profile ID:.*\\s*$");
    // "Hide discord warnings" and "Hide microsoft warnings" are the one-pass functions below (one line, both words) instead
    // of matches() regexes, which are quadratic on a long line on the packet path.
    /** "Hide ban announcements": the lines of Hypixel's Watchdog broadcast, each whole. */
    private static final Pattern BAN_ANNOUNCEMENT_LINE = Pattern.compile(
            "^\\s*(?:\\[WATCHDOG ANNOUNCEMENT\\]"
                    + "|Watchdog has banned [\\d,]+ players? in the last \\d+ days?\\."
                    + "|Staff have banned an additional [\\d,]+(?: players?)? in the last \\d+ days?\\."
                    + "|Blacklisted modifications are a bannable offense!)\\s*$");
    /** "Hide non rank invites" (1.1.1) - a party invite from a name with no rank tag in front of it. */
    private static final Pattern NON_RANK_INVITE =
            Pattern.compile("^(?!\\[)(\\w{1,16}) has invited you to join their party!$");

    /** Nametag-stand ids derived from a dying mob's id. */
    private static final Set<Integer> deadTags = ConcurrentHashMap.newKeySet();

    /** Live orb stand positions (x, y + 2, z), refreshed each client tick; read by the particle-packet hook. */
    private static volatile double[][] orbPositions = new double[0][];
    private static final List<ArmorStand> ORB_SCRATCH = new ArrayList<>();

    private static volatile boolean bossDone = false;
    private static volatile boolean chestsSpawned = false;
    private static Object lastLevel = null;

    private ObjectHiderFeature() {
    }

    public static void register() {
        // Load once here, on the client-init thread: shouldHideEntity()/shouldHideParticle() run on the render
        // thread and would otherwise be the first caller to lazily read the file.
        ObjectHiderConfig.getInstance();
        ChatObserver.subscribe(ObjectHiderFeature::onChatMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ObjectHiderFeature", client -> tick(client)));
        ClientReceiveMessageEvents.ALLOW_CHAT.register(
                (message, signedMessage, sender, params, receptionTimestamp) -> allowsChatLine(message));
        ClientReceiveMessageEvents.ALLOW_GAME.register(ObjectHiderFeature::allowsGameLine);
        ScreenEvents.AFTER_INIT.register(ObjectHiderFeature::onScreenInit);
    }


    /** @return false to drop a real chat-channel line (ALLOW_CHAT - party/guild/private/coop/global chat). */
    private static boolean allowsChatLine(Component message) {
        try {
            return allowsLine(message);
        } catch (RuntimeException e) {
            // ALLOW_CHAT is on the packet path: a throw here disconnects him from Hypixel. Show the line instead.
            return true;
        }
    }

    /** @return false to drop a system/action-bar line (ALLOW_GAME). */
    private static boolean allowsGameLine(Component message, boolean overlay) {
        try {
            if (overlay) {
                // "Hide actionbar": all action-bar text, no content check needed.
                return !com.killer560.hub.chattidy.ChatTidyConfig.getInstance().isHideActionbar();
            }
            return allowsLine(message);
        } catch (RuntimeException e) {
            // ALLOW_GAME is on the packet path: a throw here disconnects him from Hypixel. Show the line instead.
            return true;
        }
    }

    private static boolean allowsLine(Component message) {
        // Chat Hider's rules (one master toggle over these and Chat Tidy's); the matching stays here.
        com.killer560.hub.chattidy.ChatTidyConfig cfg = com.killer560.hub.chattidy.ChatTidyConfig.getInstance();
        if (!cfg.isHideUselessMessages() && !cfg.isHideDiscordWarnings() && !cfg.isHideMicrosoftWarnings()
                && !cfg.isHideEmptyChatMessages() && !cfg.isHideNonRankInvites() && !cfg.isHideBanAnnouncements()) {
            return true;
        }
        String plain = ChatFormatting.stripFormatting(message.getString());
        String text = plain != null ? plain : message.getString();
        if (cfg.isHideEmptyChatMessages() && text.isBlank()) return false;
        if (cfg.isHideUselessMessages() && USELESS_MESSAGE.matcher(text).matches()) return false;
        if (cfg.isHideDiscordWarnings() && isDiscordWarning(text)) return false;
        if (cfg.isHideMicrosoftWarnings() && isMicrosoftWarning(text)) return false;
        if (cfg.isHideBanAnnouncements() && isBanAnnouncement(text)) return false;
        return !cfg.isHideNonRankInvites() || !isNonRankInvite(text);
    }

    /** Hypixel sends an invite as one message of several lines (bar, invite, accept hint, bar). */
    private static boolean isNonRankInvite(String text) {
        return text.contains(" has invited you to join ")
                && text.lines().anyMatch(line -> NON_RANK_INVITE.matcher(line.trim()).matches());
    }

    /** A line with both words that no player typed. */
    public static boolean isDiscordWarning(String text) {
        return singleLine(text) && indexOfAscii(text, "discord", 0) >= 0 && indexOfAscii(text, "staff", 0) >= 0
                && !ChatObserver.isPlayerChat(text);
    }

    /** "microsoft account" and later "password" on one line that no player typed. */
    public static boolean isMicrosoftWarning(String text) {
        if (!singleLine(text)) {
            return false;
        }
        int at = indexOfAscii(text, "microsoft account", 0);
        return at >= 0 && indexOfAscii(text, "password", at + "microsoft account".length()) >= 0
                && !ChatObserver.isPlayerChat(text);
    }

    /** No line terminator in it: a regex dot does not cross one, so the old patterns never matched across lines. */
    private static boolean singleLine(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029') {
                return false;
            }
        }
        return true;
    }

    /** ASCII case-insensitive indexOf, like the {@code (?i)} flag without UNICODE_CASE. */
    private static int indexOfAscii(String text, String word, int from) {
        int last = text.length() - word.length();
        for (int i = from; i <= last; i++) {
            int k = 0;
            while (k < word.length()) {
                char a = text.charAt(i + k);
                char b = word.charAt(k);
                if (a != b && !(a < 128 && Character.toLowerCase(a) == b)) {
                    break;
                }
                k++;
            }
            if (k == word.length()) {
                return i;
            }
        }
        return -1;
    }

    /** True when every non-blank line of {@code text} is a line of the Watchdog announcement and at least one is. */
    public static boolean isBanAnnouncement(String text) {
        if (text == null || text.length() > 400) return false;
        boolean any = false;
        for (String line : text.split("\\R")) {
            if (line.isBlank()) continue;
            if (!BAN_ANNOUNCEMENT_LINE.matcher(line).matches()) return false;
            any = true;
        }
        return any;
    }

    // Render Optimizer "Hide recipe book": no mixin, Fabric screen-widget API.

    private static void onScreenInit(Minecraft client, Screen screen, int scaledWidth, int scaledHeight) {
        if (!ObjectHiderConfig.getInstance().isHideRecipeBookButton()) return;
        for (AbstractWidget widget : Screens.getWidgets(screen)) {
            if (widget instanceof ImageButton button
                    && ((ImageButtonSpritesAccessor) button).killer560smod$getSprites()
                            == RecipeBookComponent.RECIPE_BUTTON_SPRITES) {
                button.visible = false;
            }
        }
    }


    private static void onChatMessage(net.minecraft.network.chat.Component message) {
        String text = ChatObserver.strip(message);
        if (text == null) return;
        if (!bossDone && text.contains("Defeated ") && BOSS_DEFEATED.matcher(text).matches()) {
            bossDone = true;
        } else if (bossDone && text.contains("The Catacombs - Floor ") && CHESTS_SPAWNED.matcher(text).matches()) {
            chestsSpawned = true;
        }
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            // Entity ids restart on every server/world switch, so nothing cached here may survive one.
            lastLevel = client.level;
            deadTags.clear();
            ORB_NAME_MEMO.clear();
            SPLASH_NAME_MEMO.clear();
            orbPositions = new double[0][];
            bossDone = false;
            chestsSpawned = false;
        }
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        if (client.level == null || !cfg.isHideHealerOrbs() || !DungeonState.isInDungeon()) {
            if (orbPositions.length != 0) {
                orbPositions = new double[0][];
            }
            return;
        }
        List<ArmorStand> found = ORB_SCRATCH;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof ArmorStand stand && isOrbStand(stand)) {
                found.add(stand);
            }
        }
        // Orbs rarely move: a new array (read by the packet hook) only when one appeared, left or moved.
        double[][] old = orbPositions;
        boolean same = old.length == found.size();
        for (int i = 0; same && i < old.length; i++) {
            ArmorStand s = found.get(i);
            same = old[i][0] == s.getX() && old[i][1] == s.getY() + 2.0 && old[i][2] == s.getZ();
        }
        if (!same) {
            double[][] next = new double[found.size()][];
            for (int i = 0; i < next.length; i++) {
                ArmorStand s = found.get(i);
                // The orb's particle origin is the stand position raised by 2 blocks.
                next[i] = new double[] {s.getX(), s.getY() + 2.0, s.getZ()};
            }
            orbPositions = next;
        }
        found.clear();
    }

    // Entity render gate - called once per entity per frame from ObjectHiderRenderMixin

    /** @return true to stop this entity rendering this frame. Never mutates or removes the entity. */
    public static boolean shouldHideEntity(Entity entity) {
        if (entity == null) return false;
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        // Vanilla calls this for every entity every frame, so the all-off case (the default) must cost one
        // field read, not ten gated getters plus a DungeonState/Minecraft lookup - see hidesAnyEntity().
        if (!cfg.hidesAnyEntity()) return false;
        Minecraft client = Minecraft.getInstance();
        if (entity == client.player) return false;
        boolean inDungeon = DungeonState.isInDungeon();

        if (cfg.isCleanEnd() && bossDone && inDungeon && cleanEndHides(entity, cfg, client)) return true;
        if (cfg.isHideGroundedArrows() && entity instanceof AbstractArrow arrow
                && ((AbstractArrowInGroundAccessor) arrow).killer560smod$isInGround()) {
            return true;
        }
        if (cfg.isHideWitherborn() && isWitherborn(entity)) return true;
        if (cfg.isHideCloakCreepers() && entity instanceof Creeper creeper
                && creeper.isInvisible() && creeper.isPowered() && creeper.getHealth() == 20.0f) {
            return true;
        }
        // Other players' models, optionally scoped to dungeon/boss and a max distance. "Click Through" is not ported: it
        // changes interaction/raycasting, not rendering.
        if (entity instanceof RemotePlayer && PlayerKind.isRealPlayer(entity) && cfg.isHidePlayers()
                && (!cfg.isHidePlayersDungeonOnly() || inDungeon)
                && (!cfg.isHidePlayersPhases() || inChosenPhase(cfg, client))
                && (!cfg.isHidePlayersBossOnly() || DungeonModel.isInBoss())
                && withinHidePlayersDistance(entity, cfg, client)) {
            return true;
        }
        if (inDungeon) {
            if (cfg.isHideSheep() && entity instanceof Sheep) return true;
            if (cfg.isHideArcherPassive() && entity instanceof ItemEntity item
                    && item.getItem().getItem() == Items.BONE_MEAL) {
                return true;
            }
            if (cfg.isHideDyingDragons() && entity instanceof EnderDragon dragon && dragon.dragonDeathTime > 0) return true;
            if (entity instanceof ArmorStand stand && hidesArmorStand(stand, cfg)) return true;
        }
        return cfg.isHideDeathAnimations() && entity instanceof LivingEntity living && isDeadAndHidden(living, cfg);
    }

    private static boolean hidesArmorStand(ArmorStand stand, ObjectHiderConfig cfg) {
        if (cfg.isHideFairy() && hasSkullProfile(stand, EquipmentSlot.MAINHAND, FAIRY_SKULL)) return true;
        if (cfg.isHideSoulweaverSkulls() && hasSkullProfile(stand, EquipmentSlot.HEAD, SOULWEAVER_SKULL)) return true;
        if (cfg.isHideHealerOrbs() && isOrbStand(stand) && !isKeptOrb(stand, cfg)) return true;
        if (cfg.isHideWitherKing() && isWitherKingArea(stand.getY(), stand.getZ()) && isMasterSeven()) return true;
        return cfg.isHideBossDamageSplash() && DungeonModel.isInBoss() && isDamageSplash(stand);
    }

    /** Clean End render check: boss dead, hide everything but the local player. */
    private static boolean cleanEndHides(Entity entity, ObjectHiderConfig cfg, Minecraft client) {
        if (cfg.isCleanEndKeepGuardians() && entity instanceof Guardian && isFloorThree()
                && client.player != null && client.player.isShiftKeyDown()) {
            return false;
        }
        if (chestsSpawned && ((entity instanceof ArmorStand stand && !stand.hasCustomName())
                || entity instanceof RemotePlayer)) {
            return false;
        }
        return true;
    }


    /** The Witherborn minion: a wither at 800 invulnerable ticks (see the class doc). Never one of the F7 bosses. */
    public static boolean isWitherborn(Entity entity) {
        return entity instanceof WitherBoss wither && wither.getInvulnerableTicks() == 800;
    }

    /** True when {@code wither}'s own client particles are to be dropped (ObjectHiderWitherMixin). */
    public static boolean hidesWitherParticles(WitherBoss wither) {
        return ObjectHiderConfig.getInstance().isHideWitherborn() && isWitherborn(wither);
    }

    /** @return true to drop this particle before it is added to the engine (ParticleEngine.add HEAD). */
    public static boolean shouldHideParticle(Particle particle) {
        if (particle == null) {
            return false;
        }
        if (com.killer560.hub.modules.Modules.installed("scorecalc")
                && com.killer560.hub.scorecalc.ScoreWarnings.hidesPortalParticle(particle)) {
            return true;
        }
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        if (cfg.isCleanEnd() && bossDone && DungeonState.isInDungeon()) return true;
        if (cfg.isHideBlockBreakParticles() && particle instanceof TerrainParticle) return true;
        if (cfg.isHideWitherImpactExplosions() && particle instanceof HugeExplosionParticle) return true;
        return cfg.isHideSmokeParticles() && particle instanceof SmokeParticle;
    }

    /** @return true to drop a server particle packet whose flags/position identify it (orbs, hearts, King). */
    public static boolean shouldCancelParticlePacket(ClientboundLevelParticlesPacket packet) {
        if (packet == null) return false;
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        Object type = McPackets.particle(packet).getType();

        //  - wither-shield healing hearts.
        if (cfg.isHideHypeHearts() && type == ParticleTypes.HEART
                && McPackets.particleCount(packet) == 3 && packet.alwaysShow() && McPackets.particleOverrideLimiter(packet)) {
            return true;
        }
        if (!DungeonState.isInDungeon()) return false;
        //  - the King's witch particles, inside the same arena box as his model.
        if (cfg.isHideWitherKing() && type == ParticleTypes.WITCH
                && isWitherKingArea(McPackets.particleY(packet), McPackets.particleZ(packet)) && isMasterSeven()) {
            return true;
        }
        //  - the orb's dust cloud, by flags + proximity to a tracked orb stand.
        if (cfg.isHideHealerOrbs() && type == ParticleTypes.DUST
                && McPackets.particleCount(packet) == 0 && McPackets.particleOverrideLimiter(packet) && packet.alwaysShow()) {
            double[][] orbs = orbPositions;
            for (double[] orb : orbs) {
                if (Math.abs(McPackets.particleX(packet) - orb[0]) < 8.0
                        && Math.abs(McPackets.particleY(packet) - orb[1]) < 8.0
                        && Math.abs(McPackets.particleZ(packet) - orb[2]) < 8.0) {
                    return !isKeptPosition(orb[0], orb[1] - 2.0, orb[2], cfg);
                }
            }
        }
        return false;
    }

    private static long phaseTick = Long.MIN_VALUE;
    private static boolean phaseHides;

    /** The run is in a phase the player chose; decided once per game tick, not per entity. */
    private static boolean inChosenPhase(ObjectHiderConfig cfg, Minecraft client) {
        long now = client.level == null ? 0 : client.level.getGameTime();
        if (now != phaseTick) {
            phaseTick = now;
            int p = Floor7Tracker.getPhase().ordinal(); // UNKNOWN 0, P1..P5 1..5
            phaseHides = p > 0 ? cfg.isHidePlayersPhase(p)
                    : cfg.isHidePlayersClear() && DungeonState.isInDungeon() && !DungeonModel.isInBoss();
            if (phaseHides && p == 3) { // P3: only in the chosen sections S1..S4 (the core, S5, follows P3 itself)
                int s = com.killer560.hub.fastleap.Floor7Tracker.currentSectionNumber();
                phaseHides = s < 1 || s > 4 || cfg.isHidePlayersSection(s);
            }
        }
        return phaseHides;
    }

    /** Hide Players "Distance": {@link NoLimit#NONE} means no cap (hide regardless of range). */
    private static boolean withinHidePlayersDistance(Entity entity, ObjectHiderConfig cfg, Minecraft client) {
        int distance = cfg.getHidePlayersDistance();
        if (distance == NoLimit.NONE || client.player == null) return true;
        return client.player.distanceToSqr(entity) <= (double) distance * distance;
    }

    /** "Hide falling blocks" / "Hide lightning": drops the spawn packet before the entity exists, cheaper than canceling its
     *  render every frame. */
    public static boolean shouldCancelAddEntity(ClientboundAddEntityPacket packet) {
        if (packet == null) return false;
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        if (!cfg.isHideFallingBlocks() && !cfg.isHideLightning()) return false;
        EntityType<?> type = packet.getType();
        if (cfg.isHideFallingBlocks() && type == McEntities.FALLING_BLOCK) return true;
        return cfg.isHideLightning() && type == McEntities.LIGHTNING_BOLT;
    }

    /** Drops the local player's blindness application. */
    public static boolean shouldCancelMobEffect(ClientboundUpdateMobEffectPacket packet) {
        if (packet == null || !ObjectHiderConfig.getInstance().isDisableBlindness()) return false;
        Minecraft client = Minecraft.getInstance();
        return client.player != null
                && packet.getEntityId() == client.player.getId()
                // Holder.is(Holder) is deprecated in 26.1.2; compare the resolved MobEffect instead.
                && packet.getEffect().value() == MobEffects.BLINDNESS.value();
    }


    private static boolean hasSkullProfile(ArmorStand stand, EquipmentSlot slot, UUID id) {
        ItemStack stack = stand.getItemBySlot(slot);
        if (stack == null || stack.isEmpty()) return false;
        ResolvableProfile profile = stack.get(DataComponents.PROFILE);
        return profile != null && profile.partialProfile() != null && id.equals(profile.partialProfile().id());
    }

    private static boolean isOrbStand(ArmorStand stand) {
        String itemId = skyblockId(stand.getItemBySlot(EquipmentSlot.HEAD));
        if (itemId != null && ORB_ITEM_IDS.contains(itemId)) return true;
        if (!stand.hasCustomName()) return false;
        net.minecraft.network.chat.Component custom = stand.getCustomName();
        Map<net.minecraft.network.chat.Component, Boolean> memo = nameMemo(ORB_NAME_MEMO);
        Boolean known = custom == null ? null : memo.get(custom);
        if (known != null) return known;
        boolean orb = orbLabel(stand.getName().getString());
        if (custom != null) {
            memo.put(custom, orb);
        }
        return orb;
    }

    private static boolean orbLabel(String raw) {
        String name = ChatFormatting.stripFormatting(raw);
        if (name == null) return false;
        String upper = name.trim().toUpperCase(Locale.ROOT);
        for (String prefix : ORB_LABEL_PREFIXES) {
            if (upper.startsWith(prefix)) return true;
        }
        return false;
    }

    // Answers of the two nametag tests per custom-name Component: shouldHideEntity runs per entity per frame, and each test
    // built and regex-stripped the name String. A custom name is REPLACED, never edited, and the answer depends only on its
    // text (and the Language), so the same Component always gives the same answer. Identity-keyed; emptied on a level or
    // Language change and past MEMO_LIMIT.
    private static final int MEMO_LIMIT = 4096;
    private static final Map<net.minecraft.network.chat.Component, Boolean> ORB_NAME_MEMO = new java.util.IdentityHashMap<>();
    private static final Map<net.minecraft.network.chat.Component, Boolean> SPLASH_NAME_MEMO = new java.util.IdentityHashMap<>();
    private static net.minecraft.locale.Language memoLanguage;

    private static Map<net.minecraft.network.chat.Component, Boolean> nameMemo(Map<net.minecraft.network.chat.Component, Boolean> memo) {
        net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
        if (language != memoLanguage) {
            memoLanguage = language;
            ORB_NAME_MEMO.clear();
            SPLASH_NAME_MEMO.clear();
        }
        if (memo.size() > MEMO_LIMIT) {
            memo.clear();
        }
        return memo;
    }

    /** "Keep Nearby Orbs": this mod's stand-in for "keep your own" - see the class doc. */
    private static boolean isKeptOrb(ArmorStand stand, ObjectHiderConfig cfg) {
        return isKeptPosition(stand.getX(), stand.getY(), stand.getZ(), cfg);
    }

    private static boolean isKeptPosition(double x, double y, double z, ObjectHiderConfig cfg) {
        if (!cfg.isKeepNearbyOrbs()) return false;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return false;
        double r = cfg.getKeepOrbRadius();
        return client.player.distanceToSqr(x, y, z) <= r * r;
    }

    /** Whether {@code e} is a boss damage splash stand. */
    private static boolean isDamageSplash(ArmorStand stand) {
        if (stand.tickCount > 300 || !stand.hasCustomName()) return false;
        net.minecraft.network.chat.Component custom = stand.getCustomName();
        Map<net.minecraft.network.chat.Component, Boolean> memo = nameMemo(SPLASH_NAME_MEMO);
        Boolean known = custom == null ? null : memo.get(custom);
        if (known != null) return known;
        String name = ChatFormatting.stripFormatting(stand.getName().getString());
        boolean splash = name != null && DAMAGE_SPLASH.matcher(name.replace(",", "")).matches();
        if (custom != null) {
            memo.put(custom, splash);
        }
        return splash;
    }

    /** Whether a dying mob is hidden (Death Animations). */
    private static boolean isDeadAndHidden(LivingEntity entity, ObjectHiderConfig cfg) {
        if (entity instanceof EnderDragon) return false;
        if (cfg.isHideDeadNametags() && entity instanceof ArmorStand && deadTags.contains(entity.getId())) return true;
        if (entity.isAlive() && entity.getHealth() > 0.0f) return false;
        String name = entity.getName() == null ? null : entity.getName().getString();
        if (name != null && LIVID_NAME.matcher(name).matches()) return false;
        // Hypixel's nametag stand sits at mobId + 1; a Withermancer's two wither skulls take the ids between.
        int offset = entity instanceof WitherSkeleton && name != null && name.contains("Withermancer") ? 3 : 1;
        deadTags.add(entity.getId() + offset);
        return true;
    }

    /** The arena box the King's armor stands / witch particles live in. */
    private static boolean isWitherKingArea(double y, double z) {
        // The sim shifts the whole floor vertically (SimAltitude), so the box moves with it.
        double rel = y - com.killer560.hub.livemap.DungeonLayout.simYOffset();
        return rel >= 9.0 && rel <= 25.0 && z <= 45.0;
    }

    private static boolean isMasterSeven() { return "M7".equals(DungeonState.getFloor()); }

    /** The {@code DungeonApi.isOneOf("F3", "M3")} for the Clean End guardian exception. */
    private static boolean isFloorThree() {
        String floor = DungeonState.getFloor();
        return "F3".equals(floor) || "M3".equals(floor);
    }

    /** Hypixel Skyblock item id from CUSTOM_DATA "id" (same technique as {@code DungeonBreakerFeature}), or null. */
    private static String skyblockId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        // Read-only view, no deep copy: this runs per armor stand per frame with Hide Healer Orbs on (fps pass).
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(stack);
        if (tag == null) return null;
        return tag.contains("id") ? tag.getStringOr("id", null) : null;
    }
}
