package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * Gives the sim's own copies of Hypixel items ({@code /simitem}) and reimplements the abilities {@link SimAbilities}
 * does not cover.
 *
 * <p>Every item is a plain {@link ItemStack} carrying the real Skyblock id in {@code CUSTOM_DATA} "id" (the inverse
 * of {@link com.killer560.hub.util.ItemNbt#skyblockId}); the rest of the mod only reads the id.
 *
 * <p>Same gating as {@link SimAbilities}: nothing is reachable unless {@link SimState#canAct}, and every world
 * change happens on the integrated server's thread against the server's player, which is what makes spawning items
 * and insta-breaking blocks safe here.
 */
public final class SimItems {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-roomsim");

    /** Reach for "the block you're looking at" (superboom, dungeon breaker); nothing enforces Hypixel's 4.5 here. */
    private static final double LOOK_RANGE = 5.0;

    private SimItems() {
    }

    /**
     * One entry per {@code /simitem <name>} subcommand. Each base item is the {@code material} Hypixel's item list
     * gives (the model decides held pose and icon, and a hotbar is read by shape), except where noted.
     */
    private enum GiveItem {
        ASPECT_OF_THE_VOID("ASPECT_OF_THE_VOID", Items.DIAMOND_SHOVEL, "Aspect of the Void", 1),
        HYPERION("HYPERION", Items.IRON_SWORD, "Hyperion", 1),
        // The id is BAT_WAND, what Hypixel stores (a recorded route or item node matches on it). Hypixel sends
        // PAPER for this and Superboom TNT and a pack draws the real item over it by model id, which the sim cannot
        // give, so these two use a vanilla lookalike; the CUSTOM_DATA id is untouched.
        SPIRIT_SCEPTRE("BAT_WAND", Items.ALLIUM, "Spirit Sceptre", 1),
        TERMINATOR("TERMINATOR", Items.BOW, "Terminator", 1),
        // One arrow a shot, same shortbow cooldown (wiki, Machine Gun Shortbow); Rapid Fire (left click) is not modeled.
        MACHINE_GUN_BOW(SimTerminator.MACHINE_GUN_ID, Items.BOW, "Machine Gun Shortbow", 1),
        // A drawn bow: vanilla draws it and times the release (mixin/SimDrawnBowMixin), so it is not in consumesUse.
        LAST_BREATH(SimTerminator.LAST_BREATH_ID, Items.BOW, "Last Breath", 1),
        ARCHITECT_FIRST_DRAFT("ARCHITECT_FIRST_DRAFT", Items.PAPER,
                "Architect's First Draft", 1),
        SUPERBOOM_TNT("SUPERBOOM_TNT", Items.TNT, "Superboom TNT", 64),
        ENDER_PEARL("ENDER_PEARL", Items.ENDER_PEARL, "Ender Pearl", 16),
        TACTICAL_INSERTION("TACTICAL_INSERTION", Items.BLAZE_ROD, "Tactical Insertion", 1),
        DUNGEON_BREAKER("DUNGEONBREAKER", Items.DIAMOND_PICKAXE, "Dungeon Breaker", 1),
        BONZO_STAFF("BONZO_STAFF", Items.BLAZE_ROD, "Bonzo's Staff", 1),
        JERRY_STAFF("JERRY_STAFF", Items.GOLDEN_HORSE_ARMOR, "Jerry-chine Gun", 1),
        SPRING_BOOTS("SPRING_BOOTS", Items.CHAINMAIL_BOOTS, "Spring Boots", 1),
        // Spirit Leap is an ender pearl (consumed per leap, SimLeap); the InfiniLeap a skull with its own skin (never consumed).
        SPIRIT_LEAP("SPIRIT_LEAP", Items.ENDER_PEARL, "Spirit Leap", 16),
        INFINILEAP("INFINITE_SPIRIT_LEAP", Items.PLAYER_HEAD, "InfiniLeap™", 1,
                "377d4a206d7757f479f332ec1a2bbbee57cef97568dd88df81f4864aee7d3d98"),
        // Masks are player heads (skins from Hypixel's items resource).
        BONZO_MASK("BONZO_MASK", Items.PLAYER_HEAD, "Bonzo's Mask", 1),
        SPIRIT_MASK("SPIRIT_MASK", Items.PLAYER_HEAD, "Spirit Mask", 1),
        FISHING_ROD("FISHING_ROD", Items.FISHING_ROD, "Fishing Rod", 1);

        final String skyblockId;
        final Item base;
        final String displayName;
        final int count;
        /** A player head's texture hash (textures.minecraft.net), or null. */
        final String skin;

        GiveItem(String skyblockId, Item base, String displayName, int count) {
            this(skyblockId, base, displayName, count, null);
        }

        GiveItem(String skyblockId, Item base, String displayName, int count, String skin) {
            this.skyblockId = skyblockId;
            this.base = base;
            this.displayName = displayName;
            this.count = count;
            this.skin = skin;
        }
    }

    /** Call once from {@code ModBoot#onInitializeClient}, alongside {@code SimAbilities.register()}. */
    public static void register() {
        // A left click is a START_DESTROY_BLOCK packet, and on Hypixel the Dungeon Breaker and a left-click Superboom
        // answer it. AttackBlockCallback fires on the client in startDestroyBlock (SUCCESS sends START and skips
        // local mining) and on the integrated server for every START (non-PASS cancels vanilla's break). The client
        // half only means "no local mining"; the server half is the item, so Auto Routes' raw STARTs work unchanged.
        net.fabricmc.fabric.api.event.player.AttackBlockCallback.EVENT.register(
                (player, level, hand, pos, direction) -> {
                    if (player instanceof ServerPlayer sp) return onServerAttack(sp, hand, pos.immutable(), direction);
                    Minecraft client = Minecraft.getInstance();
                    if (!(SimState.canAct(client) || SimState.isGuest(client)) || player != client.player) {
                        return net.minecraft.world.InteractionResult.PASS;
                    }
                    // Puzzles get the click first (shooting a Creeper Beams lantern is a left click). FAIL, not
                    // SUCCESS: it sends no START, so the breaker or Superboom never also fires on the lantern.
                    if (com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.struckAt(pos.immutable())) {
                        return net.minecraft.world.InteractionResult.FAIL;
                    }
                    // Everything else: no client-side mining (the world is survival), START goes to the server,
                    // which refuses the break itself.
                    return net.minecraft.world.InteractionResult.SUCCESS;
                });
        // The same rule on the break itself: AttackBlockCallback only stops the click that starts a break, while
        // this decides whether a block may be destroyed at all (two gates, a lost room is not recoverable).
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.BEFORE.register(
                (level, player, pos, state, entity) -> {
                    // Fabric fires BEFORE only on the server with the ServerPlayer. Every survival player (host and
                    // co-op guest) is refused; creative passes, but onServerAttack already refuses every START.
                    if (!(player instanceof ServerPlayer sp) || !SimAbilities.simServer(sp) || sp.isCreative()) return true;
                    com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] vanilla break refused for {} at {}",
                            sp.getGameProfile().name(), pos.toShortString());
                    // Nothing breaks through vanilla, not even the Dungeon Breaker: every break goes through
                    // dungeonBreak, the only path that records the block for restoring and spends a charge.
                    return false;
                });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            // The bare command opens the picker; the named subcommands stay for keybinds.
            for (String name : new String[]{"simitem", "item", "items"}) {
                // requires(): outside the sim the command does not exist, so the short names cannot shadow a server command.
                var root = ClientCommands.literal(name)
                        .requires(src -> SimState.canAct(Minecraft.getInstance()))
                        .executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            if (!SimState.canAct(mc)) {
                                ModChat.send("Sim", ModChat.text("Sim items only work inside the sim."));
                                return 1;
                            }
                            mc.execute(() -> mc.setScreenAndShow(new SimItemsScreen(McCompat.screen(mc))));
                            return 1;
                        });
                for (GiveItem item : GiveItem.values()) {
                    root = root.then(ClientCommands.literal(literalName(item))
                            .executes(ctx -> give(item)));
                }
                root = root.then(ClientCommands.literal("all").executes(ctx -> giveAll()));
                dispatcher.register(root);
            }
        });
    }

    private static String literalName(GiveItem item) { return item.name().toLowerCase(java.util.Locale.ROOT); }

    /** The sky id of an item typed as /item names it (its command word or its id, any case), or null. */
    static String idOf(String typed) {
        for (GiveItem item : GiveItem.values()) {
            if (literalName(item).equalsIgnoreCase(typed) || item.skyblockId.equalsIgnoreCase(typed)) return item.skyblockId;
        }
        return null;
    }

    /**
     * Gives one item ({@code /simitem <item>} and {@code /item <item>}, both gated on the sim).
     */
    private static int give(GiveItem item) {
        Minecraft client = Minecraft.getInstance();
        if (!SimState.canAct(client)) {
            fail(client, "sim items only work inside a sim session");
            return 0;
        }
        giveOnServer(client, item);
        ModChat.send("Sim", ModChat.text("Gave you "), ModChat.value(item.displayName));
        return 1;
    }

    private static int giveAll() {
        Minecraft client = Minecraft.getInstance();
        if (!SimState.canAct(client)) {
            fail(client, "sim items only work inside a sim session");
            return 0;
        }
        for (GiveItem item : GiveItem.values()) {
            giveOnServer(client, item);
        }
        ModChat.send("Sim", ModChat.text("Gave you the full sim item set"));
        return 1;
    }

    /** One item as the picker needs it: id and label. */
    public record Entry(String skyblockId, String displayName) {
    }

    /** Every item the sim can hand out, for {@link SimItemsScreen}, derived from the same enum as the commands. */
    public static java.util.List<Entry> entries() {
        java.util.List<Entry> out = new java.util.ArrayList<>();
        for (GiveItem item : GiveItem.values()) {
            out.add(new Entry(item.skyblockId, item.displayName));
        }
        return out;
    }

    /** Everything at once, for the picker's one button. */
    public static void giveEverything(Minecraft client) { giveAll(); }

    /** Named once so the Architect handler cannot drift from the enum. */
    public static final String ARCHITECT_DRAFT_ID = "ARCHITECT_FIRST_DRAFT";

    /**
     * Gives one item by its Skyblock id, for code. Matched against the {@link GiveItem} table, so an unknown id is a
     * quiet no rather than a blank item that does nothing.
     *
     * @return whether the id was one the sim can give
     */
    public static boolean give(Minecraft client, String skyblockId) {
        if (!SimState.canAct(client) || client.player == null || skyblockId == null) return false;
        for (GiveItem item : GiveItem.values()) {
            if (item.skyblockId.equalsIgnoreCase(skyblockId)) {
                giveOnServer(client, item);
                return true;
            }
        }
        return false;
    }

    /** The ids {@link #giveTo} hands out, in the give list's order (a co-op guest's Session page offers them). */
    public static java.util.List<String> giveIds() {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (GiveItem item : GiveItem.values()) ids.add(item.skyblockId);
        return ids;
    }

    /** Server thread: gives {@code sp} one item of the give list (a co-op guest's request); false for any other id. */
    static boolean giveTo(ServerPlayer sp, String skyblockId) {
        for (GiveItem item : GiveItem.values()) {
            if (item.skyblockId.equalsIgnoreCase(skyblockId)) {
                ItemStack stack = build(item);
                if (!sp.getInventory().add(stack)) com.killer560.hub.compat.McEntities.serverDrop(sp, stack);
                return true;
            }
        }
        return false;
    }

    /**
     * Builds the stack on the client thread and hands it to the server's player on the server thread (only the
     * server's inventory persists, as in {@link SimAbilities#teleport}).
     */
    private static void giveOnServer(Minecraft client, GiveItem item) {
        var server = client.getSingleplayerServer();
        if (server == null) return;
        ItemStack stack = build(item);
        var uuid = client.player.getUUID();
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
            if (sp == null) return;
            if (!sp.getInventory().add(stack)) {
                com.killer560.hub.compat.McEntities.serverDrop(sp, stack);
            }
        });
    }

    /**
     * Tuners the sim's teleport items come with: Instant Transmission is 8 blocks plus one per tuner (max four),
     * so four gives the 12 almost everyone plays with and routes are built against.
     */
    private static final int DEFAULT_TUNERS = 4;

    /** Items where a tuner count means anything - the three that carry Instant Transmission. */
    private static final java.util.Set<String> TUNABLE = java.util.Set.of(
            "ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID", "ETHERWARP_CONDUIT");

    /** The exact inverse of {@code ItemNbt.skyblockId}: a plain stack with "id" set in CUSTOM_DATA. */
    private static ItemStack build(GiveItem item) {
        ItemStack stack = item.skin == null ? new ItemStack(item.base, item.count)
                : SimLaunchItems.head(item.skin, item.displayName);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(item.displayName));
        CompoundTag tag = new CompoundTag();
        tag.putString("id", item.skyblockId);
        if (TUNABLE.contains(item.skyblockId)) {
            // The tag Hypixel uses and EtherwarpHopper reads.
            tag.putInt("tuned_transmission", DEFAULT_TUNERS);
        }
        if (TUNABLE.contains(item.skyblockId)) {
            // The etherwarp overlay only draws for an item with ethermerge set or the conduit's id.
            tag.putInt("ethermerge", 1);
        }
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        String skin = SimMasks.skinUrl(item.skyblockId);
        if (skin != null) stack.set(DataComponents.PROFILE, SimMasks.profile(skin));
        applySkyblockTooltip(stack, item.skyblockId);
        return stack;
    }

    /**
     * Gives a stack the tooltip it has on Hypixel. Public: the picker, loadouts, wither keys and secret drops all
     * hand out items.
     */
    public static void applySkyblockTooltip(ItemStack stack, String skyblockId) { SimItemLore.apply(stack, skyblockId); }

    // Abilities SimAbilities does not cover, run on the integrated server in answer to the packet, as Hypixel does.
    // SimAbilities delegates unrecognized ids to useOnServer; START_DESTROY_BLOCK arrives at onServerAttack.
    // Etherwarp items, the wither blades and Tactical Insertion stay in SimAbilities.

    /**
     * A use (or use-on-block) packet with one of this file's items, on the server thread.
     *
     * @param onBlock the block the use-on packet named, or null for a use in the air
     * @return true if the ability fired; false means "not mine" or "declined" (the caller decides what vanilla may do)
     */
    static boolean useOnServer(ServerPlayer sp, String skyblockId, BlockHitResult onBlock) {
        if (skyblockId == null) return false;
        return switch (skyblockId) {
            // Flight, particles and blast live in SimSpiritSceptre; the Terminator has its own file. Both aim from the
            // server player's eye and the rotation the use packet carried (via SimAim), as on Hypixel.
            case "BAT_WAND" -> {
                SimAim.Aim aim = SimAim.of(sp);
                // The rotation exactly as it arrived (Float.toString): crypt and Kill Mimic fire straight down, 90.0.
                com.killer560.hub.util.ModLog.get("killer560smod-sim").info(
                        "[Sim] Spirit Sceptre at {} (pitch {}) yaw {}", sp.blockPosition().toShortString(),
                        Float.toString(sp.getXRot()), Float.toString(sp.getYRot()));
                // A co-op guest's bats are its own (null: the host).
                java.util.UUID guest = SimCoop.isHost(sp) ? null : sp.getUUID();
                SimAbilities.onClient(() -> SimAim.with(aim, () -> SimSpiritSceptre.fire(Minecraft.getInstance(), guest)));
                yield true;
            }
            // Always true so vanilla never starts drawing the bow. Spawns real arrows, uses no ammunition; the fire
            // rate decides whether this click produces one. Right click is always the shot, never Salvation.
            case "TERMINATOR", SimTerminator.MACHINE_GUN_ID -> {
                SimAim.Aim aim = SimAim.of(sp);
                // A co-op guest shoots from itself with its own fire rate (null: the host).
                java.util.UUID guest = SimCoop.isHost(sp) ? null : sp.getUUID();
                int base = SimTerminator.baseArrows(skyblockId);
                int piercing = com.killer560.hub.util.ItemNbt.enchant(sp.getMainHandItem(), "piercing"); // he may swap before the arrow is made
                SimAbilities.onClient(() -> {
                    if (SimTerminator.readyToFire(guest)) {
                        SimAim.with(aim, () -> SimTerminator.shootBow(Minecraft.getInstance(), guest, base, piercing));
                    }
                });
                yield true;
            }
            case "BONZO_STAFF", "STARRED_BONZO_STAFF", "JERRY_STAFF" -> SimLaunchItems.use(sp, skyblockId);
            case "ARCHITECT_FIRST_DRAFT" -> architectDraft(sp);
            case "SPIRIT_LEAP", "INFINITE_SPIRIT_LEAP" -> SimLeap.use(sp, skyblockId);
            case "SUPERBOOM_TNT" -> {
                if (onBlock != null) {
                    yield superboom(sp, onBlock.getBlockPos().immutable(), onBlock.getDirection());
                }
                BlockHitResult hit = lookedAtBlock(sp);
                if (hit == null) {
                    failOnServer("not looking at a block");
                    yield false;
                }
                // getDirection() points OUT of the block, toward him, so the chamber is behind it.
                yield superboom(sp, hit.getBlockPos().immutable(), hit.getDirection());
            }
            // No Dungeon Breaker here (left-click tool, see onServerAttack: on the right-click path it broke the
            // block in front instead of opening a chest). Ender pearls are plain vanilla.
            default -> false;
        };
    }

    /**
     * Whether a right-click with this item is one of ours and must not reach vanilla (asked by both halves in
     * {@code SimAbilities}). An id not in here falls through, so a chest opens with the Dungeon Breaker in hand.
     */
    public static boolean consumesUse(String skyblockId) {
        if (skyblockId == null) return false;
        return switch (skyblockId) {
            case "BAT_WAND", "TERMINATOR", SimTerminator.MACHINE_GUN_ID, "ARCHITECT_FIRST_DRAFT", "SUPERBOOM_TNT", "BONZO_STAFF", "STARRED_BONZO_STAFF",
                 "JERRY_STAFF", "SPIRIT_LEAP", "INFINITE_SPIRIT_LEAP" -> true;
            // Pearls (vanilla) and the Dungeon Breaker (left-click tool) are deliberately absent.
            default -> false;
        };
    }

    /**
     * A START_DESTROY_BLOCK packet in the sim, on the server thread: the Dungeon Breaker, a left-click Superboom,
     * or nothing - nothing breaks through vanilla in here. Always consumes, so vanilla's survival break never
     * starts (an insta-break block such as a torch would otherwise go on the first packet).
     */
    private static net.minecraft.world.InteractionResult onServerAttack(ServerPlayer sp,
                                                                        net.minecraft.world.InteractionHand hand,
                                                                        BlockPos pos,
                                                                        net.minecraft.core.Direction face) {
        if (!SimAbilities.simServer(sp)) return net.minecraft.world.InteractionResult.PASS;
        if (SimCoop.isGuestUse(sp, sp.level()) && com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.isLantern(pos)) {
            // A co-op guest's lantern hit arrives here as its START and is judged from its own eye, on the client thread.
            net.minecraft.world.phys.Vec3 eye = sp.getEyePosition();
            Minecraft.getInstance().execute(() -> com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.struckAt(pos, eye));
            return net.minecraft.world.InteractionResult.SUCCESS;
        }
        if (SimDoors.punch(sp, pos)) return net.minecraft.world.InteractionResult.SUCCESS;
        String id = com.killer560.hub.util.ItemNbt.skyblockId(sp.getItemInHand(hand));
        if ("DUNGEONBREAKER".equals(id)) {
            // One charge per block per press. A held button sends START every tick (the client half consumes the
            // click, so isDestroying never latches), so a START for the block just broken while its previous START is
            // fresh is the same press and refused. Keyed on the block: sweeping along a wall pays per block, as on
            // Hypixel; releasing lets the window lapse.
            long now = sp.level().getServer().getTickCount();
            if (pos.equals(lastBreakPos) && now - lastBreakTick <= HELD_START_GAP_TICKS) {
                lastBreakTick = now;
                return net.minecraft.world.InteractionResult.SUCCESS;
            }
            if (dungeonBreak(sp, pos)) {
                lastBreakPos = pos;
                lastBreakTick = now;
            }
            return net.minecraft.world.InteractionResult.SUCCESS;
        }
        // Left click works as well as right (useOnServer); it is also Auto Routes' BOOM node (START/ABORT at the block).
        if ("SUPERBOOM_TNT".equals(id)) {
            superboom(sp, pos, face);
        }
        return net.minecraft.world.InteractionResult.SUCCESS;
    }

    /** The block a held breaker last broke, and the server tick of the latest START for it. Server thread. */
    private static BlockPos lastBreakPos;
    private static long lastBreakTick;

    /** How many server ticks apart two STARTs for one block still count as the same held press. */
    private static final int HELD_START_GAP_TICKS = 3;

    /** Hypixel takes no Superboom within 400 ms of his last one it took; a refused one makes no explosion. */
    private static final int BOOM_COOLDOWN_TICKS = 8;
    private static final java.util.Map<java.util.UUID, Long> LAST_BOOM = new java.util.concurrent.ConcurrentHashMap<>();
    /** Testkit hook (dev builds only): another cooldown in server ticks, 0 = Hypixel's. */
    private static volatile int testBoomGap;

    public static void testBoomGap(int ticks) {
        testBoomGap = ticks;
        LAST_BOOM.clear();
    }

    /**
     * Superboom, detonated on {@code target} hit on {@code face}, on the server thread, from a use, use-on-block or
     * START_DESTROY_BLOCK packet. One that opens a crypt counts toward the score (five crypts, five bonus points),
     * recognized by the blocks it breaks.
     */
    private static boolean superboom(ServerPlayer sp, BlockPos target, net.minecraft.core.Direction face) {
        if (target == null || face == null) return false;
        long now = sp.level().getGameTime();
        long since = now - LAST_BOOM.getOrDefault(sp.getUUID(), Long.MIN_VALUE / 2); // below 0: that one was in another world
        if (since >= 0 && since < (testBoomGap > 0 ? testBoomGap : BOOM_COOLDOWN_TICKS)) return true;
        LAST_BOOM.put(sp.getUUID(), now);
        // Hypixel's order: the explosion in the middle of the block in front of the face, then the blocks, then the ack.
        Vec3 front = Vec3.atCenterOf(target.relative(face));
        sp.level().playSound(null, front.x, front.y, front.z, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(),
                net.minecraft.sounds.SoundSource.BLOCKS, 1f, 0.8f + sp.getRandom().nextFloat() * 0.19f);
        ((ServerLevel) sp.level()).sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER,
                front.x, front.y, front.z, 1, 0, 0, 0, 0);
        if (com.killer560.hub.bosssim.BossFight.superboomGate((ServerLevel) sp.level(), target)) return true;
        Minecraft client = Minecraft.getInstance();
        BlockPos center = target.immutable();
        {
            ServerLevel level = (ServerLevel) sp.level();
            kept = SimKeptBricks.inWorld();
            // The whole connected wall of fragile blocks is blown (not a 3x3 cube). One crypt test, on the block aimed
            // at and BEFORE anything is destroyed (the blast joins the chamber to the room), counted once per
            // detonation or one charge would pay the bonus several times.
            BlockState aimed = level.getBlockState(center);
            // A section of smooth stone slabs is a crypt: at least MIN_CRYPT_SLABS connected (a lone slab is
            // decoration). The cracked-brick path is unchanged (chamberBehind), since cracked brick is decoration
            // almost everywhere (docs/SIM.md).
            boolean slabRun = aimed.is(net.minecraft.world.level.block.Blocks.SMOOTH_STONE_SLAB);
            java.util.List<BlockPos> slabSection = slabRun
                    ? connectedSlabs(level, center) : java.util.List.of();
            boolean slabCrypt = slabRun && isCryptRun(level, slabSection);
            boolean aimedCracked = aimed.is(net.minecraft.world.level.block.Blocks.CRACKED_STONE_BRICKS)
                    || aimed.is(net.minecraft.world.level.block.Blocks.INFESTED_CRACKED_STONE_BRICKS);
            // Air cells of every crypt chamber already claimed this detonation, so two bricks of one wall (or two
            // walls of one chamber) open ONE crypt and drop one zombie.
            java.util.Set<BlockPos> chambers = new java.util.HashSet<>();
            java.util.Set<BlockPos> aimedChamber = aimedCracked && !slabCrypt ? chamberBehind(level, center) : null;
            boolean wallCrypt = aimedChamber != null;
            java.util.LinkedHashSet<BlockPos> targets = new java.util.LinkedHashSet<>();
            // Where each opened crypt's zombie stands: under a slab crypt's lid; behind a wall crypt's wall (getDirection()
            // points out toward him, so the opposite is the chamber).
            java.util.List<BlockPos> cryptZombies = new java.util.ArrayList<>();
            // A crypt takes its whole slab (a wall is cracked brick interleaved with plain and mossy brick a
            // fragile-only fill cannot cross); anything else keeps the fragile-only fill (docs/SIM.md).
            if (slabCrypt) {
                targets.addAll(withStairsAndFloor(level, slabSection));
                cryptZombies.add(cryptMiddle(slabSection));
            } else if (wallCrypt) {
                chambers.addAll(aimedChamber);
                targets.addAll(wallSlab(level, center, face));
                cryptZombies.add(center.relative(face.getOpposite()));
            } else {
                targets.addAll(connectedFragile(level, center));
            }
            // Everything else in reach too, each crypt opened with its own zombie. Reach is a real 3-block radius from
            // where the charge lands (the center of the face hit) to each block's box. Anything breakable in reach
            // takes its whole group: a crypt goes whole, a prince with its whole tomb (SimPrince.tombOf), a cracked
            // brick with its connected chain of fragile blocks even past 3 blocks; decorative cracked brick in reach too.
            Vec3 boom = boomPoint(center, face);
            java.util.Set<BlockPos> seenSlabs = new java.util.HashSet<>(slabSection);
            int chains = 0;
            int scan = SUPERBOOM_CRYPT_REACH + 1;   // one further, so a crypt touched only by its rim is found
            for (int dx = -scan; dx <= scan; dx++) {
                for (int dz = -scan; dz <= scan; dz++) {
                    for (int dy = -scan; dy <= scan; dy++) {
                        BlockPos p = center.offset(dx, dy, dz).immutable();
                        BlockState st = level.getBlockState(p);
                        if (st.is(net.minecraft.world.level.block.Blocks.SMOOTH_STONE_SLAB) && seenSlabs.add(p)) {
                            java.util.List<BlockPos> run = connectedSlabs(level, p);
                            seenSlabs.addAll(run);
                            if (isCryptRun(level, run) && !targets.contains(p)) {
                                java.util.List<BlockPos> crypt = withStairsAndFloor(level, run);
                                if (anyInReach(boom, crypt)) {
                                    targets.addAll(crypt);
                                    cryptZombies.add(cryptMiddle(run));
                                }
                            }
                        } else if (isFragile(st) && !targets.contains(p) && !kept.contains(p) && inReach(boom, p)) {
                            if (st.is(net.minecraft.world.level.block.Blocks.CRACKED_STONE_BRICKS)
                                    || st.is(net.minecraft.world.level.block.Blocks.INFESTED_CRACKED_STONE_BRICKS)) {
                                net.minecraft.core.Direction side = chamberSide(level, p, chambers);
                                if (side != null) {
                                    targets.addAll(wallSlab(level, p, side));
                                    cryptZombies.add(p.relative(side));
                                }
                            }
                            targets.addAll(fragileChain(level, p, center));
                            chains++;
                        }
                    }
                }
            }
            // Every prince any of whose tomb is in reach goes whole (SimPrince.extrasOf); asked before anything breaks.
            java.util.List<BlockPos> tombs = SimPrince.tombsInReach(level, center, b -> inReach(boom, b));
            targets.addAll(tombs);
            for (BlockPos here : java.util.List.copyOf(targets)) {
                if (SimPrince.isPrince(here)) {
                    targets.addAll(SimPrince.tombOf(level, here));
                }
            }
            boolean openedCrypt = !cryptZombies.isEmpty();
            BlockPos princeAt = null;
            int broken = 0;
            for (BlockPos here : targets) {
                // What a blast never takes, whichever group brought it in: a secret, and anything unbreakable.
                BlockState was = level.getBlockState(here);
                if (was.isAir() || kept.contains(here) || isSecretBlock(level, here) || was.getDestroySpeed(level, here) < 0 || SimDoors.isLockedDoorBlock(here)
                        || was.getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock) continue; // a fire stays, so what it protects stays
                // The prince is the golden crypt already in the room; only the first of a run scores.
                if (SimPrince.isPrince(here) && SimPrince.blow(here)) {
                    princeAt = here;
                }
                // Not remembered, so it never comes back (a blown crypt stays open); the Dungeon Breaker's blocks
                // do regrow via SimBreakerState, and sharing it made a blown crypt reseal.
                level.destroyBlock(here, false, sp, 512);
                broken++;
            }
            // Logged every detonation, deliberately not chat (a Superboom at plain stone is silent, as on Hypixel).
            LOGGER.info("Sim superboom at {} face {}: aimed block {}, crypts opened={} (aimed: slab={}, cracked={},"
                            + " sealsAChamber={}), prince={}, fragile chains in reach={}, prince tomb blocks={},"
                            + " {} block(s) broken",
                    center, face,
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(aimed.getBlock()),
                    cryptZombies.size(), slabCrypt ? slabSection.size() : 0, aimedCracked, wallCrypt,
                    princeAt != null, chains, tombs.size(), broken);
            if (broken == 0) return true;
            if (openedCrypt) {
                // The crypt point comes when its undead dies (SimMobs.spawnCrypt). One zombie per crypt opened, in the
                // chamber (not above(), inside the stonework), and not starred: it does not count toward a clear.
                for (BlockPos spot : cryptZombies) {
                    SimMobs.spawnCrypt(client, spot, false);
                }
                // King Midas: its gold altar is the room's one crypt (a 35-slab lid); opening it spawns King Midas,
                // starred (his death clears the room), in the tomb.
                for (BlockPos spot : cryptZombies) {
                    if (SimMiniboss.Name.KING_MIDAS.text().equals(SimWhere.roomNameAt(spot))) {
                        LOGGER.info("Sim superboom opened the King Midas altar at {} - King Midas spawns", spot);
                        SimMobs.spawnMiniboss(client, spot, SimMiniboss.Name.KING_MIDAS, true);
                        break;
                    }
                }
            }
            if (princeAt != null) {
                boolean scored = SimPrince.takeScore();
                // Not starred either; its point and "A Prince falls. +1 Bonus Score" come when this zombie dies.
                SimMobs.spawnCrypt(client, princeAt.above(), scored);
                client.execute(() -> ModChat.send("Sim", ModChat.text("You opened the "),
                        ModChat.value("prince"), scored ? ModChat.text("") : ModChat.dim(" (no score - "
                                + "the run has already had its prince point)")));
            }
            // Not consumed in the sim: practice runs never run out. No chat line (silent on Hypixel).
        }
        return true;
    }

    /** How big a sealed pocket may be and still count as a crypt chamber. */
    private static final int CRYPT_CHAMBER_MAX = 48;

    /**
     * Blocks a Superboom may break: the fragile walls only (a crypt's cracked brick, the chiseled brick sealing a
     * passage, cobwebs standing in for them); everything else it is pointed at is unaffected.
     */
    private static boolean isFragile(BlockState state) {
        return state.is(net.minecraft.world.level.block.Blocks.CRACKED_STONE_BRICKS)
                || state.is(net.minecraft.world.level.block.Blocks.INFESTED_CRACKED_STONE_BRICKS)
                || state.is(net.minecraft.world.level.block.Blocks.CHISELED_STONE_BRICKS)
                || state.is(net.minecraft.world.level.block.Blocks.INFESTED_CHISELED_STONE_BRICKS)
                || state.is(net.minecraft.world.level.block.Blocks.INFESTED_STONE_BRICKS)
                || state.is(net.minecraft.world.level.block.Blocks.COBWEB);
    }

    /**
     * Architect's First Draft: resets the puzzle in the room you are in, and is consumed. With no floor built (a
     * standalone arena) it resets every failed puzzle.
     */
    private static boolean architectDraft(ServerPlayer sp) {
        // Consumed only when it reset something (only failed puzzles and Boulder can be); shrunk on the server thread.
        var stack = sp.getInventory().getSelectedItem();
        var server = sp.level().getServer();
        boolean floor = !SimRoomIndex.placedView().isEmpty();
        String room = floor ? SimWhere.roomNameAt(sp.blockPosition()) : null;
        SimAbilities.onClient(() -> {
            int n = floor ? com.killer560.hub.roomsim.puzzles.SimPuzzles.resetInRoom(room)
                    : com.killer560.hub.roomsim.puzzles.SimPuzzles.resetForPlayer();
            if (n > 0) {
                server.execute(() -> stack.shrink(1));
                ModChat.send("Sim", ModChat.text("Puzzle reset"));
            } else {
                ModChat.send("Sim", ModChat.dim("Nothing to reset - only a failed puzzle (or Boulder) in the room you are in can be reset"));
            }
        });
        return true;
    }

    /**
     * Builds a sim item from its Skyblock id (a fragged item's gives the plain one), or an empty stack when the id is not
     * one of ours (public for {@link SimLoadout}).
     */
    public static ItemStack build(String skyblockId) {
        for (GiveItem item : GiveItem.values()) {
            if (item.skyblockId.equals(ItemNbt.baseId(skyblockId))) return build(item);
        }
        return ItemStack.EMPTY;
    }

    /**
     * Whether a Dungeonbreaker swing at {@code target} is in a puzzle room: true when either the player or the block
     * is (no use while standing in one, none reaching into one through the wall). The room is the nearest grid cell,
     * not an inversion of {@link DungeonLayout#cellCenter} (off-by-one at every boundary); 121 distances per click is free.
     */
    private static boolean inPuzzleRoom(ServerPlayer sp, BlockPos target) {
        return isPuzzleCell(nearestCell(target)) || isPuzzleCell(nearestCell(sp.blockPosition()));
    }

    private static boolean isPuzzleCell(int cell) {
        if (cell < 0) return false;
        String name = SimRoomIndex.nameAtCell(cell);
        return name != null && "PUZZLE".equals(SimFloorGen.typeOf(name));
    }

    /** The 11x11 grid cell whose center is closest to {@code at}, or -1 when the grid is empty. */
    private static int nearestCell(BlockPos at) {
        int best = -1;
        long bestDist = Long.MAX_VALUE;
        int cells = DungeonLayout.GRID * DungeonLayout.GRID;
        for (int i = 0; i < cells; i++) {
            BlockPos centre = DungeonLayout.cellCenter(i);
            long dx = centre.getX() - at.getX();
            long dz = centre.getZ() - at.getZ();
            long dist = dx * dx + dz * dz;
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        return best;
    }

    /**
     * Whether this block is one of the floor's secrets. Tested by block as well as position: a captured room's own
     * chests are secrets too, and {@code SimSecrets.PLACED_CHESTS} holds only the added ones. The soul lantern
     * (wither essence) and lever (redstone key) are {@code SimSecrets}' stand-ins; protecting Water Board's lever
     * is correct too.
     */
    private static boolean isSecretBlock(ServerLevel level, BlockPos target) {
        var state = level.getBlockState(target);
        return state.is(net.minecraft.world.level.block.Blocks.CHEST)
                || state.is(net.minecraft.world.level.block.Blocks.TRAPPED_CHEST)
                || state.is(net.minecraft.world.level.block.Blocks.SOUL_LANTERN)
                || state.is(net.minecraft.world.level.block.Blocks.LEVER)
                || SimSecrets.PLACED_CHESTS.contains(target);
    }

    /**
     * A Dungeonbreaker break of {@code at}, on the server thread, in answer to a START_DESTROY_BLOCK packet - a
     * held left click, or Auto Routes' breaker node, which on Hypixel sends one raw START per block and never aims
     * (block breaking is range-checked, not look-checked). Every rule applies to both: locked before a generated
     * floor starts, refused in puzzle rooms and on secrets (no charge spent), one charge per block, and the block
     * comes back.
     *
     * @return true when a charge was spent and the block broken
     */
    private static boolean dungeonBreak(ServerPlayer sp, BlockPos at) {
        // Not on a generated floor before the run has started (hasStarted, not isRunning: the lock must not come
        // back once it has). Silent.
        if (SimState.isGeneratedFloor() && !SimRun.hasStarted()) {
            return false;
        }
        if (at == null) return false;
        final BlockPos target = at.immutable();
        ServerLevel level = (ServerLevel) sp.level();
        // Not in a puzzle room (the real item's rule) and not on a secret; both refusals come BEFORE trySpend, so
        // they cost no charge. Not in the boss sim: a stale floor index named a puzzle cell near the arena and
        // refused every boss pick.
        if (!com.killer560.hub.bosssim.BossFight.running() && (inPuzzleRoom(sp, target)
                || SimAbilities.isTeleportMaze(SimState.roomNameAt(sp.getBlockX(), sp.getBlockZ())))) {
            failOnServer("the Dungeonbreaker does not work in puzzle rooms");
            return false;
        }
        if (SimBreakRules.refuses(level, target)) {
            return false;
        }
        if (isSecretBlock(level, target)) {
            return false;
        }
        // Nothing to break (air, or a negative destroy speed such as Boulder's barrier ceiling): no charge spent.
        BlockState before = level.getBlockState(target);
        if (before.isAir() || before.getDestroySpeed(level, target) < 0) return false;
        if (!SimBreakerState.trySpend()) {
            // Hypixel's line, word for word, at Hypixel's pace (once a second, never one per click).
            long now = System.currentTimeMillis();
            if (now - lastNoChargesMs >= 1000L) {
                lastNoChargesMs = now;
                failOnServer("no Dungeonbreaker charges left");
                sp.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                        "You don't have enough charges to break this block right now!").withStyle(net.minecraft.ChatFormatting.RED));
            }
            return false;
        }
        breakIfBreakable(level, target, sp);
        return true;
    }

    /** Skips air and anything with a negative destroy speed (bedrock, barriers). */
    private static void breakIfBreakable(ServerLevel level, BlockPos pos, ServerPlayer breaker) {
        if (SimDoors.isLockedDoorBlock(pos)) return;
        BlockState state = level.getBlockState(pos);
        // Remembered before it goes, so it can come back.
        if (!state.isAir()) {
            SimBreakerState.remember(level, pos, state);
        }
        if (state.isAir() || state.getDestroySpeed(level, pos) < 0) return;
        level.destroyBlock(pos, false, breaker, 512);
    }

    /** What the SERVER player is looking at within reach, on the server's level - for a Superboom used in the air. */
    private static BlockHitResult lookedAtBlock(ServerPlayer sp) {
        Vec3 eye = sp.getEyePosition();
        Vec3 look = sp.getLookAngle();
        Vec3 end = eye.add(look.scale(LOOK_RANGE));
        BlockHitResult hit = sp.level().clip(new ClipContext(
                eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, sp));
        return hit != null && hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }

    private static void fail(Minecraft client, String why) { ModChat.send("Sim", ModChat.dim(why)); }

    /** When the sim last said Hypixel's "not enough charges" line (server thread only). */
    private static long lastNoChargesMs = 0L;

    private static void failOnServer(String why) { LOGGER.info("[Sim] {}", why); }
    /** How many connected smooth stone slabs make a crypt rather than a decorative slab. */
    private static final int MIN_CRYPT_SLABS = 4;

    /** How far from where a Superboom lands a crypt still counts as hit: a one-block gap is two blocks away. */
    private static final int SUPERBOOM_CRYPT_REACH = com.killer560.hub.dungeon.DashModel.SUPERBOOM_CRYPT_REACH;

    /** How far a fragile chain may run from the hit block horizontally: half a room tile, so it stays in the room. */
    private static final int SUPERBOOM_CHAIN_SPAN = 15;

    /** Where the charge goes off (dungeon/DashModel, shared with Auto Superboom). */
    public static Vec3 boomPoint(BlockPos hit, net.minecraft.core.Direction face) {
        return com.killer560.hub.dungeon.DashModel.boomPoint(hit, face);
    }

    public static boolean inReach(Vec3 boom, BlockPos p) {
        return com.killer560.hub.dungeon.DashModel.boomInReach(boom, p);
    }

    private static boolean anyInReach(Vec3 boom, java.util.Collection<BlockPos> blocks) {
        for (BlockPos b : blocks) {
            if (inReach(boom, b)) return true;
        }
        return false;
    }

    /**
     * The six-way connected chain of fragile blocks containing {@code start}, however far past the reach it runs.
     * Bounded at {@link #SUPERBOOM_MAX_BLOCKS} and {@link #SUPERBOOM_CHAIN_SPAN} horizontally, so it stays in the room.
     */
    private static java.util.List<BlockPos> fragileChain(ServerLevel level, BlockPos start, BlockPos hit) {
        java.util.List<BlockPos> found = floodFrom(start, next -> Math.abs(next.getX() - hit.getX()) <= SUPERBOOM_CHAIN_SPAN
                && Math.abs(next.getZ() - hit.getZ()) <= SUPERBOOM_CHAIN_SPAN
                && isFragile(level.getBlockState(next)));
        if (found.size() >= SUPERBOOM_MAX_BLOCKS) {
            LOGGER.info("Sim superboom: fragile chain from {} hit the {}-block cap", start, SUPERBOOM_MAX_BLOCKS);
        }
        return found;
    }

    /** Whether a slab run is a crypt lid: at least {@link #MIN_CRYPT_SLABS}, and not part of a prince (Big Red Flag's
     *  prince is ringed by smooth stone slabs - SimPrince's lid rule - and is a prince, not a crypt as well). */
    private static boolean isCryptRun(ServerLevel level, java.util.List<BlockPos> run) {
        if (run.size() < MIN_CRYPT_SLABS) return false;
        int bottom = 0;
        for (BlockPos p : run) {
            if (SimPrince.isPart(p)) return false;
            BlockState st = level.getBlockState(p);
            if (st.getValue(net.minecraft.world.level.block.SlabBlock.TYPE)
                    == net.minecraft.world.level.block.state.properties.SlabType.BOTTOM) {
                bottom++;
            }
        }
        // CryptScanner's rule: a lid is mostly bottom slabs; top slabs are a ledge or eave (Big Red Flag's prince).
        return bottom * 2 > run.size();
    }

    /**
     * The crypt chamber behind a cracked brick, as its air cells, or null for ordinary decoration: a flood fill of
     * the air behind it that stays within {@value #CRYPT_CHAMBER_MAX} blocks. Run BEFORE anything is destroyed, since
     * the blast joins the chamber to the room.
     */
    private static java.util.Set<BlockPos> chamberBehind(ServerLevel level, BlockPos wall) {
        for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
            java.util.Set<BlockPos> air = chamberFrom(level, wall.relative(dir).immutable());
            if (air != null) return air;
        }
        return null;
    }

    /**
     * Which side of a cracked brick a crypt chamber not yet in {@code claimed} lies on, or null. A chamber found is
     * added to {@code claimed}, so a second brick of the same crypt answers null.
     */
    private static net.minecraft.core.Direction chamberSide(ServerLevel level, BlockPos wall,
                                                            java.util.Set<BlockPos> claimed) {
        for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
            BlockPos start = wall.relative(dir).immutable();
            if (claimed.contains(start)) return null;
            java.util.Set<BlockPos> air = chamberFrom(level, start);
            if (air != null) {
                claimed.addAll(air);
                return dir;
            }
        }
        return null;
    }

    /** The air pocket from {@code start} when it is a sealed chamber of at most {@link #CRYPT_CHAMBER_MAX}, else null. */
    private static java.util.Set<BlockPos> chamberFrom(ServerLevel level, BlockPos start) {
        if (!level.getBlockState(start).isAir()) return null;
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        seen.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            BlockPos at = queue.poll();
            for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                BlockPos next = at.relative(d).immutable();
                if (seen.contains(next) || !level.getBlockState(next).isAir()) continue;
                if (seen.size() >= CRYPT_CHAMBER_MAX) {
                    return null;   // too big to be a crypt - this is the room
                }
                seen.add(next);
                queue.add(next);
            }
        }
        return seen;
    }

    /** The connected run of {@code smooth_stone_slab} containing {@code start}, capped at 256. */
    private static java.util.List<BlockPos> connectedSlabs(ServerLevel level, BlockPos start) {
        java.util.List<BlockPos> found = new java.util.ArrayList<>();
        if (!level.getBlockState(start).is(net.minecraft.world.level.block.Blocks.SMOOTH_STONE_SLAB)) return found;
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        queue.add(start.immutable());
        seen.add(start.immutable());
        while (!queue.isEmpty() && found.size() < 256) {
            BlockPos here = queue.removeFirst();
            found.add(here);
            // Horizontal only: a six-way fill would climb slab stacks and open a shaft through several floors.
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                BlockPos next = here.relative(dir).immutable();
                if (seen.add(next)
                        && level.getBlockState(next)
                        .is(net.minecraft.world.level.block.Blocks.SMOOTH_STONE_SLAB)) {
                    queue.add(next);
                }
            }
        }
        return found;
    }

    /**
     * Where a slab crypt's undead stands: under the slab nearest the middle of its lid. Not the slab the scan met
     * first, which is a different corner per room rotation (in Old Trap it was the cell the Auto Trap route walks onto).
     */
    private static BlockPos cryptMiddle(java.util.List<BlockPos> run) {
        double mx = 0;
        double mz = 0;
        for (BlockPos p : run) {
            mx += p.getX();
            mz += p.getZ();
        }
        mx /= run.size();
        mz /= run.size();
        BlockPos best = run.get(0);
        for (BlockPos p : run) {
            if (Math.hypot(p.getX() - mx, p.getZ() - mz) < Math.hypot(best.getX() - mx, best.getZ() - mz) - 1e-9) {
                best = p;
            }
        }
        return best.below();
    }

    /**
     * A slab crypt's slabs, plus the stone brick stairs touching them (its rim) and the course under slabs and
     * stairs. Not a fill of its own: a floor is full of stairs and a fill would chew a trench.
     */
    private static java.util.List<BlockPos> withStairsAndFloor(ServerLevel level,
                                                               java.util.List<BlockPos> slabs) {
        java.util.LinkedHashSet<BlockPos> out = new java.util.LinkedHashSet<>(slabs);
        java.util.List<BlockPos> stairs = new java.util.ArrayList<>();
        for (BlockPos slab : slabs) {
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                BlockPos next = slab.relative(dir).immutable();
                if (level.getBlockState(next).is(net.minecraft.world.level.block.Blocks.STONE_BRICK_STAIRS)
                        && out.add(next)) {
                    stairs.add(next);
                }
            }
        }
        for (BlockPos slab : slabs) {
            addFloorCourse(level, out, slab.below().immutable());
        }
        for (BlockPos stair : stairs) {
            addFloorCourse(level, out, stair.below().immutable());
        }
        return new java.util.ArrayList<>(out);
    }

    /**
     * Adds the block directly under a removed slab or stair (one layer): whatever is there, except air, block
     * entities (chests, skulls, secrets) and the world's floor.
     */
    private static void addFloorCourse(ServerLevel level, java.util.Set<BlockPos> out, BlockPos under) {
        BlockState below = level.getBlockState(under);
        if (below.isAir() || below.hasBlockEntity()
                || below.is(net.minecraft.world.level.block.Blocks.BEDROCK)
                || below.is(net.minecraft.world.level.block.Blocks.BARRIER)
                || below.is(net.minecraft.world.level.block.Blocks.LEVER)
                || below.is(net.minecraft.world.level.block.Blocks.SOUL_LANTERN)) {
            return;
        }
        out.add(under);
    }

    private static java.util.List<BlockPos> connectedFragile(ServerLevel level, BlockPos start) {
        if (!isFragile(level.getBlockState(start)) && !SimPrince.isPrince(start)) return new java.util.ArrayList<>();
        return floodFrom(start, next -> isFragile(level.getBlockState(next)) || SimPrince.isPrince(next));
    }

    /** The kept bricks of the floor's rooms ({@link SimKeptBricks}), read at the start of each detonation. */
    private static java.util.Set<BlockPos> kept = java.util.Set.of();

    /** Six-way flood fill from {@code start} over positions {@code take} accepts, capped at {@link #SUPERBOOM_MAX_BLOCKS}. */
    private static java.util.List<BlockPos> floodFrom(BlockPos start, java.util.function.Predicate<BlockPos> take) {
        java.util.List<BlockPos> found = new java.util.ArrayList<>();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        queue.add(start.immutable());
        seen.add(start.immutable());
        while (!queue.isEmpty() && found.size() < SUPERBOOM_MAX_BLOCKS) {
            BlockPos here = queue.poll();
            found.add(here);
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
                BlockPos next = here.relative(dir).immutable();
                if (seen.add(next) && !kept.contains(next) && take.test(next)) {
                    queue.add(next);
                }
            }
        }
        return found;
    }

    /** A ceiling on one detonation, so connected stonework cannot turn a click into a server stall. */
    private static final int SUPERBOOM_MAX_BLOCKS = 256;

    /** How wide across the wall one charge reaches, from the block he aimed at. */
    private static final int SUPERBOOM_WALL_PLANE = 2;

    /** How deep INTO the wall one charge reaches. Two is a wall; more is a tunnel. */
    private static final int SUPERBOOM_WALL_DEPTH = 2;

    /** The stone-brick family a crypt wall is built from; plain stone is out, or a brick set in a stone wall bites the room. */
    private static boolean isWallMaterial(BlockState state) {
        return isFragile(state)
                || state.is(net.minecraft.world.level.block.Blocks.STONE_BRICKS)
                || state.is(net.minecraft.world.level.block.Blocks.MOSSY_STONE_BRICKS)
                || state.is(net.minecraft.world.level.block.Blocks.STONE_BRICK_STAIRS)
                || state.is(net.minecraft.world.level.block.Blocks.STONE_BRICK_SLAB)
                || state.is(net.minecraft.world.level.block.Blocks.MOSSY_STONE_BRICK_STAIRS)
                || state.is(net.minecraft.world.level.block.Blocks.MOSSY_STONE_BRICK_SLAB);
    }

    /**
     * The wall around {@code start}: a slab thin along the aimed face and wide across it (a wall, not a tunnel).
     */
    private static java.util.List<BlockPos> wallSlab(ServerLevel level, BlockPos start,
                                                     net.minecraft.core.Direction face) {
        net.minecraft.core.Direction.Axis normal = face.getAxis();
        return floodFrom(start, next -> withinSlab(start, next, normal)
                && (isWallMaterial(level.getBlockState(next)) || SimPrince.isPrince(next)));
    }

    /** Whether this position is still inside the slab: near the aimed face, and shallow into it. */
    private static boolean withinSlab(BlockPos start, BlockPos at, net.minecraft.core.Direction.Axis normal) {
        int dx = Math.abs(at.getX() - start.getX());
        int dy = Math.abs(at.getY() - start.getY());
        int dz = Math.abs(at.getZ() - start.getZ());
        int alongNormal = normal.choose(dx, dy, dz);
        int acrossA = normal == net.minecraft.core.Direction.Axis.X ? dy : dx;
        int acrossB = normal == net.minecraft.core.Direction.Axis.Z ? dy : dz;
        return alongNormal < SUPERBOOM_WALL_DEPTH
                && acrossA <= SUPERBOOM_WALL_PLANE && acrossB <= SUPERBOOM_WALL_PLANE;
    }

}
