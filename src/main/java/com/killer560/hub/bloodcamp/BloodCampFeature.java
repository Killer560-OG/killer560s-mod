package com.killer560.hub.bloodcamp;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.WorldRenderUtils;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McRender;
import com.killer560.hub.compat.McCompat;

/**
 * Blood Camp - killer560's request: "use another mod's blood mob tracer thing it already has, then add a
 * triggerbot option so if i am looking at the right hitbox as the timer expires then it will left click
 * on the mob." Real mechanic and every constant below own confirmed,
 * compiling {@code BloodCamp.kt} (cloned reference, 2026-09-14) - the Blood Room "Blood Camp" mechanic,
 * present on every floor and skipped once the boss fight starts: a real {@code Zombie} wearing a real specific player-head skin is the Watcher, and real
 * {@code ArmorStand} entities wearing one of a real fixed set of player-head skins are the blood mobs,
 * both identified by their head skull's real texture value (not a guess - the exact real base64 values
 * in {@link #WATCHER_SKULL_TEXTURES}/{@link #MOB_SKULL_TEXTURES} are copied verbatim from that source).
 * <p>
 * A blood mob doesn't respawn as a new entity - the SAME entity periodically repositions, tracked via
 * real {@code ClientboundMoveEntityPacket} deltas and extrapolated forward (matching the real
 * math) to predict where it's about to settle ({@code endVector}) before it visibly arrives there, and a
 * real countdown (also the real formula) estimates when it'll be vulnerable again.
 * <p>
 * Extras killer560 asked for beyond the real feature: a Trigger Bot (real left-click once the
 * countdown expires AND the player's real crosshair is on that exact spot - see {@link #aimedAt} for why
 * "on that spot" is ray-traced here rather than read off {@code Minecraft#hitResult}), a Kill Popup for the
 * Watcher's own move schedule ({@link BloodCampMoveTimer}), a Trigger Offset of -10..10 ticks from the kill
 * timer for exactly when that click fires, one click per mob unless it missed (then it is retried), a
 * spawn-overlay-only mode with no clicking at all, and an "aura" ({@link BloodCampAim}) that turns him toward
 * the mob due next with a human-looking mouse movement. Both only act inside the Blood Room. The aura's rotation math follows this mod's own
 * standing rule: Hypixel tracks a real player's yaw as a continuously running, uncapped value, so this
 * never wraps/clamps the stored rotation at 0-360 - it only ever computes a bounded DELTA (via
 * {@link Mth#wrapDegrees}) and adds that onto the player's existing real yaw, exactly the same way a
 * real 10-times-spun player's yaw would keep climbing past 3600 instead of resetting.
 */
public final class BloodCampFeature {

    static final Logger LOGGER = ModLog.get("killer560smod-bloodcamp");

    // Real base64 skull "textures" property values own confirmed source -
    // not re-derived or guessed. Two of the real mob skulls have no attached player profile at all (a
    // bare MineSkin upload), so matching on the exact texture STRING (not a profile UUID) is the only way
    // to catch every real one of them.
    private static final Set<String> WATCHER_SKULL_TEXTURES = Set.of(
            "ewogICJ0aW1lc3RhbXAiIDogMTY5NzMwOTQxNzI1NiwKICAicHJvZmlsZUlkIiA6ICJjYjYxY2U5ODc4ZWI0NDljODA5MzliNWYxNTkwMzE1MiIsCiAgInByb2ZpbGVOYW1lIiA6ICJWb2lkZWRUcmFzaDUxODUiLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNTY2MmI2ZmI0YjhiNTg2ZGM0Y2RmODAzYjA0NDRkOWI0MWQyNDVjZGY2NjhkYWIzOGZhNmMwNjRhZmU4ZTQ2MSIsCiAgICAgICJtZXRhZGF0YSIgOiB7CiAgICAgICAgIm1vZGVsIiA6ICJzbGltIgogICAgICB9CiAgICB9CiAgfQp9",
            "ewogICJ0aW1lc3RhbXAiIDogMTcxOTYwNjM1MjMyMiwKICAicHJvZmlsZUlkIiA6ICI3MmY5MTdjNWQyNDU0OTk0YjlmYzQ1YjVhM2YyMjIzMCIsCiAgInByb2ZpbGVOYW1lIiA6ICJUaGF0X0d1eV9Jc19NZSIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS8yNzM5ZDdmNGU2NmE3ZGIyZWE2Y2Q0MTRlNGM0YmE0MWRmN2E5MjQ1NWM5ZmM0MmNhYWIwMTQ2NjVjMzY3YWQ1IiwKICAgICAgIm1ldGFkYXRhIiA6IHsKICAgICAgICAibW9kZWwiIDogInNsaW0iCiAgICAgIH0KICAgIH0KICB9Cn0=",
            "ewogICJ0aW1lc3RhbXAiIDogMTcxOTYwNjI5MjgzNiwKICAicHJvZmlsZUlkIiA6ICIzZDIxZTYyMTk2NzQ0Y2QwYjM3NjNkNTU3MWNlNGJlZSIsCiAgInByb2ZpbGVOYW1lIiA6ICJTcl83MUJsYWNrYmlyZCIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS9iZjZlMWU3ZWQzNjU4NmMyZDk4MDU3MDAyYmMxYWRjOTgxZTI4ODlmN2JkN2I1YjM4NTJiYzU1Y2M3ODAyMjA0IiwKICAgICAgIm1ldGFkYXRhIiA6IHsKICAgICAgICAibW9kZWwiIDogInNsaW0iCiAgICAgIH0KICAgIH0KICB9Cn0=",
            "ewogICJ0aW1lc3RhbXAiIDogMTY5NzIzODQ0NjgxMiwKICAicHJvZmlsZUlkIiA6ICJmMjc0YzRkNjI1MDQ0ZTQxOGVmYmYwNmM3NWIyMDIxMyIsCiAgInByb2ZpbGVOYW1lIiA6ICJIeXBpZ3NlbCIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS80Y2VjNDAwMDhlMWMzMWMxOTg0ZjRkNjUwYWJiMzQxMGYyMDM3MTE5ZmQ2MjRhZmM5NTM1NjNiNzM1MTVhMDc3IiwKICAgICAgIm1ldGFkYXRhIiA6IHsKICAgICAgICAibW9kZWwiIDogInNsaW0iCiAgICAgIH0KICAgIH0KICB9Cn0=",
            "ewogICJ0aW1lc3RhbXAiIDogMTcxOTYwNjAwOTg2NywKICAicHJvZmlsZUlkIiA6ICJiMGQ0YjI4YmMxZDc0ODg5YWYwZTg2NjFjZWU5NmFhYiIsCiAgInByb2ZpbGVOYW1lIiA6ICJNaW5lU2tpbl9vcmciLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYjM3ZGQxOGI1OTgzYTc2N2U1NTZkYzY0NDI0YWY0YjlhYmRiNzVkNGM5ZThiMDk3ODE4YWZiYzQzMWJmMGUwOSIsCiAgICAgICJtZXRhZGF0YSIgOiB7CiAgICAgICAgIm1vZGVsIiA6ICJzbGltIgogICAgICB9CiAgICB9CiAgfQp9",
            "ewogICJ0aW1lc3RhbXAiIDogMTcxOTYwNTkyNDIwNSwKICAicHJvZmlsZUlkIiA6ICIzZDIxZTYyMTk2NzQ0Y2QwYjM3NjNkNTU3MWNlNGJlZSIsCiAgInByb2ZpbGVOYW1lIiA6ICJTcl83MUJsYWNrYmlyZCIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS9mNWYwZDc4ZmUzOGQxZDdmNzVmMDhjZGNmMmExODU1ZDZkYTAzMzdlMTE0YTNjNjNlM2JmM2M2MThiYzczMmIwIiwKICAgICAgIm1ldGFkYXRhIiA6IHsKICAgICAgICAibW9kZWwiIDogInNsaW0iCiAgICAgIH0KICAgIH0KICB9Cn0=",
            "ewogICJ0aW1lc3RhbXAiIDogMTU4OTU1MDkyNjM2MSwKICAicHJvZmlsZUlkIiA6ICI0ZDcwNDg2ZjUwOTI0ZDMzODZiYmZjOWMxMmJhYjRhZSIsCiAgInByb2ZpbGVOYW1lIiA6ICJzaXJGYWJpb3pzY2hlIiwKICAic2lnbmF0dXJlUmVxdWlyZWQiIDogdHJ1ZSwKICAidGV4dHVyZXMiIDogewogICAgIlNLSU4iIDogewogICAgICAidXJsIiA6ICJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzUxOTY3ZGI1ZTMxOTk5MTYyNTIwMjE5MDNjZjRlOTk1MmVmN2NlYzIyMGZhYWNhMWJhNzliYWZlNTkzOGJkODAiCiAgICB9CiAgfQp9",
            "ewogICJ0aW1lc3RhbXAiIDogMTcxOTYwNjIxMjc1NSwKICAicHJvZmlsZUlkIiA6ICI2NGRiNmMwNTliOTk0OTM2YTY0M2QwODEwODE0ZmJkMyIsCiAgInByb2ZpbGVOYW1lIiA6ICJUaGVTaWx2ZXJEcmVhbXMiLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvOWZkNjFlODA1NWY2ZWU5N2FiNWI2MTk2YThkN2VjOTgwNzhhYzM3ZTAwMzc2MTU3YjZiNTIwZWFhYTJmOTNhZiIsCiAgICAgICJtZXRhZGF0YSIgOiB7CiAgICAgICAgIm1vZGVsIiA6ICJzbGltIgogICAgICB9CiAgICB9CiAgfQp9",
            "ewogICJ0aW1lc3RhbXAiIDogMTcxOTYwNjIzOTU4NiwKICAicHJvZmlsZUlkIiA6ICJhYWZmMDUwYTExOTk0NzM1YjEyNDVlNDk0MGFlZjY4NCIsCiAgInByb2ZpbGVOYW1lIiA6ICJMYXN0SW1tb3J0YWwiLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZTVjMWRjNDdhMDRjZTU3MDAxYThiNzI2ZjAxOGNkZWY0MGI3ZWE5ZDdiZDZkODM1Y2E0OTVhMGVmMTY5Zjg5MyIsCiAgICAgICJtZXRhZGF0YSIgOiB7CiAgICAgICAgIm1vZGVsIiA6ICJzbGltIgogICAgICB9CiAgICB9CiAgfQp9"
    );

    private static final Set<String> MOB_SKULL_TEXTURES = Set.of(
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDEwNjQwNTAsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzVhNzk4NjBhY2E3OTk0MDdjMGZhYTEwYjFiYmNmNDI5OThmYWQ0ZWJjZjMxZDdhMjE0MTgwODI2YjRhYzk0ZTEifX19",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDExODY2MzYsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzQ3NzQ4NzExOTBjODc4YzlhMmM0NDk2YzFlMTAyNTdjNmM0ZWExMzgwN2Q3MmMxNWQ3YWM2YWIzYTdhOWE4ZGMifX19",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDAyMDM1NzMsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlL2Y0NjI0YTlhOGM2OWNhMjA0NTA0YWJiMDQzZDQ3NDU2Y2Q5YjA5NzQ5YTM2MzU3NDYyMzAzZjI3NmEyMjlkNCJ9fX0=",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDExNDUyMjIsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlL2M5MTllNWI4ZDU2ZjA2MmEyMWQyMjRkZTE0YWY3NzFlMmY1NWQwOWI1OWU3YjA5OWQwOWRhYTU3NTQwYjc5Y2YiLCJtZXRhZGF0YSI6eyJtb2RlbCI6InNsaW0ifX19fQ==",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDA1MzgzODIsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlL2E4OWY2MzAzYWY4NTg3NzYxMDkxMmRjMDRiOGIxZTg5NzI0NzUyZjBhN2VlYTA1YWI2NTQ3ZTIyODE3OWMwNmYiLCJtZXRhZGF0YSI6eyJtb2RlbCI6InNsaW0ifX19fQ==",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDA5ODk1NTgsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzY3MjM3ZWRkYWViZGJkYWFjZmE5MTI4ODU1NjBjY2RjNjVkYTkzYjRjM2Q1MTM1MzI4NjhlYzIzYmI1YjQ0OCJ9fX0=",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDA0OTUwMjgsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlL2ZmMTg0YzE5ZTcyNTYyM2QzMjgyOGEwYTRlNzQxZTg2ZjEzNWFjNjNkYmM4MjhmZjNjODQ2ODMzOGYzNjgzYiJ9fX0=",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDEwMzA3NjUsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzVjY2NkNTNmNTE5MWMyOWE5ZGM4ZjAxNzBmYmRjNGU1OWU2NjQ3NmFhZTMzZGUyN2I0NjhmMWRlMWI3Y2YzYjIifX19",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDA5MTc4NzYsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlL2I1YmE3NmUwMmNhYjcyZmE3ZDhhYzU0Y2VlYzg0OTk3NmFiMGIwMGEwMTA2OGQ2OGMyNjY3NjZiZjcwYzM5OTcifX19",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDA3Njk2MTQsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlL2FhMjNjOGNkZTI5NDNjODQyNDlkZTgzNTFiYzM1NDBiZTVmOGFmYWFiYThiMmNiMDMyZmM1YWNhZDc4YTI2OWIifX19",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDA4MTg4MDMsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzkxNzFmMzViOGY1MDgxNDJiZDhjNjU0MTdkMGYzMjQxNTNhYjkxNDc3MzllZTRkMTBkZWE3MzNjYzgwZWFhMjAifX19",
            "eyJ0aW1lc3RhbXAiOjE1ODYwNDA5NTY0MjIsInByb2ZpbGVJZCI6ImRhNDk4YWM0ZTkzNzRlNWNiNjEyN2IzODA4NTU3OTgzIiwicHJvZmlsZU5hbWUiOiJOaXRyb2hvbGljXzIiLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzdkMTJiMmFkZTQxM2E2Y2Q3Y2NhM2M5NWU5NjFiYTlmMGFlNzE2NWZhNDFmYzdiNWQ1ZjA5NGEwMTI0MGM2MDkifX19",
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvOTZjM2UzMWNmYzY2NzMzMjc1YzQyZmNmYjVkOWE0NDM0MmQ2NDNiNTVjZDE0YzljNzdkMjczYTIzNTIifX19",
            "ewogICJ0aW1lc3RhbXAiIDogMTU4OTkyMzE2OTIxMSwKICAicHJvZmlsZUlkIiA6ICJhMmY4MzQ1OTVjODk0YTI3YWRkMzA0OTcxNmNhOTEwYyIsCiAgInByb2ZpbGVOYW1lIiA6ICJiUHVuY2giLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODQyMWJhNWI4ZTM1NzNlZjk3YmViNWI0MGUxNWQxNWIyMGYzMDYzMWM0YzUzMzBjM2RlZGEzMDQ3ZGYwZTkyIgogICAgfQogIH0KfQ==",
            "ewogICJ0aW1lc3RhbXAiIDogMTU4OTkyMzExMjUwMCwKICAicHJvZmlsZUlkIiA6ICJhMmY4MzQ1OTVjODk0YTI3YWRkMzA0OTcxNmNhOTEwYyIsCiAgInByb2ZpbGVOYW1lIiA6ICJiUHVuY2giLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYWQyMjc3MmY3NjkwNDVmZGM1YmU4MTlhZDY4YjAxYTk3YWMwNGM2MDg4NmQyY2E3YWZlZTM5YjI4MmY3YTM4MyIKICAgIH0KICB9Cn0=",
            "ewogICJ0aW1lc3RhbXAiIDogMTU4OTkyMzM4Njc5NCwKICAicHJvZmlsZUlkIiA6ICJhMmY4MzQ1OTVjODk0YTI3YWRkMzA0OTcxNmNhOTEwYyIsCiAgInByb2ZpbGVOYW1lIiA6ICJiUHVuY2giLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYWQ2N2Y5N2Q3ZjgyMTcyOWJlYjM0YTgyYzNmMTM1OTJiNDA0MzlmZTUyNDhlNzI1NzZmZGU3YWExODBiZjc3IgogICAgfQogIH0KfQ==",
            "ewogICJ0aW1lc3RhbXAiIDogMTU4OTkyMzIxNTkwNSwKICAicHJvZmlsZUlkIiA6ICJhMmY4MzQ1OTVjODk0YTI3YWRkMzA0OTcxNmNhOTEwYyIsCiAgInByb2ZpbGVOYW1lIiA6ICJiUHVuY2giLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZmIzOTczYTc1MmIyNGEyZjNhYmIwMDM0MjdmNmRiZTZjYTNhNjFkYjBhMWJjZjM1MWM2ZWFiMjdlYzI3ZTUwIgogICAgfQogIH0KfQ==",
            "eyJ0aW1lc3RhbXAiOjE1NzQ0MTkzMTAxNjQsInByb2ZpbGVJZCI6Ijc1MTQ0NDgxOTFlNjQ1NDY4Yzk3MzlhNmUzOTU3YmViIiwicHJvZmlsZU5hbWUiOiJUaGFua3NNb2phbmciLCJzaWduYXR1cmVSZXF1aXJlZCI6dHJ1ZSwidGV4dHVyZXMiOnsiU0tJTiI6eyJ1cmwiOiJodHRwOi8vdGV4dHVyZXMubWluZWNyYWZ0Lm5ldC90ZXh0dXJlLzEyNzE2ZWNiZjViOGRhMDBiMDVmMzE2ZWM2YWY2MWU4YmQwMjgwNWIyMWViOGU0NDAxNTE0NjhkYzY1NjU0OWMifX19",
            "ewogICJ0aW1lc3RhbXAiIDogMTU4OTkyMzAyODAxNSwKICAicHJvZmlsZUlkIiA6ICJhMmY4MzQ1OTVjODk0YTI3YWRkMzA0OTcxNmNhOTEwYyIsCiAgInByb2ZpbGVOYW1lIiA6ICJiUHVuY2giLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvMzI2MDMyNTE3MWE3YmE4NDYwODMwYzBlZWE1MTVjNzU3YTY2NWU1YjE2YTE0MjA3YmExYTMxODI3NTJiZWU4NyIKICAgIH0KICB9Cn0=",
            "ewogICJ0aW1lc3RhbXAiIDogMTU5NTQyODIyMDAyMCwKICAicHJvZmlsZUlkIiA6ICJkYTQ5OGFjNGU5Mzc0ZTVjYjYxMjdiMzgwODU1Nzk4MyIsCiAgInByb2ZpbGVOYW1lIiA6ICJOaXRyb2hvbGljXzIiLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNjJkOGZkM2FhNTYxN2IxZGFjMGFhZTljODFmNmRkNzBhZDkzYTU5OTQyZjQ2MGQyN2U0ZDU1YTVjYjg5MThlOCIKICAgIH0KICB9Cn0=",
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNTZmYzg1NGJiODRjZjRiNzY5NzI5Nzk3M2UwMmI3OWJjMTA2OTg0NjBiNTFhNjM5YzYwZTVlNDE3NzM0ZTExIn19fQ==",
            "ewogICJ0aW1lc3RhbXAiIDogMTU4OTc5MzA2ODgzOSwKICAicHJvZmlsZUlkIiA6ICIyYzEwNjRmY2Q5MTc0MjgyODRlM2JmN2ZhYTdlM2UxYSIsCiAgInByb2ZpbGVOYW1lIiA6ICJOYWVtZSIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS83ZGU3YmJiZGYyMmJmZTE3OTgwZDRlMjA2ODdlMzg2ZjExZDU5ZWUxZGI2ZjhiNDc2MjM5MWI3OWE1YWM1MzJkIgogICAgfQogIH0KfQ==",
            "ewogICJ0aW1lc3RhbXAiIDogMTU5ODk3NzI1OTM1NywKICAicHJvZmlsZUlkIiA6ICJlNzkzYjJjYTdhMmY0MTI2YTA5ODA5MmQ3Yzk5NDE3YiIsCiAgInByb2ZpbGVOYW1lIiA6ICJUaGVfSG9zdGVyX01hbiIsCiAgInNpZ25hdHVyZVJlcXVpcmVkIiA6IHRydWUsCiAgInRleHR1cmVzIiA6IHsKICAgICJTS0lOIiA6IHsKICAgICAgInVybCIgOiAiaHR0cDovL3RleHR1cmVzLm1pbmVjcmFmdC5uZXQvdGV4dHVyZS9jMTAwN2M1YjcxMTRhYmVjNzM0MjA2ZDRmYzYxM2RhNGYzYTBlOTlmNzFmZjk0OWNlZGFkYzk5MDc5MTM1YTBiIgogICAgfQogIH0KfQ=="
    );

    /** Boxes are grown this much before the crosshair ray is tested against them - the same inflation
     *  {@code terminalaura.TerminalStands} uses for its own triggerbot. */
    private static final double AIM_INFLATE = 0.1;
    /** The Trigger Bot's aim test ({@link #aimedAtRoughly}): the box is grown this much on every side, and a look within
     *  this many degrees of the box's center counts as well. */
    private static final double TRIGGER_AIM_MARGIN = 0.5;
    private static final double TRIGGER_AIM_CONE_DEGREES = 5.0;
    /** How far from a predicted spawn a real entity may be and still count as "the mob that spawned there". */
    private static final double TARGET_SEARCH_RADIUS = 2.0;
    /** How far past the Watcher's box a shot's line still counts as meeting him ({@link #lineOfFireClear}). */
    static final double WATCHER_LINE_MARGIN = 0.3;
    /** The Trigger Bot only fires inside this many ticks past its due moment; after that the prediction is
     *  stale and a click would just be a random swing at whatever is still standing there. */
    private static final double TRIGGER_WINDOW_TICKS = 20.0;
    /**
     * How far the crosshair test reaches for "looking at the spawn hitbox". It used to be the attack reach (3 blocks),
     * so standing further than 3 blocks from where a mob lands - which is where anyone camps blood from - the Trigger
     * Bot never saw his aim and never clicked (killer560, 2026-10-09: "I tried doing it on F1 with triggerbot and it
     * didn't work"). Aiming is a line-of-sight question; only an ATTACK is limited to melee reach (see {@link #tick}).
     */
    private static final double AIM_RANGE = 48.0;
    /** Trigger Bot left clicks sent, and how many of them hit an entity (the testkit reads these). */
    private static int triggerClicks;
    private static int triggerAttacks;
    private static String lastTrigger = "none";
    /** A gap this long with no move packet means the stand finished its trip and a later packet starts a new
     *  one - see {@link #onMoveEntity}. */
    private static final long RESETTLE_GAP_TICKS = 10L;
    /** Entity scan for the Watcher runs at 1 Hz, and only while one has not been found yet. */
    private static final int WATCHER_SCAN_INTERVAL_TICKS = 20;

    /** One sound of a kind per this many ticks: a wave settling over two or three ticks is one sound. */
    private static final long SOUND_MIN_GAP_TICKS = 4L;
    private static long lastKillSoundTick = Long.MIN_VALUE / 2;
    private static int countdownStartSoundsPlayed;
    private static int killSoundsPlayed;
    /** Ticks left on the countdown when the last mob turned killable / the last Trigger Bot click went out, and the
     *  ping each was judged with (the testkit reads these to show both move by the measured round trip). */
    private static double lastKillableAt = Double.NaN;
    private static int lastKillablePingMs = -1;
    private static double lastTriggerAt = Double.NaN;

    private static Integer watcherEntityId;
    private static final Map<ArmorStand, BloodMobState> bloodMobs = new HashMap<>();
    private static Object lastLevel = null;
    private static int watcherScanCounter = 0;

    private BloodCampFeature() {
    }

    public static void register() {
        // The box, the kill sound and the Trigger Bot's lead all time themselves by the measured round trip.
        com.killer560.hub.util.PingTracker.register();
        com.killer560.hub.util.PerTickServerClock.register();
        com.killer560.hub.util.PingTracker.addDemand(() -> BloodCampConfig.getInstance().isEnabled());
        WorldRenderUtils.initThroughWalls();
        BloodCampMoveTimer.register();
        BloodCampStats.register();
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("BloodCampFeature", client -> tick()));
        ClientTickEvents.END_CLIENT_TICK.register(client -> endTick());
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeaturesFlush(
                com.killer560.hub.util.FeatureBits.register("Blood Camp overlay render", () -> BloodCampConfig.getInstance().isEnabledRaw() && BloodCampConfig.getInstance().isShowOverlayRaw()), BloodCampFeature::onWorldRender));
        // The Aura's turn moves every frame (a 20 Hz staircase is what made it look snappy); clicks stay on the tick.
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(context -> {
            if (isActive()) {
                AIM.frame(Minecraft.getInstance());
            }
        });
        for (com.killer560.hub.hud.HudElement element : hudElements()) {
            net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                    net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "bloodcamp_" + element.id()),
                    (graphics, deltaTracker) -> drawInGame(graphics, element));
        }
    }

    /** The lead registers these into {@code hud.HudElementRegistry} (one call each) so the HUD editor can move
     *  and scale them; the same instances are drawn in-game by {@link #drawInGame}. Same split
     *  {@code dungeonalerts.DungeonAlertsFeature} uses. */
    public static java.util.List<com.killer560.hub.hud.HudElement> hudElements() {
        return java.util.List.of(BloodCampMoveTimer.HUD, BloodCampStats.HUD);
    }

    private static void drawInGame(net.minecraft.client.gui.GuiGraphicsExtractor graphics,
                                   com.killer560.hub.hud.HudElement element) {
        Minecraft client = Minecraft.getInstance();
        // menuOpen(), not "screen != null": chat must not hide this (killer560), the HUD editor still does.
        if (client.player == null || com.killer560.hub.hud.HudVisibility.menuOpen() || McCompat.hudHidden(client)
                || !com.killer560.hub.util.SkyblockGate.allows() || !element.isEnabledInSettings()) {
            // Off: the kill popup draws only while relevant() (the same two settings), so skip drawAt's position and
            // pose work too (95-perf, 2026-10-15).
            return;
        }
        com.killer560.hub.hud.HudElementRegistry.drawAt(graphics, element);
    }

    private static boolean isActive() {
        // Every floor's Blood Room, never the boss fight - the gate. This used to be F7/M7 only,
        // which is why it worked in F7 and silently did nothing everywhere else. The tracking also runs for Dungeon
        // ESP's Blood Mobs (it highlights the mobs found here), even with Blood Camp itself off.
        // The field read first: outside a dungeon (most frames) no config is consulted (fps-auto-1015).
        return DungeonState.isInDungeon() && (BloodCampConfig.getInstance().isEnabled()
                || com.killer560.hub.mobesp.MobEspConfig.getInstance().isBloodMobsEnabled())
                && !com.killer560.hub.livemap.LiveMapFeature.isInBoss();
    }

    // Real packet hooks - called from BloodCampPacketMixin

    /** Detects the real Watcher (a real {@code Zombie} wearing one of the real watcher skull textures) -
     *  own real {@code ClientboundSetEquipmentPacket} check. */
    public static void onSetEquipment(ClientboundSetEquipmentPacket packet, Level level) {
        if (!isActive()) {
            return;
        }
        ItemStack head = null;
        for (var slot : packet.getSlots()) {
            if (slot.getFirst() == EquipmentSlot.HEAD) {
                head = slot.getSecond();
                break;
            }
        }
        if (head == null || head.isEmpty() || !head.is(Items.PLAYER_HEAD)) {
            return;
        }
        // killer560: "Whenever I join p3sim I get disconnected ... with the line Network Protocol Error. This
        // only happens if someone else is in my server though." Another player's head slot is a PLAYER_HEAD
        // with no resolvable "textures" property (p3sim serves unsigned skins), so getSkullTexture returns
        // null - and Set.of(...).contains(null) throws NPE, which inside a packet handler makes the client
        // disconnect itself with disconnect.packetError. Never hand a null to an immutable Set.
        String texture = getSkullTexture(head);
        if (watcherEntityId == null && texture != null && WATCHER_SKULL_TEXTURES.contains(texture)) {
            watcherEntityId = packet.getEntity();
            LOGGER.info("[BloodCamp] Watcher found from equipment packet: entity #{} tick={}", watcherEntityId,
                    level != null ? level.getGameTime() : -1L);
        }
    }

    /** Real movement-based extrapolation own real math - see this class's
     *  own doc comment. */
    public static void onMoveEntity(ClientboundMoveEntityPacket packet, Level level) {
        if (!isActive()) {
            return;
        }
        if (!McPackets.moveEntityMoves(packet)) {
            return;
        }
        // Before any entity lookup: until the Watcher is known no move packet can matter (every stand in the world sends them).
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !roomAnchorKnown()) {
            // (the Watcher's last spot, or the Blood Room the map knows)
            return;
        }
        if (!(packet.getEntity(level) instanceof ArmorStand entity)) {
            return;
        }

        // The model, exactly (killer560, 2026-10-07: "nearly identical to another mod's in look and function").
        // Its sum is Short / 4096 in Kotlin - INTEGER division - so a blood mob's sub-block step adds nothing and the
        // sample is the stand's position BEFORE this packet moves it (this hook runs ahead of the vanilla handler).
        // The trip therefore starts at the skull's spot in the wall, not one step out of it; this used to add the
        // exact step (/ 4096.0), which put the start, and so the predicted landing spot, one step too far along.
        // The packet's step in 26.2's wire units (1/4096 block); McPackets decodes 26.3's stepped delta to the same.
        long[] step = McPackets.moveEntityDelta(packet, entity);
        // A packet that carries a position but no horizontal movement is not a move. 26.3's zero-step packets (one two
        // ticks after a stand spawns, one after it stops) opened or restarted a trip: the countdown began 12 ticks off and
        // a stopped stand lost its predicted spot (UI suite 392 and 552, 2026-11-01). The reference likewise reads only a
        // packet with a horizontal move (hasHorizontalMove), so a vertical-only step is skipped too.
        if (step[0] == 0L && step[2] == 0L) {
            return;
        }
        String skin = tripSkull(level, entity);
        if (skin == null) {
            return;
        }
        Vec3 packetVec = new Vec3(
                entity.getX() + step[0] / 4096,
                entity.getY() + step[1] / 4096,
                entity.getZ() + step[2] / 4096
        );
        standMoved(client, entity, packetVec, new Vec3(entity.getX() + step[0] / 4096.0,
                entity.getY() + step[1] / 4096.0, entity.getZ() + step[2] / 4096.0), "move" + skin);
    }

    /**
     * An absolute move of an entity: a position-sync or teleport packet (from {@code BloodCampPacketMixin}, before the
     * vanilla handler moves it). killer560, 2026-11-01: "Sometimes if it lags then it wont pick up a mob spawning arrow
     * thing either." A blood mob's trip used to be read from relative move packets ONLY. A server sends an absolute
     * position instead when a step is too large for a relative move (1.8 servers, Hypixel's, past 4 blocks - exactly what
     * a stalled trip catching up looks like) and as a periodic sync, so a trip whose first movement came that way was never
     * tracked: no box, no line, no countdown. Now the absolute position is the same step, measured from where the client
     * has the stand, and goes through the same model as a move packet (the integer step included).
     */
    public static void onAbsoluteMove(int entityId, Vec3 target, Level level, String kind) {
        if (target == null || !isActive()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !roomAnchorKnown() || level == null) {
            return;
        }
        if (!(level.getEntity(entityId) instanceof ArmorStand entity)) {
            return;
        }
        Vec3 d = target.subtract(entity.position());
        if (Math.abs(d.x) < 1e-9 && Math.abs(d.z) < 1e-9) {
            return; // no horizontal move (the move packets' own gate is a horizontal move too)
        }
        String skin = tripSkull(level, entity);
        if (skin == null) {
            return;
        }
        absoluteMoves++;
        // Kotlin's Short / 4096 truncates toward zero; so does a (long) cast of the block delta.
        Vec3 packetVec = new Vec3(entity.getX() + (long) d.x, entity.getY() + (long) d.y, entity.getZ() + (long) d.z);
        standMoved(client, entity, packetVec, target, kind + skin);
    }

    /**
     * Whether a stand that just moved sideways is a blood mob's skull on its way: a player head, in the Watcher's reach
     * ({@link #tripStandInReach}), and either one of {@link #MOB_SKULL_TEXTURES} or - owner's camp 2026-11-02 run 3
     * (bloodcamp-owner-run3-1102.log: "it missed a mob being spawned box") - a skin that list does not have, leaving one of
     * the room's display cases. That log had 8 such case stands (#479421-#479428, 7 skins the list lacks) on exactly
     * the blood mobs' case grid (x and z on a block's center, y N+0.75: 71.75 / 75.75 / 79.75) and two mobs that landed
     * with no trip (#481789 or #481791 at tick ~1986 with one trip due, #482331 at 2579 with none). A trip in progress
     * keeps going whatever its skin. Returns "" for a known skin, " (unknown skin)" for a case skull, null for no trip.
     */
    private static String tripSkull(Level level, ArmorStand entity) {
        Vec3 anchor = watcherAnchor(level);
        if (anchor == null || !tripStandInReach(anchor, entity)) {
            return null;
        }
        ItemStack item = entity.getItemBySlot(EquipmentSlot.HEAD);
        if (!item.is(Items.PLAYER_HEAD)) {
            return null;
        }
        // Same null-into-Set.of hazard as onSetEquipment above - see the comment there.
        String mobTexture = getSkullTexture(item);
        if (mobTexture != null && MOB_SKULL_TEXTURES.contains(mobTexture)) {
            return "";
        }
        if (bloodMobs.containsKey(entity) || onCaseGrid(entity.position())) {
            noteUnknownSkull(entity, mobTexture, true);
            return " (unknown skin)";
        }
        noteUnknownSkull(entity, mobTexture, false);
        return null;
    }

    /** A display-case spot: x and z on a block's center, y on N + 0.75 (where every blood mob's skull sits). */
    static boolean onCaseGrid(Vec3 p) {
        return near(p.x - Math.floor(p.x), 0.5) && near(p.z - Math.floor(p.z), 0.5) && near(p.y - Math.floor(p.y), 0.75);
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 0.02;
    }

    /**
     * Where the Watcher is, or was last seen in this world. Owner's camp 2026-11-02 run 3: "Watcher removed by the server:
     * entity #481222" at 20:24:43 and found again at 20:24:49 (out of the client's tracking range while he flew to a case,
     * the player not yet in the room). The first wave's skull #479215 left its case in between, every move packet was
     * dropped for "no Watcher", and it was only tracked mid-flight from a position sync (start -20.78, 75.78, -19.53, no
     * case spot), so its box sat about 7 blocks off and its countdown 48 ticks late. The Blood Room does not move, so his
     * last spot stands in for him until he is back. Cleared with the level.
     */
    static Vec3 watcherAnchor(Level level) {
        Entity w = watcherEntityId == null || level == null ? null : level.getEntity(watcherEntityId);
        if (w != null) {
            lastWatcherPos = w.position();
        }
        return lastWatcherPos != null ? lastWatcherPos : mapBloodAnchor;
    }

    private static Vec3 lastWatcherPos;
    /** The Blood Room's centre as the live map knows it (refreshed once a second while the Watcher was never seen), so
     *  the boxes draw from anywhere in the dungeon the server sends the skull stands to, not only once he stood in the room. */
    private static Vec3 mapBloodAnchor;

    private static boolean roomAnchorKnown() {
        return watcherEntityId != null || lastWatcherPos != null || mapBloodAnchor != null;
    }

    /**
     * Whether a skull stand can be one of the Watcher's: in his room tile (the Blood Room), or within 20 blocks of him.
     * Owner's F7 camp, 2026-11-02 (bloodcamp-owner-run2-1102.log): a mob (player #334645, tick 1714) landed on the room's
     * landing spot with no trip ever tracked for it, 6 ticks after another trip (stand #327332, from the far x -164.5
     * wall) had started; his 2026-11-02 morning run shows the same (player #15481 at tick 1765, one tick after stand #6577
     * left its wall). The gate here used to be 20 blocks from the Watcher only - the number - but the
     * Watcher flies to the display case of the mob he picks (hypixelskyblock.minecraft.wiki "The Watcher"), and the room's
     * cases sit on walls 24 blocks apart (x -164.5 and -140.5 in that log) and 4 to 12 blocks above the floor, so a skull
     * leaving one wall while he is at the other is 24+ blocks from him and its whole trip (box, line, countdown, the
     * Trigger Bot's timing) was dropped. The 20 blocks stay for a stand just outside his tile (the testkit's layout).
     */
    private static boolean tripStandInReach(Vec3 watcher, ArmorStand stand) {
        if (watcher == null) {
            return false;
        }
        if (watcher.distanceToSqr(stand.position()) <= 400) {
            return true;
        }
        return roomTile(stand.getX()) == roomTile(watcher.x) && roomTile(stand.getZ()) == roomTile(watcher.z)
                && Math.abs(stand.getY() - watcher.y) < 40.0;
    }

    /** Stand ids already logged as a moving skull with a texture that is not a blood mob's (once per stand). */
    private static final Set<Integer> UNKNOWN_SKULLS_LOGGED = new java.util.HashSet<>();

    /**
     * A player-head stand moving in the Watcher's reach whose texture is not one of {@link #MOB_SKULL_TEXTURES}: logged
     * once per stand, so a camp whose spawn is missed for an unknown skin says so in his log instead of nothing.
     */
    private static void noteUnknownSkull(ArmorStand stand, String texture, boolean taken) {
        if (UNKNOWN_SKULLS_LOGGED.size() < 256 && UNKNOWN_SKULLS_LOGGED.add(stand.getId())) {
            LOGGER.info("[BloodCamp] skull stand #{} moved sideways with a skin not in the blood mob list (texture {} hash {})"
                    + " at {}: {}", stand.getId(), texture == null ? "none" : "len " + texture.length(),
                    texture == null ? "-" : Integer.toHexString(texture.hashCode()), stand.position(),
                    taken ? "it left a display case, tracked as a trip" : "not on a display case, ignored");
        }
    }

    /** Absolute (position-sync / teleport) moves of a blood mob's skull stand taken as trip steps (testkit). */
    private static int absoluteMoves;

    public static int absoluteMoves() {
        return absoluteMoves;
    }

    /** The trip model, for a relative or an absolute move of a blood mob's skull stand. */
    private static void standMoved(Minecraft client, ArmorStand entity, Vec3 packetVec, Vec3 exact, String kind) {
        long nowTick = client.level != null ? client.level.getGameTime() : 0L;
        // firstSpawns is the Watcher's, not this mob's: his first wave settles 40 ticks slower and that state ends
        // on his "Let's see how you can handle this." line (the reference clears its own flag on exactly that line). This
        // used to clear after the FIRST tracked mob, so every other mob of the first wave counted down 2s early.
        boolean firstSpawn = BloodCampMoveTimer.isFirstSpawns();
        BloodMobState data = bloodMobs.get(entity);
        if (data == null) {
            data = new BloodMobState(packetVec, nowTick, firstSpawn);
            bloodMobs.put(entity, data);
            BloodCampMoveTimer.countTrip(firstSpawn);
            LOGGER.info("[BloodCamp] trip tracked ({}): stand #{} {} tracked={} tick={}", kind, entity.getId(), data.brief(),
                    bloodMobs.size(), nowTick);
        } else if (nowTick - data.lastMoveTick >= RESETTLE_GAP_TICKS) {
            // This class's own doc: "the SAME entity periodically repositions". Deltas arrive every tick while a
            // mob is traveling, so a gap usually means the last trip ended - without restarting here the start
            // vector, the countdown origin and the accumulated delta history all stayed on trip #1 forever.
            //
            // But a gap is ALSO what a server or network stall looks like from here (killer560, 2026-10-08: "Blood camp
            // can break and not show the path if the server lags for a tick"): no packets for half a second, then the
            // same trip carries on. Restarting then threw the path away (endVector null until two more packets), moved
            // the start into mid-air and restarted the countdown. So a gap only starts a new trip when the old one is
            // over - the stand reached its predicted spot, or the gap is longer than any stall - or when the stand
            // now goes a different way. Otherwise the trip, its path and its countdown are kept and simply resume.
            if (continuesTrip(data, packetVec, nowTick - data.lastMoveTick)) {
                stallsBridged++;
                LOGGER.info("[BloodCamp] stall bridged: stand #{} gap={} ticks, same trip kept ({}) tick={}", entity.getId(),
                        nowTick - data.lastMoveTick, data.brief(), nowTick);
            } else {
                LOGGER.info("[BloodCamp] new trip: stand #{} gap={} ticks, previous ({}) tick={}", entity.getId(),
                        nowTick - data.lastMoveTick, data.brief(), nowTick);
                data.restart(packetVec, nowTick, firstSpawn);
                data.firstPacketExact = null;
            }
        }
        if (data.firstPacketExact == null) {
            // Where the trip's first packet actually put the stand - only for the testkit, which measures the old
            // start (this point) against the new one (startVec, the wall spot) on the same movement.
            data.firstPacketExact = exact;
        }
        data.lastMoveTick = nowTick;

        Vec3 delta = packetVec.subtract(data.lastPosition);
        data.lastPosition = packetVec;
        if (delta.lengthSqr() > 0) {
            data.deltaHistory.addLast(delta);
        }

        double spawnScale = data.firstSpawn ? 16.1 : 11.9;
        Vec3 total = Vec3.ZERO;
        for (Vec3 d : data.deltaHistory) {
            total = total.add(d);
        }
        // Only a real direction replaces the path; a sum that cancels to nothing (a step back after a correction
        // undoing the step before) keeps the last good one instead of dropping it.
        if (total.lengthSqr() > 1e-8) {
            boolean firstPath = data.endVector == null;
            data.endVector = data.startVec.add(total.normalize().scale(spawnScale));
            if (firstPath) {
                midX += data.endVector.x;
                midY += data.endVector.y;
                midZ += data.endVector.z;
                midN++;
                middle = null;
                LOGGER.info("[BloodCamp] landing predicted: stand #{} {} remaining={} ticks tick={}", entity.getId(),
                        data.brief(), String.format(Locale.ROOT, "%.1f", remainingTicks(data, nowTick)), nowTick);
            } else {
                LOGGER.debug("[BloodCamp] landing updated: stand #{} end={} deltas={}", entity.getId(), data.endVector,
                        data.deltaHistory.size());
            }
        }
    }

    /** A move-packet gap longer than this is never a stall: the stand has been somewhere else for 5 s. */
    private static final long MAX_STALL_TICKS = 100L;
    /** Within this of its predicted spot the stand has arrived, so the next movement is a new trip. */
    private static final double ARRIVED_DISTANCE = 1.0;
    /** How many move-packet gaps were bridged as a stall instead of restarting the trip (the testkit reads it). */
    private static int stallsBridged;

    public static int stallsBridged() {
        return stallsBridged;
    }

    /**
     * Whether movement resuming after a gap of {@code gapTicks} is the SAME trip carrying on after a stall: the trip
     * has a path, the stand had not reached its predicted spot, the gap is shorter than {@link #MAX_STALL_TICKS},
     * and the stand is not now heading back the way it came.
     */
    static boolean continuesTrip(BloodMobState data, Vec3 packetVec, long gapTicks) {
        if (data.endVector == null || gapTicks > MAX_STALL_TICKS) {
            return false;
        }
        if (data.lastPosition.distanceTo(data.endVector) <= ARRIVED_DISTANCE) {
            return false;
        }
        Vec3 tripDir = data.endVector.subtract(data.startVec);
        Vec3 step = packetVec.subtract(data.lastPosition);
        return step.lengthSqr() < 1e-8 || tripDir.lengthSqr() < 1e-8 || step.dot(tripDir) >= 0.0;
    }

    /**
     * Mobs the server said died ({@code ClientboundEntityEventPacket} event 3, {@code EntityEvent.DEATH}) that the client
     * still holds as alive. Owner's F7 run, 2026-11-02 ("the counter kept ticking for about 6s after i killed the first 4
     * with no mobs spawned"; log bloodcamp-owner-run-1102.log): three of the first four blood mobs were player-model NPCs.
     * A vanilla client takes event 3 as a death for every living entity EXCEPT a {@link Player} -
     * {@code LivingEntity.handleEntityEvent(3)} plays the death sound and then sets health 0 and calls {@code die} only
     * {@code if (!(this instanceof Player))} (javap 26.2 and 26.3) - because a player's health comes from its own data.
     * So a killed player-model blood mob stayed {@code isAlive()} on the client until Hypixel removed it, and Mob Ticks
     * counted it alive all that time (233 ticks for that camp). Event 3 is what Hypixel sends for a dungeon mob's death
     * (the Mimic: the DungeonScore and the ScoreCalculation both read it), so the blood mob is dead from that
     * packet on. Cleared with the level; pruned as the entities leave it.
     */
    private static final Set<Integer> DEAD_IDS = new java.util.HashSet<>();

    /**
     * Trips whose skull stand the server removed before their mob was seen, by stand id - kept for the landing tag only
     * (nothing draws, aims or clicks from these), until the mob is tagged or the trip is {@link #RETRY_STALE_TICKS} past
     * due. Owner's F7 camp, 2026-11-02: Hypixel removes the skull and adds the mob around the same tick, often the mob
     * after; the trip used to be dropped with its stand, so most mobs were found only by the room scan instead of by
     * their trip (and the first wave's giant, #331510, was taken by the NEXT trip's spot 4 blocks off, 10 ticks early).
     */
    private static final Map<Integer, Landed> LANDED = new HashMap<>();

    /** A {@link #LANDED} trip and the game tick its stand was removed on. */
    private record Landed(BloodMobState data, long removedAt) {
    }

    /** Testkit: the ids taken as dead from a death event. */
    public static Set<Integer> deadIds() {
        return Set.copyOf(DEAD_IDS);
    }

    /** {@code ClientPacketListener.handleEntityEvent}, on the render thread before vanilla handles it (BloodCampPacketMixin). */
    public static void onEntityEvent(int entityId, byte eventId, Level level) {
        if (eventId != 3 || level == null) {
            return;
        }
        Entity e = level.getEntity(entityId);
        Minecraft client = Minecraft.getInstance();
        if (BLOOD_IDS.contains(entityId) || (e != null && client.level == level && isRoomNpc(client, e))) {
            if (DEAD_IDS.add(entityId)) {
                LOGGER.info("[BloodCamp] blood mob died (death event): {} tick={}",
                        e == null ? "#" + entityId : describe(client, e), level.getGameTime());
            }
            if (BLOOD_IDS.remove(entityId)) {
                BloodCampStats.onBloodMobDied(entityId);
            }
        }
    }

    public static void onRemoveEntities(ClientboundRemoveEntitiesPacket packet, Level level) {
        if (watcherEntityId != null && McPackets.removedEntityIds(packet).contains(watcherEntityId)) {
            LOGGER.info("[BloodCamp] Watcher removed by the server: entity #{}", watcherEntityId);
            watcherEntityId = null;
        }
        // A blood mob the server removes is a kill for Blood Camp Stats when it was dead already or close enough to him that
        // it cannot be the entity leaving his tracking range (the entity is still in the level here, before vanilla).
        if (!BLOOD_IDS.isEmpty() && level != null) {
            Minecraft client = Minecraft.getInstance();
            for (int id : McPackets.removedEntityIds(packet)) {
                if (!BLOOD_IDS.contains(id)) {
                    continue;
                }
                Entity e = level.getEntity(id);
                if (e != null && (!e.isAlive() || (client.player != null && e.distanceToSqr(client.player) < 40.0 * 40.0))) {
                    BloodCampStats.onBloodMobDied(id);
                }
            }
        }
        // Every remove-entities packet in every world comes here: with no blood mob tracked there is nothing to drop,
        // so no capturing lambda and iterator are made for an empty map (mixin FPS pass, 2026-10-15).
        if (!bloodMobs.isEmpty()) {
            int before = bloodMobs.size();
            long now = level != null ? level.getGameTime() : 0L;
            bloodMobs.entrySet().removeIf(entry -> {
                if (!McPackets.removedEntityIds(packet).contains(entry.getKey().getId())) {
                    return false;
                }
                BloodMobState data = entry.getValue();
                // A mob already tagged for this stand (even one that has since died) was seen: its spot is not kept for the next mob.
                if (data.endVector != null && data.mobId < 0
                        && remainingTicks(data, now) > -RETRY_STALE_TICKS) {
                    LANDED.put(entry.getKey().getId(), new Landed(data, now));
                    LOGGER.info("[BloodCamp] stand #{} removed before its mob was seen: its landing spot is kept for the"
                            + " mob ({} ticks left) tick={}", entry.getKey().getId(),
                            String.format(Locale.ROOT, "%.1f", remainingTicks(data, now)), now);
                }
                return true;
            });
            if (bloodMobs.size() != before) {
                LOGGER.info("[BloodCamp] {} tracked stand(s) removed by the server, {} left", before - bloodMobs.size(),
                        bloodMobs.size());
            }
        }
    }

    /** Real base64 "textures" property value off a real player-head ItemStack - same real
     *  {@code DataComponents.PROFILE -> partialProfile() -> properties -> "textures"} chain this
     *  codebase's own {@code SecretsFeature} already uses successfully for real skull identification,
     *  extended one step further to the texture string itself instead of stopping at the profile UUID
     *  (needed here since two of the real mob skulls have no attached player profile at all). */
    /** The Watcher's head skin (the sim's Watcher wears it, simblood-1110): one fixed entry of the set this reads. */
    public static String watcherSkin() {
        return WATCHER_SKULL_TEXTURES.stream().sorted().findFirst().orElseThrow();
    }

    /** The blood mob head skins this reads, in a fixed order (the sim's flying skulls wear them). */
    public static java.util.List<String> bloodMobSkins() {
        return MOB_SKULL_TEXTURES.stream().sorted().toList();
    }

    private static String getSkullTexture(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        ResolvableProfile profile = stack.get(net.minecraft.core.component.DataComponents.PROFILE);
        if (profile == null) {
            return null;
        }
        GameProfile partial = profile.partialProfile();
        if (partial == null) {
            return null;
        }
        var textures = partial.properties().get("textures");
        Iterator<Property> it = textures.iterator();
        return it.hasNext() ? it.next().value() : null;
    }

    // Tick: countdown/trigger bot/aura

    private static void tick() {
        BloodCampConfig cfg = BloodCampConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (client.level != lastLevel) {
            if (!bloodMobs.isEmpty() || watcherEntityId != null || !FLOOR_CLICKS.isEmpty()) {
                LOGGER.info("[BloodCamp] world change: reset (tracked={} watcher={} floorClicks={} clicks={} attacks={})",
                        bloodMobs.size(), watcherEntityId, FLOOR_CLICKS.size(), triggerClicks, triggerAttacks);
            }
            lastLevel = client.level;
            TAG_MEMO.clear(); // entity ids belong to the level
            BLOOD_IDS.clear(); // ids repeat across Hypixel servers: a stale one made a mob of the next run a blood mob
            DEAD_IDS.clear();
            FLOOR_CLICKS.clear();
            bloodMobs.clear();
            LANDED.clear();
            CLAIMS.clear();
            lastWatcherPos = null;
            mapBloodAnchor = null;
            UNKNOWN_SKULLS_LOGGED.clear();
            COMPANIONS_LOGGED.clear();
            TAGGED_AT.clear();
            watcherEntityId = null;
            BloodCampMoveTimer.worldChanged();
            AIM.reset(null);
            BloodCampGaze.reset();
            BloodCampWalk.reset();
            walkRoomKnown = false;
            midX = midY = midZ = 0;
            midN = 0;
            middle = null;
            missKey = null;
            missMobId = -1;
            missAsideSince = -1;
            missPlanned = false;
            reportedYaw = Float.NaN;
            reportedPitch = Float.NaN;
            // a new level's game time can be behind the old one's; never let that hold a sound off
            lastKillSoundTick = Long.MIN_VALUE / 2;
            lastLineOfFireLogTick = Long.MIN_VALUE / 2;
        }
        BloodCampMoveTimer.tick();
        TURN.tick(client.player); // first, always: a body turned for a No Rotate click is given back the tick after
        walkTick(client);
        boolean activeNow = isActive();
        if (activeNow != lastActiveLogged) {
            lastActiveLogged = activeNow;
            LOGGER.info("[BloodCamp] tracking {}: inDungeon={} inBoss={} enabled={} tick={}", activeNow ? "on" : "off",
                    DungeonState.isInDungeon(), com.killer560.hub.livemap.LiveMapFeature.isInBoss(), cfg.isEnabled(),
                    client.level != null ? client.level.getGameTime() : -1L);
        }
        if (!activeNow) {
            if (!bloodMobs.isEmpty() || watcherEntityId != null) {
                LOGGER.info("[BloodCamp] inactive: dropped tracked={} watcher={}", bloodMobs.size(), watcherEntityId);
                bloodMobs.clear();
                LANDED.clear();
                CLAIMS.clear();
                watcherEntityId = null;
            }
            if (AIM.isTurning() || AIM.ownsCamera()) {
                AIM.reset(client.player);
            }
            return;
        }
        if (client.player == null || client.level == null) {
            return;
        }
        // The Watcher is normally caught from his equipment packet, but that packet only arrives once - if Blood
        // Camp was switched on mid-run, or the floor was not detected yet when it landed, nothing was ever tracked
        // and the whole feature silently did nothing. A 1 Hz scan closes that hole.
        if (watcherEntityId != null && client.level.getEntity(watcherEntityId) == null) {
            LOGGER.info("[BloodCamp] Watcher #{} no longer in the client world: forgotten, rescanning", watcherEntityId);
            watcherEntityId = null;
        }
        if (watcherEntityId == null) {
            scanForWatcher(client);
            if (lastWatcherPos == null && client.level.getGameTime() % 20 == 0) {
                mapBloodAnchor = com.killer560.hub.livemap.LiveMapFeature.bloodRoomCenter();
            }
        }

        long now = client.level.getGameTime();
        int pingMs = pingMs(client);
        tagBloodMobs(client, now);
        if (!cfg.isEnabled()) {
            // Blood Camp switched off while the Aura held the camera or was turning: let go (tick() below no longer runs the aim)
            if (AIM.isTurning() || AIM.ownsCamera()) {
                AIM.reset(client.player);
            }
            return; // tracking for the Blood Mob ESP only
        }
        tickSounds(cfg, now, pingMs);
        confirmHits(client, now);

        // killer560, 2026-10-15: "Aura and triggerbot should both only work if I am in the blood room."
        boolean inRoom = inBloodRoom(client);
        BloodCampStats.noteInRoom(inRoom);
        // killer560, 2026-11-01: "Have an option to only toggle as mage." With Mage Only on, the Trigger Bot and the
        // Aura act only while the dungeon tab list says he is the Mage (before it says anything: not the Mage).
        com.killer560.hub.dungeonclass.DungeonClass played = cfg.isMageOnly() ? com.killer560.hub.leapmenu.PartyTracker.selfClass() : null;
        boolean classOk = !cfg.isMageOnly() || played == com.killer560.hub.dungeonclass.DungeonClass.MAGE;
        classHeld = !classOk;
        heldClass = played;
        if (classOk != lastClassOkLogged && cfg.isMageOnly()) {
            LOGGER.info("[BloodCamp] Mage Only: {} (class {}) tick={}", classOk ? "Mage, acting" : "not the Mage, holding",
                    played, now);
        }
        lastClassOkLogged = classOk;
        inRoom = (inRoom || cfg.isWorkOutside() && nearBloodRoom(client)) && classOk;
        if (inRoom != lastInBloodRoom) {
            LOGGER.info("[BloodCamp] Blood Room: {} (watcher={} mapType={} watcherTile={}) tick={}", inRoom ? "entered" : "left",
                    watcherEntityId, com.killer560.hub.livemap.LiveMapFeature.currentRoomType(),
                    watcherEntityId != null && inWatcherTile(client), now);
        }
        lastInBloodRoom = inRoom;

        // ---- Aura: pick the mob, then turn (before the Trigger Bot looks, as a hand would already be moving) ------
        // Two kinds of target. A mob still on its way (a tracked trip, from AURA_START_TICKS before it is due), and -
        // killer560, 2026-10-15: "if I run into the room after the kill timer and there are mobs on the floor the aura
        // should kill them" - any mob already standing in the Blood Room that no live trip accounts for: landed before
        // he arrived, past its trip, or hit but still alive. Only ever one he can SEE (killer560, 2026-10-15: "make
        // sure it doesn't track them through walls"): a ray from his eye reaches its box without meeting a block.
        Map.Entry<ArmorStand, BloodMobState> auraTrip = null;
        Entity auraFloor = null;
        // killer560, 2026-11-01: "Dont have it track until the timer is about to go off then it can start tracking if it
        // is in the room." The Aura used to start turning 35 ticks before a mob was due - as soon as it left the wall, a
        // second and a half of a crosshair glued to an empty spot. Now nothing is picked until the click moment (the kill
        // timer, moved by Trigger Offset) is a reaction time plus the turn to it away ({@link #auraLeadTicks}): it starts as
        // late as it can and still be on the mob when it may click.
        // NEVER MISS (killer560, 2026-11-03: "it shouldn't control it. if never miss is on then it should just attack the
        // tick after it spawns"): no Trigger Offset. It still waits for the kill timer itself (killer560, 2026-11-04:
        // "blood camp triggerbot still kills before the kill alert goes off"): KILL at offset 0, then each mob the tick
        // it is there.
        boolean neverMiss = cfg.isNeverMiss();
        double clickBelowAura = triggerTargetTicks(cfg, client);
        long killIn = BloodCampMoveTimer.ticksUntilKillOpen(effectiveTriggerOffsetTicks(cfg));
        // Pre-aim (killer560, 2026-11-18: "the second that a new mob spawn spot is posted unless it is killing something else it
        // should start aiming there"): in Rotate mode a live trip is aimed at as soon as its spot is known, not only within
        // the turn's lead of the kill timer; the one being turned to stays picked until it is dealt with (keep below), so a
        // kill in progress finishes first. The click timing is unchanged (below).
        boolean preAim = cfg.isAuraRotate();
        if (cfg.isAuraEnabled() && inRoom && (preAim || killIn <= AURA_MAX_LEAD_TICKS)) {
            double best = Double.MAX_VALUE;
            // Stay on the mob already being turned to while it is still a target (killer560, 2026-11-01: "it was doing kind
            // of this snap thing if a mob was spawned with a new one being spawned close to it"): a second mob landing
            // beside it, a little more due, used to take the aim mid-turn.
            Map.Entry<ArmorStand, BloodMobState> keep = null;
            for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
                BloodMobState data = entry.getValue();
                if (!liveTrip(entry.getKey(), data, now)) {
                    continue;
                }
                double remaining = remainingTicks(data, now);
                boolean current = java.util.Objects.equals(lastAuraKeyLogged, entry.getKey().getId());
                if (!current && (!preAim && remaining - clickBelowAura > AURA_MAX_LEAD_TICKS || remaining >= best)) {
                    continue; // not due yet, or it cannot beat the one already picked (saves its line-of-sight rays)
                }
                double lead = auraLeadTicks(client, aimPoint(client, data));
                if (!current && !preAim && (remaining - clickBelowAura > lead || killIn > lead)) {
                    continue;
                }
                Entity mob = nearestMob(client, data.endVector);
                if (!visible(client, mob != null ? mob.getBoundingBox() : aimBox(data.endVector))) {
                    continue;
                }
                if (current) {
                    keep = entry;
                }
                if (remaining < best) {
                    best = remaining;
                    auraTrip = entry;
                }
            }
            // A mob already on the floor is killable now: it goes ahead of a trip still more than its own angle away.
            float yaw = client.player.getYRot();
            float pitch = client.player.getXRot();
            Entity keepFloor = null;
            for (Entity mob : floorMobs(client, now)) {
                float[] a = BloodCampAim.angles(client.player.getEyePosition(), mob.getBoundingBox().getCenter());
                double score = (Math.abs(net.minecraft.util.Mth.wrapDegrees(a[0] - yaw)) + Math.abs(a[1] - pitch)) * 0.01;
                boolean current = ("mob" + mob.getId()).equals(lastAuraKeyLogged);
                if (!current && !preAim && killIn > auraLeadTicks(client, mob.getBoundingBox().getCenter())) {
                    continue;
                }
                boolean seen = visible(client, mob.getBoundingBox());
                // Kept through a short loss of sight (bloodcamp-boomer-1129: his 11-29 camp flipped between two live mobs
                // 4 times before the kill timer while he walked past them); the click still needs a clear line.
                if (current && (seen || now - floorSeenAt <= FLOOR_KEEP_TICKS)) {
                    keepFloor = mob;
                }
                if (current && seen) {
                    floorSeenAt = now;
                }
                if (score < best && seen) {
                    best = score;
                    auraFloor = mob;
                    auraTrip = null;
                }
            }
            if (keepFloor != null) {
                auraFloor = keepFloor;
                auraTrip = null;
            } else if (keep != null) {
                auraFloor = null;
                auraTrip = keep;
            }
            if ((auraTrip != null || auraFloor != null) && lastAuraKeyLogged == null) {
                auraPickedAtRemaining = auraTrip != null ? remainingTicks(auraTrip.getValue(), now) - clickBelowAura : -killIn;
            }
        }
        // Kill Silverfish (killer560, 2026-11-29: "kill the silver fish for the aura mode so long as it doesnt slow down what
        // it is doing"): only on a tick with no live trip and no blood mob picked, so a blood mob's pre-aim and kill come first.
        boolean silverfish = false;
        if (auraTrip == null && auraFloor == null && cfg.isAuraEnabled() && cfg.isAuraSilverfish() && inRoom && !anyLiveTrip(now)) {
            auraFloor = silverfish(client);
            silverfish = auraFloor != null;
        }
        Vec3 auraPoint = auraFloor != null ? aimPoint(auraFloor, auraFloor.getId())
                : auraTrip == null ? null : aimPoint(client, auraTrip.getValue());
        Object auraKey = auraFloor != null ? (Object) ("mob" + auraFloor.getId())
                : auraTrip == null ? null : auraTrip.getKey().getId();
        if (auraKey != null && auraKey.equals(missKey) && missPlanned && cfg.getMissPercent() > 0 && !missSent && !missClickedSince && cfg.isAuraRotate()
                && BloodCampMoveTimer.killTimerAllows(effectiveTriggerOffsetTicks(cfg))
                && !com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            Entity ready = auraFloor != null ? auraFloor
                    : neverMiss || remainingTicks(auraTrip.getValue(), now) < clickBelowAura ? nearestMob(client, auraTrip.getValue().endVector) : null;
            Vec3 aside = missAside(client, ready, now);
            auraPoint = aside != null ? aside : auraPoint;
        } else {
            missAsideSince = -1;
        }
        if (!java.util.Objects.equals(auraKey, lastAuraKeyLogged)) {
            lastAuraKeyLogged = auraKey;
            if (auraKey == null) {
                if (cfg.isAuraEnabled()) {
                    LOGGER.info("[BloodCampAim] Aura target: none (inRoom={} tracked={}) tick={}", inRoom, bloodMobs.size(), now);
                }
            } else if (auraFloor != null) {
                LOGGER.info("[BloodCampAim] Aura target: floor mob {} aim={} tick={}", describe(client, auraFloor),
                        String.format(Locale.ROOT, "%.2f,%.2f,%.2f", auraPoint.x, auraPoint.y, auraPoint.z), now);
            } else {
                LOGGER.info("[BloodCampAim] Aura target: trip stand #{} remaining={} ticks aim={} {} tick={}",
                        auraTrip.getKey().getId(), String.format(Locale.ROOT, "%.1f", remainingTicks(auraTrip.getValue(), now)),
                        String.format(Locale.ROOT, "%.2f,%.2f,%.2f", auraPoint.x, auraPoint.y, auraPoint.z),
                        auraTrip.getValue().brief(), now);
            }
        }
        lastAuraPoint = auraPoint;
        lastAuraFloorTarget = auraFloor == null ? -1 : auraFloor.getId();
        // No Rotate (killer560, 2026-11-18): no humanized turn at all; the body is turned by TURN right before the click.
        boolean noRotate = cfg.isAuraEnabled() && !cfg.isAuraRotate();
        // Where the eyes are (bloodcamp-move-1129): a target that cannot be clicked yet is followed loosely, and with no
        // target they rest, go back to the middle of the landing spots, follow the Watcher or look around (BloodCampGaze).
        double slowness = BloodCampConfig.lookSlowness(cfg.getAuraLookSpeed());
        double ticksToClick = silverfish ? 0.0 : auraFloor != null ? killIn
                : auraTrip == null ? 0.0 : Math.max(killIn, remainingTicks(auraTrip.getValue(), now) - clickBelowAura);
        boolean rotating = cfg.isAuraEnabled() && cfg.isAuraRotate();
        lastTicksToClick = ticksToClick;
        if (rotating) {
            Entity w = watcherEntityId == null ? null : client.level.getEntity(watcherEntityId);
            boolean idleLook = !cfg.isAuraFreecam() && inRoom && w != null && BloodCampMoveTimer.greetingSeen()
                    && !BloodCampMoveTimer.isSpawningDone();
            BloodCampGaze.pick(client.player, now, auraKey, auraPoint, ticksToClick,
                    8.0 + BloodCampAim.maxTurnTicks(8f, 4f) * slowness, idleLook,
                    w == null || !inRoom ? null : w.getEyePosition(), landingMiddle());
        } else {
            BloodCampGaze.reset();
        }
        if (auraKey != null && !silverfish) {
            holdBestWeapon(client, now); // while it turns in, so the kill is not held for the swap
        }
        AIM.setSlowness(slowness);
        AIM.tick(client, rotating ? BloodCampGaze.key : null, rotating ? BloodCampGaze.point : null,
                rotating && cfg.isAuraFreecam(), rotating && BloodCampGaze.loose);

        // ---- Attack speed (killer560, 2026-10-15: "limit it to only be able to attack as fast as their attack speed
        // allows them to. For triggerbot do the same."): no click from Blood Camp - Trigger Bot, its retries or the Aura -
        // comes sooner after the last than the held weapon's cooldown (util/AttackCooldown).
        int cooldown = com.killer560.hub.util.AttackCooldown.intervalTicks(client);
        lastCooldownTicks = cooldown;
        // A click stamped on an earlier game clock (another world or server, where getGameTime started lower) reads as a
        // negative gap for thousands of ticks, which held every click: -4404 of 7 in the 2026-10-19 log. A stamp ahead of
        // the clock is stale, so the cooldown is ready.
        boolean cooldownReady = now < lastClickTick || now - lastClickTick >= cooldown;
        // ...and on the server's own clock when it is trusted at both clicks: the server counts the cap in ITS ticks, and a
        // client that stalls and then catches up runs 10 of its ticks in 8 of the server's (testkit 186, bloodcamp2-1102:
        // client clicks exactly 10 ticks apart, 400 ms of wall time, the server saw an 8-tick gap).
        long clockNow = com.killer560.hub.util.PerTickServerClock.now();
        if (cooldownReady && lastClickClockTrusted && com.killer560.hub.util.PerTickServerClock.trusted()
                && clockNow >= lastClickClock && clockNow - lastClickClock < cooldown) {
            cooldownReady = false;
        }
        // ---- The kill timer (killer560, 2026-10-18: "Blood just attacked for triggerbot before the kill timer went
        // off"): no Blood Camp attack - Trigger Bot, Aura or a click between hits - before the Kill Popup's "KILL",
        // moved by the Trigger Offset. A mob's own countdown only says when THAT mob can be hit; until then the
        // Trigger Bot clicked on it alone, 100 ticks before "KILL" in his run. See BloodCampMoveTimer#killTimerAllows.
        // Never Miss waits for it too, at offset 0 (bctrig-1104). From 2026-11-03 it held attackOpen open, and his
        // 2026-11-03/04 camps show the cost: walking in at 00:25:21 it killed two floor mobs 11 and 4 ticks before KILL,
        // and 5 of 27 camps had clicks before the gate (more once KILL moved onto the game time, 333-417 game ticks).
        boolean killTimerOpen = BloodCampMoveTimer.killTimerAllows(effectiveTriggerOffsetTicks(cfg));
        boolean attackOpen = killTimerOpen;
        BloodCampStats.noteKillTimer(killTimerOpen);
        if (killTimerOpen != lastKillTimerOpen) {
            LOGGER.info("[BloodCamp] kill timer gate: {} (KILL shown at tick {}, offset {}) cooldown={} tick={}",
                    (killTimerOpen ? "open, attacks allowed" : "closed, attacks held") + (neverMiss ? " (Never Miss)" : ""),
                    BloodCampMoveTimer.killShownTick(), effectiveTriggerOffsetTicks(cfg), cooldown, now);
        }
        lastKillTimerOpen = killTimerOpen;
        lastAttackOpen = attackOpen;
        trackFloorClicks(client, now);

        // (Trigger Offset's sign: since 2026-11-01 positive is LATE, the slider's right - see BloodCampConfig.)
        // killer560 (2026-09-20): "if I have two levers in my range at once ... have it only pick one and then the
        // other on the next tick". Pick the most-due mob here and send at most one click below.
        //
        // WHEN (killer560, 2026-10-15: "Triggerbot was attacking them before the kill timer actually went off", and an
        // offset of -10..10, default -1, negative = late). The kill timer is the moment the box turns green and the Kill
        // Sound plays: the first tick the time left is under your ping (killable). The click goes on the first tick with
        // time left < ping ticks + offset: the kill timer's own tick, shifted by exactly the offset. With Auto Detect Lag
        // off the ping term is left out, so the click is timed from the countdown's own end instead.
        //
        // NEVER MISS (killer560, 2026-10-15: "attacks the tick it detects the mob is actually there not just when it
        // thinks it will spawn"; 2026-11-03: "it shouldn't control it. if never miss is on then it should just attack the
        // tick after it spawns"): no timer at all - neither the mob's countdown, nor Trigger Offset, nor the Kill Popup's
        // kill timer. The first click goes the first tick a living blood mob is there under his look and in sight: a
        // trip's mob near its landing spot, or (the next-mob pass) any other blood mob in the room. A mob hit but still
        // alive is clicked again at the weapon's pace (his 2026-11-02 camp: one was hit once and left "already hit").
        double clickBelow = triggerTargetTicks(cfg, client);
        hitSound(cfg, now, clickBelow, killTimerOpen);
        boolean triggerBotUsable = cfg.isTriggerBotEnabled() && inRoom
                && !com.killer560.hub.util.ActionGate.containerScreenOpen(client);
        lastTriggerUsable = triggerBotUsable;
        if (triggerBotUsable != lastTriggerUsableLogged) {
            lastTriggerUsableLogged = triggerBotUsable;
            LOGGER.info("[BloodCamp] Trigger Bot {}: enabled={} inRoom={} containerOpen={} clickBelow={} neverMiss={} ping={}ms tick={}",
                    triggerBotUsable ? "usable" : "not usable", cfg.isTriggerBotEnabled(), inRoom,
                    com.killer560.hub.util.ActionGate.containerScreenOpen(client),
                    String.format(Locale.ROOT, "%.1f", clickBelow), neverMiss, pingMs, now);
        }
        double reach = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH;
        Entity triggerTarget = null;
        Entity triggerHit = null;
        BloodMobState triggerData = null;
        boolean triggerIsRetry = false;
        double bestRemaining = Double.MAX_VALUE;
        if (triggerBotUsable && cooldownReady && attackOpen) {
            int retryWindow = hitConfirmTicks(pingMs);
            for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
                ArmorStand entity = entry.getKey();
                BloodMobState data = entry.getValue();
                if (data.endVector == null || entity.isRemoved() || data.confirmed || data.gaveUp) {
                    continue;
                }
                double remainingTicks = remainingTicks(data, now);
                if (remainingTicks >= bestRemaining) {
                    continue;
                }
                boolean retry = false;
                Entity mob = nearestMob(client, data.endVector);
                if (data.clicks == 0) {
                    if (neverMiss) {
                        // Really there: a living mob on the spot, his look on it and reaching it before any block - at any
                        // range (a mage beam or a shortbow does not need melee reach).
                        if (mob == null || remainingTicks < -RETRY_STALE_TICKS || !aimedAtRoughly(client, mob.getBoundingBox())) {
                            continue;
                        }
                    } else if (remainingTicks >= clickBelow || remainingTicks <= -RETRY_STALE_TICKS
                            || (remainingTicks < clickBelow - TRIGGER_WINDOW_TICKS && mob == null)) {
                        // Due, and either inside the window or with the mob really standing on the spot: a prediction
                        // that old with nothing there is stale, but a mob that landed while the kill timer held the
                        // click back is still this trip's to hit (the trip ends at RETRY_STALE_TICKS, liveTrip).
                        continue;
                    }
                } else {
                    // killer560, 2026-10-15: "If you detect that it missed hitting a mob then it should try to kill them
                    // again immediately." A miss: a real mob stands on the landing spot, it took no damage within one
                    // round trip + HIT_CONFIRM_TICKS of the click and is still alive (confirmHits) - or the click was a
                    // swing on air and a mob is now under the crosshair in reach (it was not there yet). With no mob
                    // there at all there is nothing to have missed, so a swing at an empty spot stays one click.
                    if (data.clicks > MAX_RETRIES) {
                        if (now - data.lastClickTick > retryWindow) {
                            data.gaveUp = true;
                            LOGGER.info("[BloodCamp] Trigger Bot gave up on trip stand #{}: {} clicks, no hit within {} ticks ({}) tick={}",
                                    entity.getId(), data.clicks, retryWindow, data.brief(), now);
                        }
                        continue;
                    }
                    if (mob == null || remainingTicks < -RETRY_STALE_TICKS || now - data.lastClickTick < data.retryGap) {
                        continue;
                    }
                    boolean windowOver = now - data.lastClickTick > missRetryTicks(pingMs, neverMiss);
                    boolean nowReachable = !data.lastClickAttacked
                            && resolveAttackTarget(client, entity, data.endVector, reach) != null;
                    if (!windowOver && !nowReachable) {
                        continue;
                    }
                    retry = true;
                }
                // "if my crosshair is looking in a blood mobs spawn hitbox when it goes to spawn have it click once."
                // aimBox is that spawn hitbox, a mob-sized box standing on the predicted spot and reaching up through
                // the drawn box; the stand's or the real mob's own box is accepted too. Judged on the BODY's look (what
                // the movement packets report - the camera can be elsewhere in Freecam Mode), on both the look the
                // server was last told and the one this tick's packet will carry, and never through a block.
                if (!aimedAtRoughly(client, aimBox(data.endVector)) && !aimedAtRoughly(client, entity.getBoundingBox())
                        && (mob == null || !aimedAtRoughly(client, mob.getBoundingBox()))) {
                    continue;
                }
                triggerTarget = entity;
                triggerHit = resolveAttackTarget(client, entity, data.endVector, reach);
                triggerData = data;
                triggerIsRetry = retry;
                bestRemaining = remainingTicks;
            }
        }

        // The Aura kills what it aims at: a floor mob at once, a mob on its way once it is killable (the Trigger Bot's
        // moment, or with Never Miss the tick it is really there), at the weapon's pace, until it dies. At ANY range
        // (killer560, 2026-10-15: "It should always attack with whatever weapon I am holding even if they are out of
        // range no matter the weapon if I am in the room and they are not through a wall. Because mage beam can kill
        // them or short bows. No one really melee them.") - so long as his body's look is on the mob and reaches it
        // before any block. What is sent is what his own click with that weapon sends (see click()).
        Entity auraMob = null;
        BloodMobState auraHitData = null;
        if (triggerTarget == null && cfg.isAuraEnabled() && inRoom && (attackOpen || silverfish)
                && !com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            Entity mob = null;
            if (auraFloor != null) {
                mob = auraFloor;
            } else if (auraTrip != null) {
                BloodMobState data = auraTrip.getValue();
                double remaining = remainingTicks(data, now);
                Entity m = nearestMob(client, data.endVector);
                if (m != null && (neverMiss || remaining < clickBelow)) {
                    mob = m;
                    auraHitData = data;
                }
            }
            if (mob != null && (noRotate ? visible(client, mob.getBoundingBox()) : aimedAt(client, mob.getBoundingBox()))) {
                auraMob = mob;
            } else {
                if (mob != null) {
                    if (auraHeldDue(now, "aim")) {
                        logAuraHeld(now, "aim", "look not on " + describe(client, mob) + " yet (turning="
                                + AIM.isTurning() + ")");
                    }
                } else if (auraTrip != null && auraHeldDue(now, "trip")) {
                    logAuraHeld(now, "trip", "trip stand #" + auraTrip.getKey().getId() + " not hittable yet ("
                            + String.format(Locale.ROOT, "%.1f", remainingTicks(auraTrip.getValue(), now))
                            + " ticks left, clickBelow " + String.format(Locale.ROOT, "%.1f", clickBelow) + ", mob on spot="
                            + (nearestMob(client, auraTrip.getValue().endVector) != null) + ")");
                }
                auraHitData = null;
            }
        } else if (triggerTarget == null && cfg.isAuraEnabled() && (auraFloor != null || auraTrip != null)
                && auraHeldDue(now, "gate")) {
            logAuraHeld(now, "gate", "target chosen but not attacking: inRoom=" + inRoom + " killTimerOpen=" + killTimerOpen + " neverMiss=" + neverMiss
                    + " containerOpen=" + com.killer560.hub.util.ActionGate.containerScreenOpen(client));
        }

        // ---- Trigger Bot on the next mob that comes into range (killer560, 2026-10-18: "then it attacked 1 mob after
        // and didnt attack again"). The Trigger Bot used to act on a mob only through its trip: within 2 blocks of the
        // predicted landing spot, from its due moment until TRIGGER_WINDOW_TICKS after it, while the skull stand was
        // still tracked. A blood mob that landed while he looked elsewhere, or walked off its spot toward him, or landed
        // before the kill timer let anything be clicked, was never clicked at all. Now any blood mob in the Blood Room
        // that no live trip accounts for is clicked the first tick his look meets it (once, plus retries on a miss, the
        // same rule as a trip's), at the weapon's pace - so the next mob is taken as soon as it is under his look.
        Entity triggerFloor = null;
        if (triggerTarget == null && auraMob == null && triggerBotUsable && cooldownReady && attackOpen) {
            triggerFloor = triggerFloorMob(client, now, pingMs, neverMiss);
        }

        // ---- Human clicks between the hits (killer560, 2026-10-15: "make sure it is not only when the server should
        // register, there should be some other ones thrown in to make it look more human as well"). While the Aura is
        // on a mob, or the Trigger Bot is still on a mob it clicked that is not hit yet, extra clicks go between the
        // registering ones at a spam-clicker's irregular pace (HumanClicks). They only fall well inside the weapon's
        // cooldown - at least 2 ticks before the next registering hit may go, so none of them can land as a hit, and
        // the registering hit still goes on the first tick the cap allows. Hypixel only: there a hit inside the
        // cooldown does nothing; on a vanilla server it would cut the next hit's damage.
        Entity fillerMob = null;
        if (auraMob == null || !cooldownReady) {
            fillerMob = auraMob;
            auraMob = cooldownReady ? auraMob : null;
            if (fillerMob == null && triggerBotUsable) {
                for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
                    BloodMobState data = entry.getValue();
                    if (data.clicks == 0 || !liveTrip(entry.getKey(), data, now)) {
                        continue;
                    }
                    Entity m = nearestMob(client, data.endVector);
                    if (m != null && aimedAtRoughly(client, m.getBoundingBox())) {
                        fillerMob = m;
                        break;
                    }
                }
            }
        }
        if (auraMob != null || triggerFloor != null) {
            fillerMob = null;
        }
        boolean fillerNow = false;
        if (fillerMob == null) {
            HUMAN.idle(now);
        } else if (triggerTarget == null && attackOpen && humanClicks
                && com.killer560.hub.util.AttackCooldown.onHypixel(client)
                && now - lastClickTick <= cooldown - 2 && HUMAN.due(now)
                && !com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            fillerNow = true;
        }

        // ---- Miss Percent: the early click of a kill rolled to miss (see auraMissDue). Nothing below changes at 0.
        int missPercent = cfg.getMissPercent();
        if (missPercent > 0 && triggerTarget == null && auraMob == null && triggerFloor == null && !fillerNow && inRoom
                && !com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            BloodMobState early = null;
            boolean due = false;
            if (cfg.isAuraEnabled()) {
                Entity mob = auraFloor != null ? auraFloor
                        : auraTrip == null ? null : nearestMob(client, auraTrip.getValue().endVector);
                due = !noRotate && auraMissDue(client, missPercent, lastAuraKeyLogged, mob,
                        auraTrip == null ? null : auraTrip.getValue().endVector, lastTicksToClick, now);
            } else if (triggerBotUsable) {
                for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
                    BloodMobState data = entry.getValue();
                    if (data.clicks > 0 || data.missSent || !liveTrip(entry.getKey(), data, now)) {
                        continue;
                    }
                    double wait = Math.max(killIn, remainingTicks(data, now) - clickBelow);
                    if (wait > 10.0) {
                        continue;
                    }
                    if (!data.missRolled) {
                        data.missRolled = true;
                        missRolls++;
                        if (HUMAN.rollMiss(missPercent)) {
                            missPlans++;
                            data.missEarly = 2 + java.util.concurrent.ThreadLocalRandom.current().nextInt(3);
                        }
                    }
                    if (data.missEarly > 0 && wait >= 1.5 && wait <= data.missEarly && nearestMob(client, data.endVector) == null
                            && aimedAtRoughly(client, aimBox(data.endVector)) && lookTarget(client, reach) == null) {
                        early = data;
                        due = true;
                        break;
                    }
                }
            }
            if (due && lineOfFireClear(client, null)
                    && com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.BLOOD_CAMP)) {
                Click kind = click(client, null);
                HUMAN.clicked(now);
                missClicks++;
                missOwed = true;
                if (early != null) {
                    early.missSent = true;
                } else {
                    missSent = true;
                }
                ALL_CLICKS.addLast(now);
                while (ALL_CLICKS.size() > 64) {
                    ALL_CLICKS.removeFirst();
                }
                lastTrigger = "early miss " + kind.name().toLowerCase(Locale.ROOT);
                LOGGER.info("[BloodCamp] Miss Percent: early {} on purpose ({}), the kill follows tick={}", kind,
                        early != null ? "Trigger Bot, " + early.missEarly + " ticks early" : "Aura, look still turning in", now);
                return;
            }
        }

        // Mod-wide one-interaction-per-tick gate, after the target is chosen and before anything is marked: a
        // denial leaves the mob as it was, so it is simply clicked on the next tick it allows.
        // killer560, 2026-10-15: "range only blood mobs, because if you do any mob, you could end up hitting mobs
        // outside of the room" - a click (beam, arrow or hit) only goes when nothing but the target is in its way.
        Entity firing = triggerTarget != null ? (triggerHit != null ? triggerHit : nearestMob(client, triggerData.endVector))
                : auraMob != null ? auraMob : triggerFloor != null ? triggerFloor : fillerMob;
        // No Rotate, Auto Simon Says' way (util/TurnFirst): the look the server heard misses the mob, so the body is turned
        // to it this tick (camera held) and the click goes on a later tick, once a movement packet has reported the turn.
        if (noRotate && auraMob != null && triggerTarget == null && !fillerNow) {
            Vec3 eye = client.player.getEyePosition();
            AABB box = auraMob.getBoundingBox();
            Vec3 aim = box.clip(eye, box.getCenter()).orElse(box.getCenter());
            if (!TURN.readyBox(client.player, box, aim, eye.distanceTo(aim) + 1.0)) {
                return;
            }
        }
        if ((fillerNow || triggerTarget != null || auraMob != null || triggerFloor != null)
                && !lineOfFireClear(client, firing)) {
            lineOfFireBlocks++;
            // Said in his log (at most once a second): a held click left no trace at all, so "it never clicked" could not
            // be told from "something stood in the way" (2026-10-19).
            if (!fillerNow) {
                logRefusal(now, "line of fire", lastLineOfFireBlocker + " in the line of fire, target "
                        + describe(client, firing));
            }
            return;
        }
        if (fillerNow && com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.BLOOD_CAMP)) {
            Entity melee = lookTarget(client, reach);
            Click kind = click(client, melee == fillerMob ? fillerMob : null);
            HUMAN.clicked(now);
            fillerClicks++;
            ALL_CLICKS.addLast(now);
            while (ALL_CLICKS.size() > 64) {
                ALL_CLICKS.removeFirst();
            }
            lastTrigger = "human " + kind.name().toLowerCase(Locale.ROOT) + " between hits";
            LOGGER.info("[BloodCamp] between-hits click: {} on {} sinceHit={} of cooldown {} ticks tick={}", kind,
                    describe(client, fillerMob), now - lastClickTick, cooldown, now);
            return;
        }
        if (fillerNow) {
            LOGGER.debug("[BloodCamp] between-hits click held by ActionGate tick={}", now);
        }
        boolean anyTarget = triggerTarget != null || auraMob != null || triggerFloor != null;
        if (anyTarget && !silverfish) {
            holdBestWeapon(client, now);
        }
        if (!anyTarget && cfg.isTriggerBotEnabled()) {
            // Nothing chosen: if his look is on a blood mob anyway, say why it was not clicked (2026-10-19).
            explainTriggerIdle(client, now, inRoom, cooldownReady, cooldown, attackOpen, clickBelow, neverMiss, pingMs);
        }
        if (anyTarget && !com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.BLOOD_CAMP)) {
            logRefusal(now, "action gate", "another automation has this tick's one interaction (ActionGate), target "
                    + describe(client, firing));
            return;
        }
        if (anyTarget) {
            lastRefusalKey = null; // the next refusal after a click is logged at once
            missClickedSince = true;
            if (auraMob != null) {
                missMobId = auraMob.getId();
            }
            if (missOwed) {
                missOwed = false;
                missKills++; // the registering click after an early miss
            }
            lastClickTick = now;
            lastClickClock = com.killer560.hub.util.PerTickServerClock.now();
            lastClickClockTrusted = com.killer560.hub.util.PerTickServerClock.trusted();
            HUMAN.clicked(now);
            ALL_CLICKS.addLast(now);
            while (ALL_CLICKS.size() > 64) {
                ALL_CLICKS.removeFirst();
            }
            RECENT_CLICKS.addLast(now);
            while (RECENT_CLICKS.size() > 32) {
                RECENT_CLICKS.removeFirst();
            }
            if (triggerTarget == null && auraMob == null) {
                Entity melee = lookTarget(client, reach);
                Click done = click(client, melee == triggerFloor ? triggerFloor : null);
                if (done == Click.ATTACK) {
                    triggerAttacks++;
                }
                triggerClicks++;
                triggerFloorClicks++;
                FloorClick fc = FLOOR_CLICKS.computeIfAbsent(triggerFloor.getId(), id -> new FloorClick());
                if (fc.hit) {
                    // hit and still alive (hitButAlive): a new round of clicks, misses counted afresh
                    fc.hit = false;
                    fc.clicks = 0;
                    triggerFinishClicks++;
                } else if (fc.clicks > 0) {
                    triggerRetries++;
                } else {
                    noteFirstClick(triggerFloor, now);
                }
                fc.clicks++;
                fc.lastTick = now;
                lastTrigger = (fc.clicks > 1 ? "retry " : "") + "next mob " + done.name().toLowerCase(Locale.ROOT) + " "
                        + triggerFloor.getType().toShortString() + " #" + triggerFloor.getId()
                        + String.format(Locale.US, ", %.1f blocks",
                        client.player.getEyePosition().distanceTo(triggerFloor.getBoundingBox().getCenter()));
                LOGGER.info("[BloodCamp] Trigger Bot clicked: {} (floor mob, click {} of max {}, cooldown {} ticks) tick={}",
                        lastTrigger, fc.clicks, MAX_RETRIES + 1, cooldown, now);
                return;
            }
            if (triggerTarget == null) {
                Entity melee = lookTarget(client, reach);
                Click done = click(client, melee == auraMob ? auraMob : null);
                auraAttacks++;
                if (auraHitData != null) {
                    auraHitData.clicks++;
                    auraHitData.lastClickTick = now;
                    auraHitData.lastClickAttacked = done == Click.ATTACK;
                    auraHitData.lastAttackedId = done == Click.ATTACK ? auraMob.getId() : -1;
                    auraHitData.retryGap = 2 + java.util.concurrent.ThreadLocalRandom.current().nextInt(3);
                }
                lastTrigger = "aura " + done.name().toLowerCase(Locale.ROOT) + " " + auraMob.getType().toShortString()
                        + " #" + auraMob.getId() + String.format(Locale.US, ", %.1f blocks",
                        client.player.getEyePosition().distanceTo(auraMob.getBoundingBox().getCenter()));
                LOGGER.info("[BloodCamp] Aura clicked: {} (trip={} cooldown {} ticks) tick={}", lastTrigger,
                        auraHitData == null ? "floor" : auraHitData.brief(), cooldown, now);
                return;
            }
            Click done = click(client, triggerHit);
            if (done == Click.ATTACK) {
                triggerAttacks++;
            }
            // Its mob carries this trip's clicks into the next-mob pass, so once the trip is over the mob is not
            // clicked again as if new (one click per mob, plus retries on a miss).
            Entity tripMob = triggerHit != null && !(triggerHit instanceof ArmorStand) ? triggerHit
                    : nearestMob(client, triggerData.endVector);
            if (tripMob != null) {
                FloorClick fc = FLOOR_CLICKS.computeIfAbsent(tripMob.getId(), id -> new FloorClick());
                if (fc.clicks == 0 && triggerData.clicks == 0) {
                    noteFirstClick(tripMob, now);
                }
                fc.clicks = Math.max(fc.clicks, triggerData.clicks + 1);
                fc.lastTick = now;
            }
            triggerData.clicks++;
            triggerData.lastClickTick = now;
            triggerData.lastClickAttacked = done == Click.ATTACK;
            triggerData.lastAttackedId = done == Click.ATTACK ? triggerHit.getId() : -1;
            triggerData.retryGap = 2 + java.util.concurrent.ThreadLocalRandom.current().nextInt(3);
            triggerClicks++;
            if (triggerIsRetry) {
                triggerRetries++;
            } else {
                lastTriggerAt = bestRemaining;
                lastTriggerMobPresent = nearestMob(client, triggerData.endVector) != null;
            }
            lastTrigger = (triggerIsRetry ? "retry " : "") + (done == Click.ATTACK ? "attack "
                    + triggerHit.getType().toShortString() + " #" + triggerHit.getId() : done.name().toLowerCase(Locale.ROOT))
                    + String.format(Locale.US, " at %.1f ticks, %.1f blocks", bestRemaining,
                    client.player.getEyePosition().distanceTo(triggerData.endVector));
            LOGGER.info("[BloodCamp] Trigger Bot clicked: {} (stand #{}, clickBelow={} neverMiss={} ping={}ms cooldown {} ticks) tick={}",
                    lastTrigger, triggerTarget.getId(), String.format(Locale.ROOT, "%.1f", clickBelow), neverMiss, pingMs,
                    cooldown, now);
        }
    }

    // ---- Why the Trigger Bot did not click (killer560, 2026-10-19: "watcher triggerbot still almost never fires") -----
    // Every click already says "Trigger Bot clicked"; a click that did not go said nothing unless something stood in the
    // line of fire, so his log could not tell "never aimed" from "aimed and held". These lines are logging only: they read
    // the same state the decision above read and never change it.

    /** The last refusal logged (its kind) and when; a new kind is logged at once, the same kind once a second. */
    private static String lastRefusalKey;
    private static long lastRefusalLogTick = Long.MIN_VALUE / 2;
    /** The idle check below runs every this many ticks, not every tick (it ray-traces each tracked mob). */
    private static final int REFUSAL_CHECK_TICKS = 4;

    private static void logRefusal(long now, String key, String detail) {
        if (key.equals(lastRefusalKey) && now - lastRefusalLogTick < 20) {
            return;
        }
        lastRefusalKey = key;
        lastRefusalLogTick = now;
        lastLineOfFireLogTick = now;
        LOGGER.info("[BloodCamp] Trigger Bot held: {}", detail);
    }

    private static String lastAuraHeldKey;
    private static long lastAuraHeldTick = Long.MIN_VALUE / 2;

    private static boolean auraHeldDue(long now, String key) {
        return !key.equals(lastAuraHeldKey) || now - lastAuraHeldTick >= 20;
    }

    /** The Aura's own held attacks, the {@link #logRefusal} pattern: a new kind at once, the same kind once a second. */
    private static void logAuraHeld(long now, String key, String detail) {
        if (key.equals(lastAuraHeldKey) && now - lastAuraHeldTick < 20) {
            return;
        }
        lastAuraHeldKey = key;
        lastAuraHeldTick = now;
        LOGGER.info("[BloodCampAim] Aura attack held: {} tick={}", detail, now);
    }

    private static String describe(Minecraft client, Entity e) {
        if (e == null) {
            return "the empty landing spot";
        }
        return e.getType().toShortString() + " #" + e.getId() + String.format(Locale.US, " at %.1f blocks",
                client.player.getEyePosition().distanceTo(e.getBoundingBox().getCenter()));
    }

    /**
     * Nothing was chosen this tick. If his look is roughly on a blood mob (a trip's landing spot, its mob, or a blood mob
     * on the floor) or on an untagged mob in the Blood Room, logs the first gate that stopped it.
     */
    private static void explainTriggerIdle(Minecraft client, long now, boolean inRoom, boolean cooldownReady, int cooldown,
                                           boolean killTimerOpen, double clickBelow, boolean neverMiss, int pingMs) {
        if (now % REFUSAL_CHECK_TICKS != 0 || watcherEntityId == null) {
            return;
        }
        // The thing he is aimed at, and the trip-level reason it was skipped (null when only a room gate is left).
        String target = null;
        String key = null;
        String reason = null;
        for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
            ArmorStand stand = entry.getKey();
            BloodMobState data = entry.getValue();
            if (data.endVector == null || stand.isRemoved()) {
                continue;
            }
            double remaining = remainingTicks(data, now);
            if (remaining <= -RETRY_STALE_TICKS || remaining > AURA_START_TICKS + 40) {
                continue;
            }
            Entity mob = nearestMob(client, data.endVector);
            if (!aimedAtRoughly(client, aimBox(data.endVector)) && !aimedAtRoughly(client, stand.getBoundingBox())
                    && (mob == null || !aimedAtRoughly(client, mob.getBoundingBox()))) {
                continue;
            }
            target = String.format(Locale.US, "trip #%d (%s, %.1f ticks left)", stand.getId(),
                    mob == null ? "no mob on the spot yet" : describe(client, mob), remaining);
            if (data.confirmed) {
                key = "trip hit";
                reason = "its mob was already hit";
            } else if (data.gaveUp) {
                key = "trip gave up";
                reason = "gave up after " + MAX_RETRIES + " retries";
            } else if (data.clicks == 0 && neverMiss && mob == null) {
                key = "never miss";
                reason = "Never Miss: no blood mob has appeared on or near the landing spot yet";
            } else if (data.clicks == 0 && !neverMiss && remaining >= clickBelow) {
                key = "not due";
                reason = String.format(Locale.US, "not due yet (clicks below %.1f ticks left)", clickBelow);
            } else if (data.clicks == 0 && !neverMiss && remaining < clickBelow - TRIGGER_WINDOW_TICKS && mob == null) {
                key = "stale";
                reason = "past its window with no mob on the spot";
            } else if (data.clicks > 0 && mob == null) {
                key = "clicked";
                reason = "already clicked, no mob on the spot to retry on";
            } else if (data.clicks > 0) {
                key = "confirm";
                reason = "clicked " + data.clicks + "x, waiting " + missRetryTicks(pingMs, neverMiss) + " ticks to see a hit";
            }
            break;
        }
        if (target == null) {
            int confirm = missRetryTicks(pingMs, neverMiss);
            for (Entity mob : floorMobs(client, now)) {
                if (!aimedAtRoughly(client, mob.getBoundingBox())) {
                    continue;
                }
                target = "blood mob " + describe(client, mob);
                FloorClick fc = FLOOR_CLICKS.get(mob.getId());
                if (fc != null && fc.hit && !neverMiss) {
                    key = "floor hit";
                    reason = "hit, still alive: clicked again once its hurt flash is over";
                } else if (fc != null && fc.clicks > MAX_RETRIES) {
                    key = "floor gave up";
                    reason = "gave up after " + MAX_RETRIES + " retries";
                } else if (fc != null && now - fc.lastTick <= confirm) {
                    key = "confirm";
                    reason = "clicked, waiting " + confirm + " ticks to see a hit";
                }
                break;
            }
        }
        if (target == null) {
            // A mob in the Blood Room under his look that is not tagged as a blood mob: the bot never targets it.
            Entity watcher = client.level.getEntity(watcherEntityId);
            if (watcher != null) {
                for (Entity e : client.level.getEntities(client.player, client.player.getBoundingBox().inflate(AIM_RANGE),
                        x -> isAttackableMob(x) && !isBloodMob(x) && x.getId() != watcherEntityId)) {
                    if (inRoomTile(client, e.position()) && aimedAtRoughly(client, e.getBoundingBox())) {
                        logRefusal(now, "untagged", "aimed at " + describe(client, e)
                                + ", which is not tracked as a blood mob (no blood name tag, no trip landed on it)");
                        return;
                    }
                }
            }
            return; // not aimed at anything of the Watcher's: nothing to explain
        }
        if (classHeld) {
            logRefusal(now, "class", "Mage Only and class is " + heldClass + " (" + target + ")");
        } else if (!inRoom) {
            logRefusal(now, "room", "not in the Blood Room (" + target + ")");
        } else if (com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            logRefusal(now, "screen", "a container screen is open (" + target + ")");
        } else if (!killTimerOpen) {
            long kill = BloodCampMoveTimer.killShownTick();
            logRefusal(now, "kill timer", (kill < 0 ? "kill timer not up: waiting for the Watcher's last-wave line"
                    : "kill timer not up: KILL in " + (kill - now) + " ticks, Trigger Offset (late) "
                    + BloodCampConfig.getInstance().getTriggerOffsetTicks()) + " (" + target + ")");
        } else if (!cooldownReady) {
            logRefusal(now, "cooldown", "attack cooldown, " + (now - lastClickTick) + " of " + cooldown + " ticks ("
                    + target + ")");
        } else if (reason != null) {
            logRefusal(now, key, reason + " (" + target + ")");
        } else {
            logRefusal(now, "other", "aimed but no gate explains it (" + target + ")");
        }
    }

    /** The between-hits click timing (a spam-clicker's pace; see {@link HumanClicks}). */
    private static final HumanClicks HUMAN = new HumanClicks();
    /** Testkit hook: the cases that measure only the registering hits switch the between-hits clicks off. Not a saved
     *  setting - it is always on in play. */
    static boolean humanClicks = true;
    private static int fillerClicks;
    /** Every Blood Camp click's game tick, registering and between-hits alike (last 64, oldest first). */
    private static final java.util.ArrayDeque<Long> ALL_CLICKS = new java.util.ArrayDeque<>();

    public static int fillerClicks() {
        return fillerClicks;
    }

    public static List<Long> allClickTicks() {
        return new ArrayList<>(ALL_CLICKS);
    }

    public static void setHumanClicks(boolean on) {
        humanClicks = on;
    }

    /** What one Blood Camp click sent. */
    enum Click { ATTACK, SWING, USE }

    /** Testkit: clicks of each kind sent (attack, swing on air, right-click use). */
    private static final int[] CLICKS_BY_KIND = new int[3];

    public static int clicksOfKind(String kind) {
        return CLICKS_BY_KIND[Click.valueOf(kind).ordinal()];
    }

    /**
     * One click with whatever he holds, the way his own button would send it. A Hypixel shortbow ("Shortbow: Instantly
     * shoots!" in its lore) shoots on a right click: a use, which vanilla lets go of on the next tick because the use key
     * is not held - a tap. Anything else is a left click: an attack plus the swing on a mob within melee reach under his
     * look ({@code melee}), otherwise the swing alone - which is all a real left click sends there, and what a mage
     * weapon's beam (and Hypixel's other left-click abilities) fire on. The attack-speed cap is the caller's.
     */
    private static Click click(Minecraft client, Entity melee) {
        BloodCampStats.noteAction(client);
        if (com.killer560.hub.util.AttackCooldown.isShortbow(client.player.getMainHandItem())) {
            client.gameMode.useItem(client.player, net.minecraft.world.InteractionHand.MAIN_HAND);
            CLICKS_BY_KIND[Click.USE.ordinal()]++;
            return Click.USE;
        }
        if (melee != null) {
            client.gameMode.attack(client.player, melee);
        }
        com.killer560.hub.compat.McCompat.swingAttack(client.player);
        Click kind = melee != null ? Click.ATTACK : Click.SWING;
        CLICKS_BY_KIND[kind.ordinal()]++;
        return kind;
    }

    // ---- Blood mobs, by identity ---------------------------------------------------------------------------------

    /**
     * Entity ids of the Watcher's blood mobs: the mob that stands on a tracked trip's landing spot as the trip ends.
     * Kept for as long as the entity is alive, wherever it walks (killer560, 2026-10-15: "they walk out of the room"),
     * cleared with the level. The Aura, the Trigger Bot and Dungeon Mob Highlight's Blood Mobs only ever act on these
     * (killer560: "don't have it attack any mob, range only blood mobs").
     */
    private static final Set<Integer> BLOOD_IDS = new java.util.HashSet<>();
    /** A trip's mob is taken when it is due within this many ticks (or later): the moment it lands. */
    private static final double TAG_WITHIN_TICKS = 10.0;
    /** A blood mob's id is kept this long while the client holds no entity for it (it walked out of range). */
    private static final long BLOOD_KEEP_TICKS = 1200L;
    private static int lineOfFireBlocks;
    /** What last stood in the line of fire, and the tick that was last logged. */
    private static String lastLineOfFireBlocker = "none";
    private static long lastLineOfFireLogTick = Long.MIN_VALUE / 2;

    public static Set<Integer> bloodMobIds() {
        return Set.copyOf(BLOOD_IDS);
    }

    public static int lineOfFireBlocks() {
        return lineOfFireBlocks;
    }

    static boolean isBloodMob(Entity e) {
        return isAttackableMob(e) && BLOOD_IDS.contains(e.getId());
    }

    /**
     * {@code BloodMobNames.isBloodTag(strip(stand.getName().getString()).trim())}, remembered per stand for as long as
     * its name Component is the same object (a name changes only by a new one arriving in the entity's data). The scan
     * below reads every named stand of the loaded world every 5 ticks, and the sim's and a real floor's mob and secret
     * labels made that a Component flatten, a strip and a regex each, every time (fps-auto-1015).
     */
    private static boolean isBloodTagCached(ArmorStand stand) {
        net.minecraft.network.chat.Component name = stand.getName();
        TagMemo m = TAG_MEMO.get(stand.getId());
        if (m != null && m.name == name) {
            return m.tag;
        }
        String plain = com.killer560.hub.util.ChatObserver.stripCodes(name.getString()).trim();
        boolean tag = BloodMobNames.isBloodTag(plain);
        if (TAG_MEMO.size() > 4096) {
            TAG_MEMO.clear(); // entity ids of a long session; the memo only saves work, losing it costs one re-read
        }
        TAG_MEMO.put(stand.getId(), new TagMemo(name, tag));
        return tag;
    }

    private record TagMemo(net.minecraft.network.chat.Component name, boolean tag) {
    }

    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<TagMemo> TAG_MEMO =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();

    private static void tagBloodMobs(Minecraft client, long now) {
        BLOOD_IDS.removeIf(id -> {
            Entity e = client.level.getEntity(id);
            if (e != null && !e.isRemoved() && e.isAlive() && !DEAD_IDS.contains(id) && isAttackableMob(e)) {
                return false;
            }
            // bloodhl-1130 (his 2026-11-30 camp: a Livid tagged at 21:58:53 and 21:58:56 was dropped in between while the
            // client had no entity for the id, walked out of the Blood Room tile and could never be tagged again, so it was
            // never drawn): an id the client simply does not hold yet is kept for a while; only a dead mob or an expired id goes.
            if (e == null && !DEAD_IDS.contains(id) && now - taggedAt(id) < BLOOD_KEEP_TICKS) {
                return false;
            }
            if (e != null && (!e.isAlive() || DEAD_IDS.contains(id))) {
                BloodCampStats.onBloodMobDied(id);
            }
            return true;
        });
        if (!DEAD_IDS.isEmpty() && now % 20 == 0) {
            DEAD_IDS.removeIf(id -> client.level.getEntity(id) == null); // gone from the level: ids are not reused
        }
        // By name (killer560, 2026-10-15): a blood mob that landed while he was too far away for the client to see its
        // trip still has its name tag - see BloodMobNames. Every tick, over the Watcher's room tile only. This was every
        // 5 ticks over every entity in the world, and the owner's F7 camp (2026-11-02, "Trigger Bot clicks were very
        // delayed") shows what that cost: 9 of its 16 mobs were found only by this scan, every one on a tick that is a
        // multiple of 5 (1270, 1330, 1530, 1580, 1730, 1835, 1850, 1945, 1995), so a mob that appeared just after a scan
        // was no target for up to 4 more ticks ("aimed at player #334682 ... which is not tracked as a blood mob" the tick
        // before it was tagged). Everything outside the tile was never tagged here anyway (inRoomTile below).
        Entity watcherNow = watcherEntityId == null ? null : client.level.getEntity(watcherEntityId);
        if (watcherNow != null) {
            double cx = com.killer560.hub.livemap.LiveMapFeature.START_X + 32.0 * roomTile(watcherNow.getX());
            double cz = com.killer560.hub.livemap.LiveMapFeature.START_Z + 32.0 * roomTile(watcherNow.getZ());
            AABB tile = new AABB(cx - 16.5, watcherNow.getY() - 40, cz - 16.5, cx + 16.5, watcherNow.getY() + 40, cz + 16.5);
            for (Entity e : client.level.getEntities((Entity) null, tile, x -> true)) {
                if (e instanceof ArmorStand stand && stand.hasCustomName()) {
                    // Only inside the Blood Room (killer560, 2026-11-01: "something is highlighting all fels ... It is coming
                    // currently from the blood mob highlight"): "Fels", "Skull" and the rest are ordinary dungeon mob names
                    // too, so a name tag anywhere on the floor used to make its mob a blood mob. A starred tag (✯) is never
                    // the Watcher's.
                    if (inRoomTile(client, stand.position()) && isBloodTagCached(stand)
                            && !stand.getName().getString().contains("\u272F")) {
                        Entity mob = BloodMobNames.mobFor(client, stand);
                        // isAttackableMob: alive, not dead by the death event, not a player summon (his 2026-11-02 camp:
                        // "blood mob tagged by name tag: sheep #333445" - his own Guided Sheep under a blood name tag, which
                        // Blood Mobs ESP then drew), not excluded.
                        if (mob != null && (watcherEntityId == null || mob.getId() != watcherEntityId) && isAttackableMob(mob)) {
                            if (addBloodId(mob.getId(), now)) {
                                LOGGER.info("[BloodCamp] blood mob tagged by name tag: {} tick={}", describe(client, mob), now);
                            }
                        }
                    }
                } else if (BloodMobNames.isNamedNpc(client, e) && inRoomTile(client, e.position()) && isAttackableMob(e)) {
                    // isAttackableMob (alive) too: a dead named NPC used to be re-tagged on every scan until Hypixel removed
                    // it (his 2026-11-02 log: "tagged as named NPC: player #334484" at 1640, 1645, 1650 and 1655).
                    if (addBloodId(e.getId(), now)) {
                        LOGGER.info("[BloodCamp] blood mob tagged as named NPC: {} tick={}", describe(client, e), now);
                    }
                } else if (isRoomNpc(client, e) && isAttackableMob(e)) {
                    // killer560, 2026-10-19: "watcher triggerbot still almost never fires." His run's log: the click was
                    // held for "player #1158128 in the line of fire" - a player-model NPC (not a real player: those are
                    // version 4) standing in the Blood Room that neither its name tag nor a trip's landing had tagged.
                    // Untagged, it was not a target (nearestMob, the next-mob pass and Never Miss all read BLOOD_IDS) and
                    // it blocked the click on every mob behind it. Nothing but the Watcher's summons is a player-model
                    // NPC inside the Blood Room, so one there is a blood mob.
                    if (addBloodId(e.getId(), now)) {
                        LOGGER.info("[BloodCamp] blood mob tagged as player-model NPC in the room: {} tick={}",
                                describe(client, e), now);
                    }
                }
            }
        }
        for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
            tagLanding(client, now, entry.getKey().getId(), entry.getValue(), Long.MIN_VALUE);
        }
        if (!LANDED.isEmpty()) {
            LANDED.entrySet().removeIf(entry -> tagLanding(client, now, entry.getKey(), entry.getValue().data(),
                    entry.getValue().removedAt()));
        }
    }

    /**
     * A trip's mob: the attackable mob nearest its predicted spot, from {@link #TAG_WITHIN_TICKS} before it is due until
     * {@link #RETRY_STALE_TICKS} after. Returns whether the trip is finished with (its mob tagged, or stale) - for a
     * {@link #LANDED} trip, which is then dropped.
     */
    private static boolean tagLanding(Minecraft client, long now, int standId, BloodMobState data, long removedAt) {
        boolean landed = removedAt != Long.MIN_VALUE;
        if (data.endVector == null || remainingTicks(data, now) <= -RETRY_STALE_TICKS) {
            return true;
        }
        if (remainingTicks(data, now) > TAG_WITHIN_TICKS) {
            return false;
        }
        if (data.tagWindowAt == Long.MIN_VALUE) {
            data.tagWindowAt = now;
        }
        if (data.mobId >= 0 && BLOOD_IDS.contains(data.mobId)) {
            return true;
        }
        // A mob tagged before this trip's window opened is never this trip's (owner's camp 2026-11-02 run 3: trip #479208,
        // due at 1986, silently took the giant #481603 tagged by its name tag at 1862, which stood beside the spot - no
        // "tagged" line, and no "kept for the mob" line when its stand went - so its own mob, the giant #481789, was never
        // tagged: "aimed at giant #481789 ... which is not tracked as a blood mob" and no click on it after the kill timer).
        // One tagged since (the room scan, the same tick) is its mob.
        long since = landed ? Math.min(removedAt, data.tagWindowAt) : data.tagWindowAt;
        AABB search = new AABB(data.endVector, data.endVector).inflate(TARGET_SEARCH_RADIUS);
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity c : client.level.getEntities(client.player, search, BloodCampFeature::isAttackableMob)) {
            if (watcherEntityId != null && c.getId() == watcherEntityId) {
                continue;
            }
            if (owedElsewhere(c, data.endVector, now)) {
                continue;
            }
            // Only a mob in the landing spot's own room tile (bloodhl-1130: a mob of another room that merely stood near).
            if (roomTile(c.getX()) != roomTile(data.endVector.x) || roomTile(c.getZ()) != roomTile(data.endVector.z)) {
                continue;
            }
            if (BLOOD_IDS.contains(c.getId())) {
                if (taggedAt(c.getId()) >= since) {
                    data.mobId = c.getId();
                    noteClaim(data);
                    return true;
                }
                continue;
            }
            double d = c.position().distanceToSqr(data.endVector);
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        if (best == null) {
            return false;
        }
        data.mobId = best.getId();
        noteClaim(data);
        if (addBloodId(best.getId(), now)) {
            LOGGER.info("[BloodCamp] blood mob tagged by trip landing{}: {} stand #{} offSpot={} tick={}",
                    landed ? " (stand already removed)" : "", describe(client, best), standId,
                    String.format(Locale.ROOT, "%.2f", Math.sqrt(bestD)), now);
        }
        return true;
    }

    /** Game tick each blood mob was tagged on, by id (testkit: tag latency). Cleared with the level. */
    private static final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap TAGGED_AT =
            new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();

    public static long taggedAt(int id) {
        return TAGGED_AT.containsKey(id) ? TAGGED_AT.get(id) : -1L;
    }

    private static boolean addBloodId(int id, long now) {
        if (!BLOOD_IDS.add(id)) {
            return false;
        }
        if (TAGGED_AT.size() > 4096) {
            TAGGED_AT.clear();
        }
        TAGGED_AT.put(id, now);
        return true;
    }

    /** A player-model NPC (version-2 UUID) alive inside the Blood Room tile, the Watcher excluded - see tagBloodMobs. */
    private static boolean isRoomNpc(Minecraft client, Entity e) {
        return e instanceof Player p && p != client.player && p.getUUID().version() == 2 && p.isAlive() && !p.isRemoved()
                && !DEAD_IDS.contains(p.getId()) && (watcherEntityId == null || p.getId() != watcherEntityId)
                && inRoomTile(client, p.position());
    }

    /**
     * Whether a click aimed along his body's look would only meet {@code target}: no other living thing that is not a
     * blood mob inside the Blood Room within 0.6 blocks of the line, from his eye out to the first block (or 48 blocks)
     * - past the target too, because a beam or an arrow carries on. Real players are not in the way (nothing of his
     * hits them), and neither is what players fire into the room ({@link #isPlayerSummon}). The Watcher is in the way
     * only in FRONT of the target: behind it he is what every hand's beam already flies at (he cannot be hurt and never
     * leaves the Blood Room), and holding the click for him there held most of a camp's clicks (2026-10-19 log, "zombie
     * #1158052 in the line of fire").
     */
    static boolean lineOfFireClear(Minecraft client, Entity target) {
        Vec3 eye = client.player.getEyePosition();
        Vec3 dir = Vec3.directionFromRotation(client.player.getXRot(), client.player.getYRot());
        double len = blockDistance(client, eye, dir, AIM_RANGE);
        Vec3 end = eye.add(dir.scale(len));
        double targetFar = target == null ? -1.0
                : target.getBoundingBox().clip(eye, end).map(h -> h.distanceTo(eye))
                        .orElse(target.getBoundingBox().getCenter().distanceTo(eye));
        for (Entity e : client.level.getEntities(client.player, new AABB(eye, end).inflate(1.0),
                x -> x instanceof LivingEntity && !(x instanceof ArmorStand) && x.isAlive()
                        && !(x instanceof Player && x.getUUID().version() == 4) && !isPlayerSummon(x))) {
            if (e == target) {
                continue;
            }
            // The Watcher never blocks (killer560, 2026-11-03: "it is not a true obstacle, my beam can still go through it").
            if (watcherEntityId != null && e.getId() == watcherEntityId) {
                continue;
            }
            // Nor do his parts (2026-11-03 run: zombie #250442 beside Watcher #250440 held a swing 25 ticks - "the watchful eye
            // things"): anything invisible, or anything within 3 blocks of the Watcher.
            if (e.isInvisible() || lastWatcherPos != null && e.position().distanceToSqr(lastWatcherPos) <= 9.0) {
                continue;
            }
            // The Watcher's margin is a projectile's own (a vanilla arrow collides with a box grown by 0.3), not the 0.6 kept
            // for every other thing in the room: owner's last mob 2026-11-03 (player #1135264 at 7.8 blocks) was held for 10
            // ticks by the Watcher standing near the line, then swung at 6.8 blocks and missed (hit=false).
            double margin = watcherEntityId != null && e.getId() == watcherEntityId ? WATCHER_LINE_MARGIN : 0.6;
            if (!e.getBoundingBox().inflate(margin).clip(eye, end).isPresent() && !e.getBoundingBox().inflate(margin).contains(eye)) {
                continue;
            }
            if (watcherEntityId != null && e.getId() == watcherEntityId && targetFar >= 0.0) {
                double watcherNear = e.getBoundingBox().inflate(margin).contains(eye) ? 0.0
                        : e.getBoundingBox().inflate(margin).clip(eye, end).map(h -> h.distanceTo(eye)).orElse(0.0);
                if (watcherNear > targetFar) {
                    continue; // behind the target
                }
            }
            if (!isBloodMob(e) || !inRoomTile(client, e.position())) {
                lastLineOfFireBlocker = e.getType().toShortString() + " #" + e.getId();
                return false;
            }
        }
        return true;
    }

    /** {@link #inRoomTile} for other features (Dungeon Mob Highlight's Fel skulls): false while no Watcher is known. */
    public static boolean inBloodRoomTile(Vec3 p) {
        Minecraft client = Minecraft.getInstance();
        return client.level != null && inRoomTile(client, p);
    }

    /** Whether {@code p} is in the Watcher's room tile (the Blood Room). */
    private static boolean inRoomTile(Minecraft client, Vec3 p) {
        // The live Watcher only (his remembered spot is for trips, watcherAnchor): Dungeon Mob Highlight's Fel skulls and the name-tag
        // scan read this, and with no Watcher in the world nothing is "in the Blood Room" (1101-esp-fels).
        Entity watcher = watcherEntityId == null ? null : client.level.getEntity(watcherEntityId);
        return watcher != null && roomTile(p.x) == roomTile(watcher.getX()) && roomTile(p.z) == roomTile(watcher.getZ())
                && Math.abs(p.y - watcher.getY()) < 40.0;
    }

    /** Game tick of Blood Camp's last click (Trigger Bot or Aura) - the attack-speed cap counts from it. */
    private static long lastClickTick = Long.MIN_VALUE / 2;
    /** {@code PerTickServerClock} at the last click, and whether it was trusted then (the cap on the server's clock). */
    private static long lastClickClock = Long.MIN_VALUE / 2;
    private static boolean lastClickClockTrusted;
    /** Testkit: the cap in force last tick, Aura attacks sent, the floor mob the Aura last aimed at (-1 none), and
     *  whether a living mob stood on the spot when the last first click went. */
    private static int lastCooldownTicks;
    /** Logging only: last Aura target key logged, and the active state last logged. */
    private static Object lastAuraKeyLogged;
    private static boolean lastActiveLogged;
    private static boolean lastTriggerUsableLogged;
    private static int auraAttacks;
    private static int lastAuraFloorTarget = -1;
    private static boolean lastTriggerMobPresent;

    /** Game ticks of Blood Camp's last 32 clicks, oldest first (the testkit checks the client's own spacing). */
    private static final java.util.ArrayDeque<Long> RECENT_CLICKS = new java.util.ArrayDeque<>();

    public static List<Long> recentClickTicks() {
        return new ArrayList<>(RECENT_CLICKS);
    }

    public static int lastCooldownTicks() {
        return lastCooldownTicks;
    }

    public static int auraAttacks() {
        return auraAttacks;
    }

    public static int lastAuraFloorTarget() {
        return lastAuraFloorTarget;
    }

    public static boolean lastTriggerMobPresent() {
        return lastTriggerMobPresent;
    }

    /** The Trigger Bot's clicks on one blood mob (by entity id): how many, the last one's tick, and whether it has been
     *  hurt since the first - then it is done and never clicked again. */
    private static final class FloorClick {
        int clicks;
        long lastTick;
        boolean hit;
    }

    /** Per blood mob, the Trigger Bot's clicks (trip clicks and next-mob clicks alike). Entity ids belong to the level. */
    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<FloorClick> FLOOR_CLICKS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    /** Testkit: next-mob clicks sent, and whether the kill timer let attacks through last tick. */
    private static int triggerFloorClicks;
    private static boolean lastKillTimerOpen = true;

    public static int triggerFloorClicks() {
        return triggerFloorClicks;
    }

    public static boolean lastKillTimerOpen() {
        return lastKillTimerOpen;
    }

    /**
     * A clicked mob that was hit and is still alive gets clicked again (owner's camp 2026-11-02 run 3: "it killed the first
     * few but not all of them it left one"; his log: player #481791 "hit seen" at 2107, then "Trigger Bot held: already hit"
     * with him looking at it from 1.4 to 7.5 blocks until it died at 2228, 121 ticks later, killed by something else).
     * "Hit" used to mean done for good, which is right for a mob one hit kills and leaves a tougher one standing. Now it may
     * be clicked again once the last hit's hurt flash is over (its hurtTime back to 0, so a new hit can be seen) and the
     * confirm window since our last click has passed; the click still waits for the weapon's cooldown like any other.
     */
    private static boolean hitButAlive(Entity mob, FloorClick fc, long now, int confirm) {
        return mob.isAlive() && mob instanceof LivingEntity living && living.hurtTime == 0 && now - fc.lastTick > confirm;
    }

    /** Hit mobs clicked again while still alive (testkit). */
    private static int triggerFinishClicks;

    public static int triggerFinishClicks() {
        return triggerFinishClicks;
    }

    /** Whether Blood Camp's attacks were let through last tick: the kill timer open, or Never Miss on. */
    private static boolean lastAttackOpen = true;

    public static boolean lastAttackOpen() {
        return lastAttackOpen;
    }

    /** Testkit: the last first click on a blood mob - its id, the tick it went, and the tick that mob was tagged. */
    private static int lastFirstClickMob = -1;
    private static long lastFirstClickTick = -1L;
    private static long lastFirstClickTaggedAt = -1L;

    public static long[] lastFirstClickForTest() {
        return new long[]{lastFirstClickMob, lastFirstClickTick, lastFirstClickTaggedAt};
    }

    private static void noteFirstClick(Entity mob, long now) {
        if (mob == null || mob instanceof ArmorStand) {
            return;
        }
        lastFirstClickMob = mob.getId();
        lastFirstClickTick = now;
        lastFirstClickTaggedAt = taggedAt(mob.getId());
    }

    /** Marks a clicked mob done once it is hurt (by anyone - the hurt flash after a click) and forgets dead ones. */
    private static void trackFloorClicks(Minecraft client, long now) {
        if (FLOOR_CLICKS.isEmpty()) {
            return;
        }
        var it = FLOOR_CLICKS.int2ObjectEntrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Entity e = client.level.getEntity(entry.getIntKey());
            if (e == null || e.isRemoved() || !e.isAlive()) {
                LOGGER.info("[BloodCamp] clicked mob #{} dead or gone (clicks={} hit={}) tick={}", entry.getIntKey(),
                        entry.getValue().clicks, entry.getValue().hit, now);
                it.remove();
                continue;
            }
            FloorClick fc = entry.getValue();
            if (!fc.hit && now > fc.lastTick && e instanceof LivingEntity living && living.hurtTime > 0) {
                fc.hit = true;
                LOGGER.info("[BloodCamp] hit seen on clicked mob {} (clicks={}, {} ticks after the last) tick={}",
                        describe(client, e), fc.clicks, now - fc.lastTick, now);
            }
        }
    }

    /**
     * The blood mob the Trigger Bot clicks next outside any trip: one in the Blood Room that no live trip accounts for
     * ({@link #floorMobs}), under his body's look before any block, not hurt since a click of ours, and either never
     * clicked or clicked without effect - nothing seen hurt within one round trip + {@link #HIT_CONFIRM_TICKS} - at most
     * {@link #MAX_RETRIES} more times. The nearest along his look wins. Null when there is none.
     */
    private static Entity triggerFloorMob(Minecraft client, long now, int pingMs, boolean neverMiss) {
        int confirm = hitConfirmTicks(pingMs);
        int missRetry = missRetryTicks(pingMs, neverMiss);
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        Vec3 eye = client.player.getEyePosition();
        for (Entity mob : floorMobs(client, now)) {
            FloorClick fc = FLOOR_CLICKS.get(mob.getId());
            // A hit mob that is still alive is clicked again: with Never Miss at once, at the weapon's pace, while his look is
            // on it (nevermiss-1102); without it once the last hit's hurt flash is over (bloodcamp2-1102 hitButAlive).
            if (fc != null && fc.hit ? !(neverMiss ? mob.isAlive() : hitButAlive(mob, fc, now, confirm))
                    : fc != null && (fc.clicks > MAX_RETRIES || now - fc.lastTick <= missRetry)) {
                continue;
            }
            if (!aimedAtRoughly(client, mob.getBoundingBox())) {
                continue;
            }
            double d = mob.getBoundingBox().getCenter().distanceToSqr(eye);
            if (d < bestD) {
                bestD = d;
                best = mob;
            }
        }
        return best;
    }

    /** Move Around (cheat, Aura): keeps him in the ring round the live landing spots; releases its keys the moment it is not wanted. */
    private static void walkTick(Minecraft client) {
        BloodCampConfig c = BloodCampConfig.getInstance();
        boolean wanted = com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && c.isAuraEnabled() && c.isMoveAround() && isActive()
                && client.player != null && client.level != null && watcherEntityId != null && inWatcherTile(client); // only while he stands in the room itself (killer560 11-18)
        Vec3 centre = null;
        int plan = 0;
        double soonest = Double.MAX_VALUE;
        if (wanted) {
            long now = client.level.getGameTime();
            // Wall Corner: when the first mob may be clicked (its trip's end, never before the kill timer)
            long killIn = c.isWallCorner() ? BloodCampMoveTimer.ticksUntilKillOpen(effectiveTriggerOffsetTicks(c)) : 0L;
            if (c.isWallCorner()) {
                plan = BloodCampWalk.CORNER | (killIn > 0 ? BloodCampWalk.BEFORE_KILL : 0);
            }
            double sx = 0;
            double sz = 0;
            int n = 0;
            for (Map.Entry<ArmorStand, BloodMobState> e : bloodMobs.entrySet()) {
                if (liveTrip(e.getKey(), e.getValue(), now)) {
                    sx += e.getValue().endVector.x;
                    sz += e.getValue().endVector.z;
                    n++;
                    if (plan != 0) {
                        soonest = Math.min(soonest, Math.max(killIn, remainingTicks(e.getValue(), now)));
                    }
                }
            }
            for (Entity mob : floorMobs(client, now)) {
                sx += mob.getX();
                sz += mob.getZ();
                n++;
                soonest = Math.min(soonest, killIn);
            }
            if (n > 0) {
                centre = new Vec3(sx / n, client.player.getY(), sz / n);
            }
            Entity w = client.level.getEntity(watcherEntityId);
            WALK_ROOM[0] = com.killer560.hub.livemap.LiveMapFeature.START_X + 32.0 * roomTile(w.getX());
            WALK_ROOM[1] = com.killer560.hub.livemap.LiveMapFeature.START_Z + 32.0 * roomTile(w.getZ());
            walkRoomKnown = true;
        }
        // Go To Portal When Done: from the Watcher's "You may pass" on, in the room the camp was in (the Watcher may be gone by then)
        if (walkRoomKnown && c.isGoToPortal() && portalScoreWanted() && BloodCampMoveTimer.isCampDone() && isActive() && client.player != null
                && client.level != null && Math.abs(client.player.getX() - WALK_ROOM[0]) <= 16.0 && Math.abs(client.player.getZ() - WALK_ROOM[1]) <= 16.0) {
            wanted = true;
            plan = BloodCampWalk.PORTAL;
        }
        BloodCampWalk.tick(client, wanted, centre, wanted ? WALK_ROOM : null, plan, soonest, landingMiddle());
    }

    /** The middle {x, z} of the room Move Around last walked in; kept so the walk to the portal does not need the Watcher. */
    private static final double[] WALK_ROOM = new double[2];
    private static boolean walkRoomKnown;

    /** Go To Portal When Done can act (cheat, Blood Camp, Aura, Move Around and the switch on): the Score Calculator keeps its estimate for it. */
    public static boolean portalScoreWanted() {
        BloodCampConfig c = BloodCampConfig.getInstance();
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && c.isGoToPortal() && c.isMoveAround() && c.isAuraEnabled() && c.isEnabled();
    }

    /** A trip the Aura and the Trigger Bot still act on: it has a path, its stand is there, and it is not settled. */
    private static boolean liveTrip(ArmorStand stand, BloodMobState data, long now) {
        return data.endVector != null && !stand.isRemoved() && !data.confirmed && !data.gaveUp
                && remainingTicks(data, now) > -RETRY_STALE_TICKS;
    }

    /**
     * Mobs already standing in the Blood Room (the Watcher's room tile) that no live trip accounts for, the Watcher
     * himself excluded. A mob hit by a trip's click but still alive is one of these, so it is finished off.
     */
    /**
     * Best Weapon: swaps to {@link BloodWeapon#bestSlot} when it is not held, never in a tick that already sent a use, click
     * or attack (HotbarSelect.swapWouldFlag, GrimAC PacketOrderE) and never with a screen open; the click that follows in
     * the same tick goes with the new weapon.
     */
    private static void holdBestWeapon(Minecraft client, long now) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !BloodCampConfig.getInstance().isBestWeapon()
                || client.player == null || com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            return;
        }
        int held = client.player.getInventory().getSelectedSlot();
        // His own hotbar change wins for 2 s (testkit 1129-same-bloodbest-swap: it swapped back 203 times while he swapped).
        if (weaponYieldUntil - now > 40) {
            weaponYieldUntil = 0; // a new world restarted the game time
        }
        if (weaponLastHeld >= 0 && held != weaponLastHeld) {
            weaponYieldUntil = now + 40;
        }
        weaponLastHeld = held;
        int best = BloodWeapon.bestSlot(client.player);
        if (now < weaponYieldUntil || best < 0 || best == held || com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
            return;
        }
        com.killer560.hub.util.HotbarSelect.select(client, client.player, best);
        weaponLastHeld = best;
        weaponSwaps++;
        LOGGER.info("[BloodCamp] Best Weapon: slot {} -> {} ({}) tick={}", held, best,
                client.player.getInventory().getItem(best).getHoverName().getString(), now);
    }

    private static long floorSeenAt;
    private static final int FLOOR_KEEP_TICKS = 10;

    private static int weaponSwaps;
    private static int weaponLastHeld = -1;
    private static long weaponYieldUntil;

    public static int weaponSwaps() {
        return weaponSwaps;
    }

    /** Testkit: Best Weapon's score of every hotbar slot. */
    public static double[] weaponScores() {
        Minecraft client = Minecraft.getInstance();
        return client.player == null ? new double[0] : BloodWeapon.scores(client.player);
    }

    private static boolean anyLiveTrip(long now) {
        for (Map.Entry<ArmorStand, BloodMobState> e : bloodMobs.entrySet()) {
            if (liveTrip(e.getKey(), e.getValue(), now)) {
                return true;
            }
        }
        return false;
    }

    private static int silverfishTargets;

    public static int silverfishTargets() {
        return silverfishTargets;
    }

    /** Kill Silverfish: the nearest live silverfish in the Blood room within 12 blocks that he can see, or null. */
    private static Entity silverfish(Minecraft client) {
        Entity watcher = watcherEntityId == null ? null : client.level.getEntity(watcherEntityId);
        if (watcher == null) {
            return null;
        }
        Entity best = null;
        double bd = 144;
        for (net.minecraft.world.entity.monster.Silverfish f : client.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Silverfish.class,
                client.player.getBoundingBox().inflate(12))) {
            double d = f.distanceToSqr(client.player);
            if (d < bd && f.isAlive() && inRoomTile(client, f.position()) && visible(client, f.getBoundingBox())) {
                bd = d;
                best = f;
            }
        }
        if (best != null) {
            silverfishTargets++;
        }
        return best;
    }

    private static List<Entity> floorMobs(Minecraft client, long now) {
        List<Entity> out = new ArrayList<>();
        Entity watcher = watcherEntityId == null ? null : client.level.getEntity(watcherEntityId);
        if (watcher == null) {
            return out;
        }
        double cx = com.killer560.hub.livemap.LiveMapFeature.START_X + 32.0 * roomTile(watcher.getX());
        double cz = com.killer560.hub.livemap.LiveMapFeature.START_Z + 32.0 * roomTile(watcher.getZ());
        AABB room = new AABB(cx - 16, watcher.getY() - 40, cz - 16, cx + 16, watcher.getY() + 40, cz + 16);
        for (Entity mob : client.level.getEntities(client.player, room, BloodCampFeature::isBloodMob)) {
            if (mob.getId() == watcherEntityId) {
                continue;
            }
            boolean onTrip = false;
            for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
                BloodMobState data = entry.getValue();
                if (liveTrip(entry.getKey(), data, now)
                        && mob.position().distanceTo(data.endVector) <= TARGET_SEARCH_RADIUS
                        && !owedElsewhere(mob, data.endVector, now)) {
                    onTrip = true;
                    break;
                }
            }
            if (!onTrip) {
                out.add(mob);
            }
        }
        return out;
    }

    /** The aim point on a floor mob: its upper chest, with a small fixed offset from its id (no two alike). */
    static Vec3 aimPoint(Entity mob, int seed) {
        AABB b = mob.getBoundingBox();
        java.util.Random r = new java.util.Random(seed * 31L + 7L);
        double w = b.getYsize() > TALL_MOB_HEIGHT ? 0.6 : b.getXsize(); // (a giant: a normal mob's width of offset)
        double jx = (r.nextDouble() * 2 - 1) * 0.12;
        double jy = (r.nextDouble() * 2 - 1) * 0.06;
        double jz = (r.nextDouble() * 2 - 1) * 0.12;
        return new Vec3(b.getCenter().x + jx * w, b.minY + aimHeight(b.getYsize(), jy), b.getCenter().z + jz * w);
    }

    /**
     * How far above a mob's feet the Aura aims: its upper chest, but on a giant about the eye height of a normal mob
     * (killer560, 2026-11-29: "for killing the giant dont aim at his head aim about eye height of a normal mob on him";
     * his 11-29 camp aimed 8.5 blocks up a giant, the look tilted 30 degrees up from 13 blocks away).
     */
    static double aimHeight(double mobHeight, double jitter) {
        return mobHeight > TALL_MOB_HEIGHT ? NORMAL_EYE_HEIGHT + jitter * 2 : mobHeight * (AIM_HEIGHT_FRACTION + jitter);
    }

    static final double TALL_MOB_HEIGHT = 3.0;
    static final double NORMAL_EYE_HEIGHT = 1.62;

    /**
     * Whether he can see any of {@code box}: a ray from his eye to its center, its upper part or its top meets no block
     * first (killer560, 2026-10-15: "make sure it doesn't track them through walls").
     */
    static boolean visible(Minecraft client, AABB box) {
        Vec3 eye = client.player.getEyePosition();
        Vec3 c = box.getCenter();
        Vec3[] points = {c, new Vec3(c.x, box.minY + box.getYsize() * 0.75, c.z), new Vec3(c.x, box.maxY - 0.05, c.z)};
        for (Vec3 p : points) {
            if (clearTo(client, eye, p)) {
                return true;
            }
        }
        return false;
    }

    /** No block between {@code from} and {@code to}. */
    private static boolean clearTo(Minecraft client, Vec3 from, Vec3 to) {
        net.minecraft.world.phys.HitResult hit = client.level.clip(new net.minecraft.world.level.ClipContext(from, to,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                client.player));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
                || hit.getLocation().distanceToSqr(from) >= from.distanceToSqr(to) - 1e-6;
    }

    /** How far his body's look runs before it meets a block (at most {@code range}). */
    private static double blockDistance(Minecraft client, Vec3 eye, Vec3 dir, double range) {
        Vec3 end = eye.add(dir.scale(range));
        net.minecraft.world.phys.HitResult hit = client.level.clip(new net.minecraft.world.level.ClipContext(eye, end,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                client.player));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? range : hit.getLocation().distanceTo(eye);
    }

    /** The nearest living, attackable mob his body's look meets within {@code range}, before any block, or null. */
    private static Entity lookTarget(Minecraft client, double range) {
        Vec3 eye = client.player.getEyePosition();
        Vec3 dir = Vec3.directionFromRotation(client.player.getXRot(), client.player.getYRot());
        double limit = Math.min(range, blockDistance(client, eye, dir, range));
        Vec3 end = eye.add(dir.scale(limit));
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity candidate : client.level.getEntities(client.player,
                new AABB(eye, end).inflate(1.0), BloodCampFeature::isAttackableMob)) {
            Vec3 hit = candidate.getBoundingBox().clip(eye, end).orElse(null);
            if (hit == null) {
                continue;
            }
            double d = eye.distanceToSqr(hit);
            if (d < bestD) {
                bestD = d;
                best = candidate;
            }
        }
        return best;
    }

    /** Ticks before a mob is due the explain-why log still looks at it (a trip is 38.8 ticks, the first wave 78.8). */
    private static final double AURA_START_TICKS = 35.0;
    /** The most ticks before its click moment the Aura ever picks a target (a 180 degree turn plus the slowest reaction). */
    static final double AURA_MAX_LEAD_TICKS = 24.0;
    /** Testkit: ticks between the Aura picking its last target from rest and that target's click moment. */
    private static double auraPickedAtRemaining = Double.NaN;

    public static double auraPickedAtRemaining() {
        return auraPickedAtRemaining;
    }

    /**
     * How long before a mob's click moment the Aura has to pick it to be on it in time: its slowest reaction (6 ticks), the
     * longest the human turn to {@code point} can take ({@link BloodCampAim#maxTurnTicks}), and one tick to spare.
     */
    static double auraLeadTicks(Minecraft client, Vec3 point) {
        float[] a = BloodCampAim.angles(client.player.getEyePosition(), point);
        float dy = net.minecraft.util.Mth.wrapDegrees(a[0] - client.player.getYRot());
        float dp = a[1] - client.player.getXRot();
        return Math.min(AURA_MAX_LEAD_TICKS, 6.0 + BloodCampAim.maxTurnTicks(dy, dp) + 1.0);
    }
    private static boolean lastClassOkLogged = true;
    /** The class seen by Mage Only this tick (classHeld = it failed); names the hold reason in {@link #explainTriggerIdle}. */
    private static com.killer560.hub.dungeonclass.DungeonClass heldClass;
    private static boolean classHeld;
    private static boolean lastTriggerUsable;

    public static boolean lastTriggerUsable() {
        return lastTriggerUsable;
    }
    /** A click that did no damage is retried at most this many times per trip. */
    static final int MAX_RETRIES = 4;
    /** Retries (and the Aura) give a mob up this many ticks past its due moment. */
    private static final double RETRY_STALE_TICKS = 40.0;
    /** On top of the round trip, ticks a hit is given to show up (the hurt flash or the death) before it is a miss. */
    private static final int HIT_CONFIRM_TICKS = 4;

    static int hitConfirmTicks(int pingMs) {
        return (int) Math.ceil(pingMs / 50.0) + HIT_CONFIRM_TICKS;
    }

    /** With Never Miss, ticks after a click that showed no hit before it is clicked again (nevermiss2t-1125). */
    private static final int NEVER_MISS_RETRY_MARGIN = 2;

    /**
     * Ticks a click that showed nothing waits before it counts as a miss and is clicked again. Never Miss (killer560,
     * 2026-11-25: "our camp should be 2 ticking on the cant miss setting"): one round trip + 2 ticks, so the retry goes at
     * the weapon's pace; his camps showed a kill 1-2 ticks past the round trip and the old 4-tick margin put every retry
     * after a miss 2 ticks past his weapon's cooldown. Off: {@link #hitConfirmTicks}.
     */
    static int missRetryTicks(int pingMs, boolean neverMiss) {
        return neverMiss ? (int) Math.ceil(pingMs / 50.0) + NEVER_MISS_RETRY_MARGIN : hitConfirmTicks(pingMs);
    }

    /** The one Aura turn controller (per-frame smooth, his mouse wins - see {@link BloodCampAim}). */
    private static final BloodCampAim AIM = new BloodCampAim().humanMove();

    /** The middle of every landing spot predicted in this level: where the next mobs will come out (BloodCampGaze). */
    private static double midX;
    private static double midY;
    private static double midZ;
    private static int midN;
    private static Vec3 middle;
    private static double lastTicksToClick;

    static Vec3 landingMiddle() {
        if (middle == null && midN > 0) {
            middle = new Vec3(midX / midN, midY / midN + AIM_HEIGHT_EMPTY, midZ / midN);
        }
        return middle;
    }

    // ---- Miss Percent (killer560, 2026-11-29: "add in a miss percent where it will hit just slightly early from the mob on
    // purpus and then have to correct and kill it. same as an option for triggerbot where it will intentionally miss
    // early"). On that share of kills one real click goes out early and hits nothing; the kill's own click is not moved.
    //  - Aura: 2-4 ticks (rolled) before the mob may be clicked, a swing that attacks nothing; or, when it may be clicked
    //    already and the look is still turning in, while its line passes 0.15 to 0.15 + missBlocks (0.3-1.0, rolled)
    //    blocks beside the mob - never on it.
    //  - Trigger Bot (Aura off): 2-4 ticks (rolled) before a trip's own click, while his look is in its spawn box and no
    //    mob stands there yet.
    // One roll per kill (HumanClicks.rollMiss), through ActionGate like every click, counted as a between-hits click.
    private static Object missKey;
    /** The mob the current kill's target stood on (or is): the Aura moving onto that same mob is the same kill. */
    private static int missMobId = -1;
    private static boolean missPlanned;
    /** The tick the look went beside a ready mob for its owed early miss (-1: not beside); which side, rolled per kill. */
    private static long missAsideSince = -1;
    private static boolean missLeft;
    private static boolean missSent;
    private static boolean missClickedSince;
    private static double missBlocks;
    private static int missEarly;
    private static int missRolls;
    private static int missPlans;
    private static int missClicks;
    private static int missKills;
    private static boolean missOwed;

    /** Testkit: kills rolled, misses planned, early clicks sent, and kills that followed an early click. */
    public static int[] missStats() {
        return new int[]{missRolls, missPlans, missClicks, missKills};
    }

    public static void resetMissStats() {
        missRolls = 0;
        missPlans = 0;
        missClicks = 0;
        missKills = 0;
        missOwed = false;
        HUMAN.resetMisses();
    }

    /** The Aura's early miss, if one is due this tick: true when its click should go now. */
    private static boolean auraMissDue(Minecraft client, int percent, Object auraKey, Entity mob, Vec3 end, double ticksToClick,
                                       long now) {
        if (auraKey == null) {
            return false;
        }
        if (!auraKey.equals(missKey)) {
            // A trip handing over to the mob that landed on it is the same kill: one roll. So is the Aura moving onto the
            // mob this kill already clicked (hit confirmed by its hurt flash a tick before it dies).
            boolean handover = missKey instanceof Integer && auraKey instanceof String && !missClickedSince
                    || auraKey.equals("mob" + missMobId);
            missKey = auraKey;
            missMobId = mob != null ? mob.getId() : -1;
            if (!handover) {
                missClickedSince = false;
                missSent = false;
                missPlanned = HUMAN.rollMiss(percent);
                missRolls++;
                if (missPlanned) {
                    missPlans++;
                    missBlocks = 0.3 + 0.7 * java.util.concurrent.ThreadLocalRandom.current().nextDouble();
                    missEarly = 2 + java.util.concurrent.ThreadLocalRandom.current().nextInt(3);
                    missLeft = java.util.concurrent.ThreadLocalRandom.current().nextBoolean();
                    LOGGER.info("[BloodCamp] Miss Percent {}: this kill gets an early miss, {} ticks early or up to {} blocks beside it (target {}) tick={}",
                            percent, missEarly, String.format(Locale.ROOT, "%.2f", 0.15 + missBlocks), auraKey, now);
                }
            }
        }
        if (mob != null) {
            missMobId = mob.getId();
        }
        boolean aside = missAsideSince >= 0;
        if (!missPlanned || missSent || !aside && ticksToClick > missEarly || !ALL_CLICKS.isEmpty() && now - ALL_CLICKS.peekLast() < 2) {
            return false;
        }
        if (!aside && ticksToClick > 0.0) {
            return ticksToClick >= 1.5; // early in time: the kill's own click is at least two ticks behind it
        }
        if (!aside && !AIM.inFlight()) {
            return false;
        }
        AABB box = mob != null ? mob.getBoundingBox() : end != null ? aimBox(end) : null;
        if (box == null) {
            return false;
        }
        Vec3 eye = client.player.getEyePosition();
        Vec3 far = eye.add(Vec3.directionFromRotation(client.player.getXRot(), client.player.getYRot()).scale(AIM_RANGE));
        return !box.inflate(0.15).clip(eye, far).isPresent() && !box.inflate(0.15).contains(eye)
                && box.inflate(0.15 + missBlocks).clip(eye, far).isPresent();
    }
    /**
     * Where the look goes while an early miss is still owed and its mob can already be clicked (Never Miss clicks the tick
     * the mob stands there, before the early-in-time window, and a look already on the spot never turns in past it): just
     * beside the mob, half way through the miss band of auraMissDue, so the miss goes as the line passes there and the
     * look then comes back for the kill. Null when there is no such mob; after 10 ticks beside it the miss is dropped.
     */
    private static Vec3 missAside(Minecraft client, Entity mob, long now) {
        if (mob == null) {
            missAsideSince = -1;
            return null;
        }
        if (missAsideSince < 0) {
            missAsideSince = now;
        } else if (now - missAsideSince > 10) {
            missSent = true;
            missAsideSince = -1;
            LOGGER.info("[BloodCamp] Miss Percent: the early miss beside the mob never lined up in 10 ticks, the kill goes on tick={}", now);
            return null;
        }
        AABB box = mob.getBoundingBox();
        Vec3 c = box.getCenter();
        Vec3 eye = client.player.getEyePosition();
        Vec3 side = new Vec3(c.z - eye.z, 0.0, eye.x - c.x).normalize();
        double d = 0.15 + missBlocks / 2.0;
        double off = Math.abs(side.x) * (box.getXsize() / 2.0 + d) + Math.abs(side.z) * (box.getZsize() / 2.0 + d);
        return c.add(side.scale(missLeft ? off : -off));
    }

    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst();
    /** The body's rotation the last movement packet reported (read at END_CLIENT_TICK, after it was sent). */
    private static float reportedYaw = Float.NaN;
    private static float reportedPitch = Float.NaN;
    /** Testkit: retries sent, the last aura aim point, and the room gate's last answer. */
    private static int triggerRetries;
    private static Vec3 lastAuraPoint;
    private static boolean lastInBloodRoom;

    public static int triggerRetries() {
        return triggerRetries;
    }

    public static Vec3 lastAuraPoint() {
        return lastAuraPoint;
    }

    public static boolean lastInBloodRoom() {
        return lastInBloodRoom;
    }

    public static int auraTakeovers() {
        return AIM.takeovers;
    }

    public static float auraMaxTickYaw() {
        return AIM.maxTickYaw;
    }

    public static float auraMaxTickPitch() {
        return AIM.maxTickPitch;
    }

    public static float auraMaxRestingFrameYaw() {
        return AIM.maxRestingFrameYaw;
    }

    public static void resetAuraStats() {
        AIM.maxRestingFrameYaw = 0f;
        AIM.maxTickYaw = 0f;
        AIM.maxTickPitch = 0f;
        AIM.lastReactionTicks = -1;
    }

    public static int auraLastReactionTicks() {
        return AIM.lastReactionTicks;
    }

    public static boolean auraOwnsCamera() {
        return AIM.ownsCamera();
    }

    public static boolean auraTurning() {
        return AIM.isTurning();
    }

    /**
     * Whether he is inside the Blood Room: the room tile the Watcher is in, or a room the map calls BLOOD. The Watcher
     * never leaves the Blood Room, which is always a 1x1 room, so his tile (32 x 32 on the grid {@code LiveMapFeature}
     * uses, centers at -185 + 32n) IS the Blood Room. Without a Watcher there are no blood mobs, so nothing is lost by
     * answering "no".
     * <p>
     * killer560, 2026-10-18: "I just tired blood camp triggerbot and it wasnt working in f1." Until then the map's room
     * type, whenever it had one, decided ALONE - so a Blood Room the map had matched to an ordinary room (the same F1 run
     * that showed his Blood Room "as a random room on the map") read as "not in the Blood Room" while he stood beside
     * the Watcher, and the Trigger Bot and the Aura never acted. The Watcher's tile now settles it whatever the map says.
     */
    static boolean inBloodRoom(Minecraft client) {
        if (client.player == null || client.level == null || watcherEntityId == null) {
            return false;
        }
        String type = testMapRoomType != null ? testMapRoomType : com.killer560.hub.livemap.LiveMapFeature.currentRoomType();
        return bloodRoomVerdict(type, inWatcherTile(client));
    }

    /** Testkit hook: the room type the map reports for where he stands, in place of the live map's; null = the map's. */
    static String testMapRoomType;

    public static void setTestMapRoomType(String type) {
        testMapRoomType = type;
    }

    /** The Blood Room rule as a pure decision (the testkit's logic case drives it): his tile is the Watcher's, or the map
     *  calls the room BLOOD. A map type that is anything else never overrules the Watcher. */
    public static boolean bloodRoomVerdict(String mapRoomType, boolean inWatcherTile) {
        return inWatcherTile || "BLOOD".equals(mapRoomType);
    }

    /** Work Just Outside Blood Room: within {@link BloodCampConfig#OUTSIDE_MARGIN} blocks of the Blood Room's tile (the Watcher's
     *  last spot, or the map's Blood Room, stands in for him while he is out of range). */
    static boolean nearBloodRoom(Minecraft client) {
        Vec3 a = watcherAnchor(client.level);
        if (a == null || client.player == null) {
            return false;
        }
        Vec3 p = client.player.position();
        double reach = 16.0 + BloodCampConfig.OUTSIDE_MARGIN;
        return Math.abs(p.x - (com.killer560.hub.livemap.LiveMapFeature.START_X + 32.0 * roomTile(a.x))) <= reach
                && Math.abs(p.z - (com.killer560.hub.livemap.LiveMapFeature.START_Z + 32.0 * roomTile(a.z))) <= reach
                && Math.abs(p.y - a.y) < 40.0;
    }

    private static boolean inWatcherTile(Minecraft client) {
        Entity watcher = client.level.getEntity(watcherEntityId);
        if (watcher == null) {
            return false;
        }
        Vec3 p = client.player.position();
        Vec3 w = watcher.position();
        return roomTile(p.x) == roomTile(w.x) && roomTile(p.z) == roomTile(w.z) && Math.abs(p.y - w.y) < 40.0;
    }

    /** The room tile index along one axis (rounded to the nearest room center, -185 + 32n). */
    static long roomTile(double coord) {
        return Math.round((coord - com.killer560.hub.livemap.LiveMapFeature.START_X) / 32.0);
    }

    /**
     * Marks a trip done once its mob is hurt or dead - the Aura moves on and no retry is sent. Hurt is the client's own
     * hurt flash ({@code hurtTime}, set by the server's damage event), so a teammate's hit counts too.
     */
    private static void confirmHits(Minecraft client, long now) {
        for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
            BloodMobState data = entry.getValue();
            if (data.endVector == null || data.confirmed) {
                continue;
            }
            if (data.lastAttackedId >= 0) {
                Entity attacked = client.level.getEntity(data.lastAttackedId);
                if (attacked == null || attacked.isRemoved() || !attacked.isAlive()) {
                    data.confirmed = true;
                    LOGGER.info("[BloodCamp] hit confirmed: attacked mob #{} dead or gone, {} ticks after the last click ({}) tick={}",
                            data.lastAttackedId, now - data.lastClickTick, data.brief(), now);
                    continue;
                }
            }
            if (remainingTicks(data, now) > 2.0) {
                continue; // nothing to hit yet
            }
            AABB search = new AABB(data.endVector, data.endVector).inflate(TARGET_SEARCH_RADIUS);
            for (Entity candidate : client.level.getEntities(client.player, search,
                    e -> e instanceof LivingEntity && !(e instanceof ArmorStand)
                            && !(e instanceof Player && e.getUUID().version() == 4) && !isPlayerSummon(e))) {
                LivingEntity living = (LivingEntity) candidate;
                if (living.hurtTime > 0 || !living.isAlive()) {
                    data.confirmed = true;
                    LOGGER.info("[BloodCamp] hit confirmed: {} #{} on the landing spot {} (hurtTime={}) clicks={} sinceClick={} tick={}",
                            candidate.getType().toShortString(), candidate.getId(), living.isAlive() ? "hurt" : "dead",
                            living.hurtTime, data.clicks, data.clicks > 0 ? now - data.lastClickTick : -1L, now);
                    break;
                }
            }
        }
    }

    /** Blood mobs alive now (tagged and not dead), and trips on their way (a path, the mob not landed yet). */
    /** The Watcher is in the client world (the blood room is in entity range). */
    static boolean watcherInView() {
        return watcherEntityId != null;
    }

    static int[] campCounts(Minecraft client) {
        int alive = 0;
        for (Integer id : BLOOD_IDS) {
            Entity e = client.level == null ? null : client.level.getEntity(id);
            if (e != null && e.isAlive() && !e.isRemoved() && !DEAD_IDS.contains(id)) {
                alive++;
            }
        }
        int flying = 0;
        long now = client.level == null ? 0L : client.level.getGameTime();
        for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
            BloodMobState data = entry.getValue();
            if (data.endVector != null && !entry.getKey().isRemoved() && data.mobId < 0
                    && remainingTicks(data, now) > -TAG_WITHIN_TICKS) {
                flying++;
            }
        }
        return new int[]{alive, flying};
    }

    /**
     * Whether {@code mob} belongs to ANOTHER trip than the one whose landing spot is {@code end} (compared by reference):
     * a trip within {@link #TARGET_SEARCH_RADIUS} of it that already took it, or one that has no mob yet and is more due
     * (less time left). Owner's camp 2026-11-03: two skulls landed 0.75 blocks apart; the first one's stand was removed
     * (-1.2 ticks left, its mob just spawned) and the second (4.8 ticks left) took that mob as its own, so the Trigger
     * Bot "clicked at 4.8 ticks" - the kill was right, the attribution and the log said early, and the second trip was
     * left marked clicked. A mob belongs to the trip whose timer ran out first; the other waits for its own.
     */
    private static boolean owedElsewhere(Entity mob, Vec3 end, long now) {
        Claim claimed = CLAIMS.get(mob.getId());
        // By trip, not by a copy of its landing spot: a trip whose stand is still moving builds a fresh endVector with
        // every packet, so a claim that kept the vector it had on tagging the mob read as another trip's a packet later
        // and the mob went to the floor path (testkit 686 B: floor clicks before the trip's own, 2026-11-04).
        if (claimed != null && (claimed.trip().endVector != end || claimed.trip().startedAtTick != claimed.started())) {
            return true; // a trip took it, and that trip may already be finished and dropped from LANDED (or restarted)
        }
        double mine = Double.MAX_VALUE;
        for (BloodMobState s : bloodMobs.values()) {
            if (s.endVector == end) {
                mine = remainingTicks(s, now);
                break;
            }
        }
        if (mine == Double.MAX_VALUE) {
            for (Landed l : LANDED.values()) {
                if (l.data().endVector == end) {
                    mine = remainingTicks(l.data(), now);
                    break;
                }
            }
        }
        for (BloodMobState s : bloodMobs.values()) {
            if (claimedByOther(s, mob, end, mine, now)) {
                return true;
            }
        }
        for (Landed l : LANDED.values()) {
            if (claimedByOther(l.data(), mob, end, mine, now)) {
                return true;
            }
        }
        return false;
    }

    /** The trip that took a mob, and which of that stand's trips it was ({@link BloodMobState#restart} reuses the object). */
    private record Claim(BloodMobState trip, long started) {
    }

    /** Mob id to the trip that took it; a finished trip leaves {@link #LANDED} at once. */
    private static final Map<Integer, Claim> CLAIMS = new HashMap<>();

    private static void noteClaim(BloodMobState data) {
        if (CLAIMS.size() > 256) {
            CLAIMS.clear();
        }
        CLAIMS.put(data.mobId, new Claim(data, data.startedAtTick));
        BloodCampStats.onTripMobLanded(data.mobId, data.firstSpawn);
    }

    private static boolean claimedByOther(BloodMobState s, Entity mob, Vec3 end, double mine, long now) {
        if (s.endVector == null || s.endVector == end || mob.position().distanceTo(s.endVector) > TARGET_SEARCH_RADIUS) {
            return false;
        }
        if (s.mobId >= 0 && BLOOD_IDS.contains(s.mobId)) {
            return s.mobId == mob.getId();
        }
        double theirs = remainingTicks(s, now);
        return theirs > -RETRY_STALE_TICKS && theirs < mine;
    }

    /** The real mob standing on a landing spot (nearest to it), or null when only the stand is there. */
    private static Entity nearestMob(Minecraft client, Vec3 end) {
        AABB search = new AABB(end, end).inflate(TARGET_SEARCH_RADIUS);
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        long now = client.level.getGameTime();
        for (Entity candidate : client.level.getEntities(client.player, search, BloodCampFeature::isBloodMob)) {
            if (owedElsewhere(candidate, end, now)) {
                continue;
            }
            double d = candidate.position().distanceToSqr(end);
            if (d < bestD) {
                bestD = d;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * Where the Aura aims (killer560, 2026-10-15: "Aura is aiming very low it should aim higher"). It used to aim at the
     * predicted landing spot itself - the stand's FEET. Now: the real mob's upper chest ({@link #AIM_HEIGHT_FRACTION} of
     * its height) once it stands there, else {@link #AIM_HEIGHT_EMPTY} above the landing spot, the bottom of the box
     * Blood Camp draws. A small offset rolled per trip keeps two aims from being pixel-identical.
     */
    static Vec3 aimPoint(Minecraft client, BloodMobState data) {
        Entity own = data.mobId >= 0 ? client.level.getEntity(data.mobId) : null;
        Entity mob = own != null && own.isAlive() && !own.isRemoved() ? own : nearestMob(client, data.endVector);
        if (mob != null) {
            AABB b = mob.getBoundingBox();
            double w = b.getXsize();
            double h = b.getYsize();
            // (a giant's box is 3.6 wide: the sideways offset keeps a normal mob's size on it)
            double jw = h > TALL_MOB_HEIGHT ? 0.6 : w;
            return new Vec3(b.getCenter().x + data.aimJitterX * jw, b.minY + aimHeight(h, data.aimJitterY),
                    b.getCenter().z + data.aimJitterZ * jw);
        }
        Vec3 end = data.endVector;
        return new Vec3(end.x + data.aimJitterX, end.y + AIM_HEIGHT_EMPTY + data.aimJitterY * 2, end.z + data.aimJitterZ);
    }

    /** Fraction of a mob's height the Aura aims at (upper chest), and the height above an empty landing spot. */
    static final double AIM_HEIGHT_FRACTION = 0.72;
    static final double AIM_HEIGHT_EMPTY = 1.5;

    /** END_CLIENT_TICK: the movement packet has gone; its rotation is what the server judges the next attack by. */
    private static void endTick() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            reportedYaw = Float.NaN;
            reportedPitch = Float.NaN;
            return;
        }
        reportedYaw = client.player.getYRot();
        reportedPitch = client.player.getXRot();
    }

    /**
     * Countdown sounds (killer560, 2026-10-07: "make the kill timer for blood mobs also make a sound once it starts
     * counting down and as you need to kill"). Legit, both builds. A mob's countdown STARTS the first tick its landing
     * box exists ({@code endVector} set by its first move packet), and it is KILLABLE the tick {@link #killable} says
     * so - your ping exceeds the time left, the same instant the box turns green. Each mob sounds each event once per trip; every mob that
     * reaches an event on the same tick shares ONE sound, and a sound of the same kind is held off for
     * {@link #SOUND_MIN_GAP_TICKS} after the last one, so a wave settling over a couple of ticks is one sound, not a
     * burst. A kill moment that is already stale (Blood Camp switched on mid-countdown) is marked without a sound.
     */
    private static void tickSounds(BloodCampConfig cfg, long nowTick, int pingMs) {
        // The kill timer's own moment (box green) is still recorded - the testkit measures the Trigger Offset from it -
        // but nothing plays here any more: see hitSound.
        for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
            BloodMobState data = entry.getValue();
            if (data.endVector == null || entry.getKey().isRemoved()) {
                continue;
            }
            double remaining = remainingTicks(data, nowTick);
            if (!data.killableSeen && killable(remaining, pingMs)) {
                data.killableSeen = true;
                lastKillableAt = remaining;
                lastKillablePingMs = pingMs;
            }
        }
    }

    /** A trip whose stand moved less than this is a skull shuffling on the wall, not a mob on its way: no sound. */
    private static final double MIN_TRIP_BLOCKS = 2.0;

    /**
     * The Kill Sound, once per mob, on the tick the Trigger Bot is to hit it (killer560, 2026-10-18: "The sound should
     * play only on the tick the trigger bot should hit to kill a mob, not every tick while a mob is on the wall or
     * starting to spawn"). That tick is the first one its countdown is below {@code clickBelow} (the kill timer moved by
     * Trigger Offset, Auto Detect Lag's ping included) while the Kill Popup's kill timer lets attacks through - the same
     * test the Trigger Bot's first click uses, so the two land on one tick. Only a stand that really traveled
     * ({@link #MIN_TRIP_BLOCKS}) counts. The Countdown Start Sound no longer plays at all; it was the sound of a mob
     * starting to spawn. Mobs due on the same tick, or within {@link #SOUND_MIN_GAP_TICKS}, share one sound.
     */
    private static void hitSound(BloodCampConfig cfg, long nowTick, double clickBelow, boolean killTimerOpen) {
        if (!killTimerOpen) {
            return;
        }
        boolean kill = false;
        for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
            BloodMobState data = entry.getValue();
            if (data.killSoundDone || data.endVector == null || entry.getKey().isRemoved()) {
                continue;
            }
            double remaining = remainingTicks(data, nowTick);
            // Measured to where the stand IS: a teleport/position-sync packet moves it without passing through here.
            if (remaining >= clickBelow || data.startVec.distanceTo(entry.getKey().position()) < MIN_TRIP_BLOCKS) {
                continue;
            }
            data.killSoundDone = true;
            kill |= remaining > -RETRY_STALE_TICKS;
        }
        float volume = cfg.getSoundVolume();
        if (kill && cfg.isKillSound() && volume > 0f && nowTick - lastKillSoundTick >= SOUND_MIN_GAP_TICKS) {
            lastKillSoundTick = nowTick;
            killSoundsPlayed++;
            LOGGER.info("[BloodCamp] Kill Sound played: clickBelow={} tick={}", String.format(Locale.ROOT, "%.1f", clickBelow),
                    nowTick);
            KILL_SOUND_TICKS.addLast(nowTick);
            while (KILL_SOUND_TICKS.size() > 32) {
                KILL_SOUND_TICKS.removeFirst();
            }
            com.killer560.hub.dungeonalerts.DungeonAlertsFeature.playSound(
                    com.killer560.hub.dungeonalerts.SecretSound.SoundChoice.byName(cfg.getKillSoundId()).sound(), volume, 1.0f);
        }
    }

    /** Game ticks the last 32 Kill Sounds played on, oldest first (the testkit matches them to the hit ticks). */
    private static final java.util.ArrayDeque<Long> KILL_SOUND_TICKS = new java.util.ArrayDeque<>();

    public static List<Long> killSoundTicks() {
        return new ArrayList<>(KILL_SOUND_TICKS);
    }

    /** Trigger Bot clicks sent / of them attacks, and the last one described (the testkit reads these). */
    public static int triggerClicks() {
        return triggerClicks;
    }

    public static int triggerAttacks() {
        return triggerAttacks;
    }

    public static String lastTrigger() {
        return lastTrigger;
    }

    /** How many Countdown Start / Kill sounds actually played (the testkit reads these; its client is muted). */
    public static int countdownStartSoundsPlayed() {
        return countdownStartSoundsPlayed;
    }

    public static int killSoundsPlayed() {
        return killSoundsPlayed;
    }

    public static double lastKillableAt() {
        return lastKillableAt;
    }

    public static int lastKillablePingMs() {
        return lastKillablePingMs;
    }

    public static double lastTriggerAt() {
        return lastTriggerAt;
    }

    /** Fallback Watcher detection - see the call site for why the equipment packet alone is not enough. */
    private static void scanForWatcher(Minecraft client) {
        if (++watcherScanCounter < WATCHER_SCAN_INTERVAL_TICKS) {
            return;
        }
        watcherScanCounter = 0;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof Zombie zombie)) {
                continue;
            }
            String texture = getSkullTexture(zombie.getItemBySlot(EquipmentSlot.HEAD));
            if (texture != null && WATCHER_SKULL_TEXTURES.contains(texture)) {
                watcherEntityId = zombie.getId();
                LOGGER.info("[BloodCamp] Watcher found by scan: entity #{} at {} tick={}", watcherEntityId,
                        String.format(Locale.ROOT, "%.1f,%.1f,%.1f", zombie.getX(), zombie.getY(), zombie.getZ()),
                        client.level.getGameTime());
                return;
            }
        }
    }

    /** What the Trigger Bot treats as "the right hitbox" - a mob-sized box on the predicted landing spot, reaching up
     *  to the top of the box Blood Camp draws (1.5 to 2.5 above the spot), so aiming at the drawn box counts too. */
    static AABB aimBox(Vec3 end) {
        return new AABB(end.x - 0.5, end.y, end.z - 0.5, end.x + 0.5, end.y + 2.5, end.z + 0.5);
    }

    /**
     * Whether the crosshair ray meets {@code box} within reach.
     * <p>
     * Real bug found and fixed (2026-09-21) - killer560: "For blood camp triggerbot It didn't work." The old check
     * was {@code client.hitResult instanceof EntityHitResult hit && hit.getEntity() == trackedStand}, and this
     * repo already knows why that can never be true: {@code terminalaura.TerminalStands} says it outright - "a
     * marker stand has no pickable hitbox" so Hypixel's stands never appear in {@code Minecraft#hitResult}. The
     * Trigger Bot therefore had no reachable code path to a click at all. Ray-tracing the boxes ourselves is the
     * same fix Terminal Triggerbot already shipped.
     */
    private static boolean aimedAt(Minecraft client, AABB box) {
        Vec3 eyes = client.player.getEyePosition();
        AABB grown = box.inflate(AIM_INFLATE);
        // The BODY's look (getXRot/getYRot, what movement packets carry), never the view: in Freecam Mode the camera is
        // somewhere else. Both the look the last movement packet reported and the one this tick's will carry must hit.
        // And never through a wall (killer560, 2026-10-15): the look must reach the box before it meets a block.
        Vec3 dirNow = Vec3.directionFromRotation(client.player.getXRot(), client.player.getYRot());
        if (!reachesBeforeBlock(client, grown, eyes, dirNow)) {
            return false;
        }
        if (Float.isNaN(reportedYaw)) {
            return true;
        }
        return reachesBeforeBlock(client, grown, eyes, Vec3.directionFromRotation(reportedPitch, reportedYaw));
    }

    /**
     * The Trigger Bot's "is he aimed at it": the general position, not the exact box (killer560, 2026-10-19: "Make sure
     * it isnt super precise with where I have to aim, only in its general position."). {@link #aimedAt} grows the box by
     * only {@link #AIM_INFLATE}, so on a 0.6-wide blood mob ten blocks away his crosshair had to sit inside about 4
     * degrees, on both the look last reported and this tick's, and most of his clicks were never sent. Here a look counts
     * when its ray passes through the box grown by {@link #TRIGGER_AIM_MARGIN} on every side, or points within
     * {@link #TRIGGER_AIM_CONE_DEGREES} of the box's center (which is what matters at range, where half a block is a
     * sliver of a degree). Still never through a wall: some part of the real box must be in sight, and the look's ray must
     * not meet a block before the box. Both looks (reported and this tick's) must count, as in {@link #aimedAt}. Only
     * the decision to click is widened: the entity an attack names is still the one under his real crosshair
     * ({@link #resolveAttackTarget}, {@link #lookTarget}), so no attack packet names a mob his look misses. The Aura keeps
     * {@link #aimedAt}.
     */
    static boolean aimedAtRoughly(Minecraft client, AABB box) {
        Vec3 eyes = client.player.getEyePosition();
        if (!visible(client, box)) {
            return false;
        }
        if (!roughLook(client, box, eyes, Vec3.directionFromRotation(client.player.getXRot(), client.player.getYRot()))) {
            return false;
        }
        if (Float.isNaN(reportedYaw)) {
            return true;
        }
        return roughLook(client, box, eyes, Vec3.directionFromRotation(reportedPitch, reportedYaw));
    }

    /** One look for {@link #aimedAtRoughly}: through the grown box before a block, or inside the cone round its center. */
    private static boolean roughLook(Minecraft client, AABB box, Vec3 eye, Vec3 dir) {
        if (reachesBeforeBlock(client, box.inflate(TRIGGER_AIM_MARGIN), eye, dir)) {
            return true;
        }
        Vec3 toCentre = box.getCenter().subtract(eye);
        double distance = toCentre.length();
        if (distance < 1e-6 || distance > AIM_RANGE) {
            return distance < 1e-6;
        }
        double cos = toCentre.dot(dir) / distance;
        if (cos < Math.cos(Math.toRadians(TRIGGER_AIM_CONE_DEGREES))) {
            return false;
        }
        // The look itself must run out to the mob before meeting a block (no click at a mob round a corner).
        return blockDistance(client, eye, dir, AIM_RANGE) + 1e-6 >= distance - Math.max(box.getXsize(), box.getZsize()) * 0.5;
    }

    /** Whether the ray from {@code eye} along {@code dir} meets {@code box} within AIM_RANGE before any block. */
    private static boolean reachesBeforeBlock(Minecraft client, AABB box, Vec3 eye, Vec3 dir) {
        Vec3 end = eye.add(dir.scale(AIM_RANGE));
        Vec3 hit = box.contains(eye) ? eye : box.clip(eye, end).orElse(null);
        if (hit == null) {
            return false;
        }
        return hit.distanceTo(eye) <= blockDistance(client, eye, dir, AIM_RANGE) + 1e-6;
    }

    /**
     * The entity to actually swing at for a blood mob that is due.
     * <p>
     * The tracked {@link ArmorStand} is what Hypixel moves around, but the thing that takes damage once the mob
     * materializes is a real mob entity at the same spot, and attacking the stand instead is a wasted swing. So
     * the nearest real, non-player living entity the crosshair ray meets near the prediction wins, and the stand
     * is only the fallback - and only when the crosshair is genuinely on the stand's own box, which a marker
     * stand (zero-size box) never satisfies, so that fallback quietly costs nothing when the stand is just a
     * spawn marker but still works on the other reading, where the stand IS the mob.
     *
     * @return the entity to attack within {@code range}, or null (the click is then a swing on air)
     */
    private static Entity resolveAttackTarget(Minecraft client, ArmorStand stand, Vec3 predicted, double range) {
        Vec3 eyes = client.player.getEyePosition();
        Vec3 dir = Vec3.directionFromRotation(client.player.getXRot(), client.player.getYRot());
        // Reach ends at the first block on the way: nothing is attacked through a wall.
        Vec3 end = eyes.add(dir.scale(Math.min(range, blockDistance(client, eyes, dir, range))));
        AABB search = new AABB(predicted, predicted).inflate(TARGET_SEARCH_RADIUS);
        Entity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entity candidate : client.level.getEntities(client.player, search, BloodCampFeature::isBloodMob)) {
            Vec3 hit = candidate.getBoundingBox().inflate(AIM_INFLATE).clip(eyes, end).orElse(null);
            if (hit == null) {
                continue;
            }
            double distance = eyes.distanceToSqr(hit);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        if (best != null) {
            return best;
        }
        return stand.getBoundingBox().inflate(AIM_INFLATE).clip(eyes, end).isPresent() ? stand : null;
    }

    /** A mob to hit: alive, not a stand, and not a real player - but a player-model NPC (Hypixel gives those a version-2
     *  UUID, real players version 4, the same test {@code leapcounter.LeapTracker} uses) is a mob. */
    private static boolean isAttackableMob(Entity entity) {
        return isAttackableMob0(entity);
    }

    /** The entity id, or -1 for an entity never added to a level: 26.3's getId() throws "Tried to access entity ID before
     *  ID assignment" there (testkit 686 asks about an NPC it built). Such an entity is in no dead-id set. */
    private static int idOrNone(Entity entity) {
        try {
            return entity.getId();
        } catch (IllegalStateException noId) {
            return -1;
        }
    }

    private static boolean isAttackableMob0(Entity entity) {
        return entity instanceof LivingEntity && entity.isAlive() && !entity.isRemoved()
                && !DEAD_IDS.contains(idOrNone(entity))
                && !(entity instanceof ArmorStand)
                && !(entity instanceof Player && entity.getUUID().version() == 4)
                && !isPlayerSummon(entity)
                && entity != Minecraft.getInstance().player
                && !excluded(Minecraft.getInstance(), entity);
    }

    /**
     * Never a blood mob, whatever tags it (killer560, 2026-11-01): "Sometimes it is highlighting those silverfish for the
     * esp", "on occasion it can highlight the watcher and the watchful eyes", and "I had a primal fear spawn in the room
     * as blood camp was happening and trigger bot would hit it as well. And the mob esp would highlight it." His
     * 2026-10-29 log has the silverfish: "blood mob tagged by name tag: silverfish #880376" - a blood name tag mapped onto
     * the silverfish one id below it. So: any silverfish, the Watcher (by id, or any zombie in his skull before his id is
     * known), and a Primal Fear ({@link BloodExclusions}). The Trigger Bot, the Aura and Blood Mobs ESP all read
     * {@link #isBloodMob}/{@link #isAttackableMob}, so one rule covers all three.
     */
    static boolean excluded(Minecraft client, Entity e) {
        try {
            return excluded0(client, e);
        } catch (IllegalStateException notInLevel) {
            // An entity with no id yet (never added to a level: testkit 686 asks about one it built) is not in the room.
            return false;
        }
    }

    private static boolean excluded0(Minecraft client, Entity e) {
        if (e instanceof net.minecraft.world.entity.monster.Silverfish) {
            return true;
        }
        if (watcherEntityId != null && e.getId() == watcherEntityId) {
            return true;
        }
        if (e instanceof Zombie z) {
            String tex = getSkullTexture(z.getItemBySlot(EquipmentSlot.HEAD));
            if (tex != null && WATCHER_SKULL_TEXTURES.contains(tex)) {
                return true;
            }
        }
        if (isWatcherCompanion(client, e)) {
            return true;
        }
        return BloodExclusions.isPrimalFear(client, e);
    }

    /** The Watchful Eyes' ids sit just after the Watcher's: ids are handed out in order and they spawn with him. */
    private static final int COMPANION_ID_SPAN = 8;
    /** ...and they came into his client world with him: their client age is his to within this many ticks. */
    private static final int COMPANION_AGE_TICKS = 5;
    private static final Set<Integer> COMPANIONS_LOGGED = new java.util.HashSet<>();

    /**
     * One of the Watcher's two Watchful Eyes (hypixelskyblock.minecraft.wiki "The Watcher": from Floor IV on "the Watcher
     * is next to 2 Watchful Eyes", mob id WATCHER_GUARDIAN_1). Owner's F7 camp, 2026-11-02 ("the Watcher's orbiting eye
     * skull was highlighted as a mob"): the Watcher was zombie #330208 and two more zombies, #330210 and #330212, moved
     * round the room with him ("aimed at zombie #330210 at 17.2 blocks", then 14.8, then 12.5); at tick 1982 #330210
     * passed 1.76 blocks from a trip's landing spot 13 ticks before that trip's mob arrived and was "tagged by trip
     * landing", so Blood Mobs ESP drew it and the trip took it as its mob. The doc-blood-1101 rule (a zombie in one of the
     * Watcher's skulls) did not catch it, so the Eyes do not wear his skull. Caught two ways: a mob named "Watchful Eye"
     * (its own name or its name tag, {@link BloodExclusions}), or a non-player mob whose id is within
     * {@link #COMPANION_ID_SPAN} after the Watcher's and that joined the client world with him.
     */
    static boolean isWatcherCompanion(Minecraft client, Entity e) {
        boolean byName = BloodExclusions.isWatchfulEye(client, e);
        boolean bySpawn = false;
        if (!byName && watcherEntityId != null && !(e instanceof Player) && !(e instanceof ArmorStand)) {
            int d = e.getId() - watcherEntityId;
            if (d > 0 && d <= COMPANION_ID_SPAN) {
                Entity w = client.level == null ? null : client.level.getEntity(watcherEntityId);
                bySpawn = w != null && Math.abs(w.tickCount - e.tickCount) <= COMPANION_AGE_TICKS;
            }
        }
        if ((byName || bySpawn) && COMPANIONS_LOGGED.size() < 64 && COMPANIONS_LOGGED.add(e.getId())) {
            LOGGER.info("[BloodCamp] Watchful Eye, never a blood mob: {} #{} ({})", e.getType().toShortString(), e.getId(),
                    byName ? "by name" : "spawned with the Watcher #" + watcherEntityId);
        }
        return byName || bySpawn;
    }

    /**
     * What players fire into the Blood Room themselves: Spirit Sceptre's bats (a real {@code Bat}, as roomsim's
     * SimSpiritSceptre spawns it) and the Guided Sheep. No blood mob is either. killer560, 2026-10-19: "Blood camp is still
     * missing for triggerbot" with Auto Detect Lag and Never Miss on - his run spammed the Spirit Sceptre through the whole
     * camp, and every bat flying down his look counted as "a plain mob in the line of fire" (lineOfFireClear held the
     * click, silently), a bat dying on a landing spot marked that trip hit (confirmHits), and a bat beside a landing spot
     * could be tagged as the blood mob itself (tagBloodMobs) and become what Never Miss waited to see under his look.
     */
    static boolean isPlayerSummon(Entity entity) {
        return entity instanceof net.minecraft.world.entity.ambient.Bat
                || entity instanceof net.minecraft.world.entity.animal.sheep.Sheep
                // Witherborn's wither (Wither armor: a wither of his own that flies to a nearby enemy and explodes on it).
                // Owner's F7 camp, 2026-11-02: "wither #334736 in the line of fire" held the click on player #334738 for
                // 7 ticks (1768-1775), and "Your Witherborn hit 1 enemy" followed at 17:04:55; his morning run tagged
                // "wither #14739" as a blood mob by the name tag it flew past. No blood mob is a wither, and the boss
                // withers are past isActive() (never in the boss).
                || entity instanceof net.minecraft.world.entity.boss.wither.WitherBoss;
    }

    /** Real countdown formula own real math (see this class's own doc
     *  comment) - real ticks remaining until this specific blood mob has settled and become vulnerable
     *  again. */
    static double remainingTicks(BloodMobState data, long nowTick) {
        // Server ticks since the trip's first packet (util.PerTickServerClock: the server's per-tick pings on Hypixel,
        // client ticks on a server that does not ping every tick). A server stall pauses it as it pauses the mob.
        long timeTook = com.killer560.hub.util.PerTickServerClock.now() - data.startedAtClock;
        return (data.firstSpawn ? 40 : 0) + 38 - timeTook + 0.8;
    }

    /**
     * The Trigger Bot's first click goes on the first tick whose time left is below this. The kill timer (box green,
     * Kill Sound) goes off on the first tick whose time left is below the ping in ticks ({@link #killable}), so with
     * Auto Detect Lag on this is that moment moved by Trigger Offset: offset 0 clicks on the kill timer's own tick,
     * -1 (the default) one tick after it, +2 two ticks before. With Auto Detect Lag off the ping is left out and the
     * offset counts from the countdown's own end. The time left falls by exactly one a tick, so the click lands exactly
     * -offset ticks after the kill timer (testkit 792 and the 1015 blood camp cases measure it).
     */
    static double triggerTargetTicks(BloodCampConfig cfg, Minecraft client) {
        // Positive Trigger Offset is late (2026-11-01): it LOWERS the time left the click waits for.
        return autoLagOffsetTicks(cfg, client) - effectiveTriggerOffsetTicks(cfg);
    }

    /**
     * The Trigger Offset in force: the saved one, or 0 while Never Miss is on (killer560, 2026-11-03: "it shouldn't
     * control it"). The saved value is kept for when Never Miss goes off again.
     */
    static int effectiveTriggerOffsetTicks(BloodCampConfig cfg) {
        return cfg.isNeverMiss() ? 0 : cfg.getTriggerOffsetTicks();
    }

    /**
     * Auto Detect Lag's share: the round trip with any server stall taken out ({@code PingTracker#automationMsLagFree}).
     * killer560, 2026-11-01: "sometimes the triggerbot comes out really late likely due to auto detect lag finding
     * something wrong." His 2026-10-29 15:21:05 log: a 20-tick stall ("stall bridged: gap=20 ticks") put a 1170 ms pong in
     * the ping median, so clickBelow was 24.4 ticks, the click went 9.8 ticks before the mob was due onto an empty spot,
     * and the mob was only taken 15 ticks after it landed, by the next-mob pass. A stall is not ping: the countdown
     * already leaves it out ({@link #remainingTicks}), so the click is timed by the connection's own round trip.
     */
    private static double autoLagOffsetTicks(BloodCampConfig cfg, Minecraft client) {
        if (!cfg.isAutoDetectLag() || client.getConnection() == null || client.player == null) {
            return 0;
        }
        return com.killer560.hub.util.PingTracker.automationMsLagFree() / 50.0;
    }

    // Rendering - real box/line/timer overlay own real render layout

    private static void onWorldRender(LevelRenderContext context) {
        BloodCampConfig cfg = BloodCampConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isShowOverlay() || !isActive()) {
            if (!LAST_FRAME.isEmpty()) {
                LAST_FRAME.clear();
            }
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            return;
        }
        // The look of the Blood Camp helper (killer560, 2026-10-07: "nearly identical to another mod's in look and
        // function - I don't quite like how ours looks"), reimplemented: per mob, a 1x1x1 OUTLINE box (2.5 px, no
        // fill) from 1.5 to 2.5 above the predicted landing spot, magenta, turning green once your ping exceeds the
        // time left; a cyan 2 px line from the stand's INTERPOLATED position + 2 (the skull in the wall, every frame,
        // not the last tick's spot) to the landing spot + 2; and the time left, white with a shadow, 0.05 per pixel
        // (Timer Text Scale 2 x 0.025), centered on the landing spot + 2 and hanging down from it. All of it draws
        // through walls, from the first move packet until the stand is removed. Spawn Line and its width, Timer Text
        // Scale and Show Overlay still switch their part.
        float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        int pingMs = pingMs(client);
        long now = client.level.getGameTime();
        List<double[]> frame = new ArrayList<>();
        for (Map.Entry<ArmorStand, BloodMobState> entry : bloodMobs.entrySet()) {
            BloodMobState data = entry.getValue();
            if (data.endVector == null) {
                continue;
            }
            Vec3 end = data.endVector;
            AABB box = new AABB(end.x - 0.5, end.y + 1.5, end.z - 0.5, end.x + 0.5, end.y + 2.5, end.z + 0.5);
            double remainingTicks = remainingTicks(data, now);
            boolean killable = killable(remainingTicks, pingMs);
            int color = killable ? BOX_COLOR_KILLABLE : BOX_COLOR;
            float[] rgba = WorldRenderUtils.argbToFloats(color);
            WorldRenderUtils.renderOutlineBoxes(context, new AABB[]{box}, rgba, 1, BOX_LINE_WIDTH, true);
            Vec3 lineStart = null;
            Vec3 lineEnd = new Vec3(end.x, end.y + 2.0, end.z);
            if (cfg.isSpawnLine()) {
                lineStart = entry.getKey().getPosition(partial).add(0.0, 2.0, 0.0);
                float[] line = WorldRenderUtils.argbToFloats(LINE_COLOR);
                WorldRenderUtils.renderLine(context, lineStart, lineEnd, line[0], line[1], line[2], 1f,
                        cfg.getSpawnLineWidth(), true);
            }
            String text = timerText(remainingTicks);
            renderTimerText(context, end.x, end.y + 2.0, end.z, text);
            frame.add(new double[]{
                    lineStart == null ? Double.NaN : lineStart.x, lineStart == null ? Double.NaN : lineStart.y,
                    lineStart == null ? Double.NaN : lineStart.z, lineEnd.x, lineEnd.y, lineEnd.z,
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, color, remainingTicks,
                    entry.getKey().getId()});
        }
        LAST_FRAME.clear();
        LAST_FRAME.addAll(frame);
        // The text rows are no longer rebuilt here every frame (a second String.format per mob, for the testkit only):
        // lastFrameText() derives them from these rows, with the same timerText on the same ticks-left value.
    }

    /** The box color (255, 0, 255), and its invert once the mob is due within your ping. */
    static final int BOX_COLOR = 0xFFFF00FF;
    static final int BOX_COLOR_KILLABLE = 0xFF00FF00;
    /** The line color, {@code Color.CYAN}. */
    static final int LINE_COLOR = 0xFF00FFFF;
    /** The {@code renderBoxBounds} default line width. */
    static final float BOX_LINE_WIDTH = 2.5f;

    /** What the last frame drew, one row per mob: line start xyz (NaN with Spawn Line off), line end xyz, box
     *  min xyz, box max xyz, ARGB color, ticks left, stand entity id. For the testkit; rebuilt every frame. */
    private static final List<double[]> LAST_FRAME = new ArrayList<>();

    public static List<double[]> lastFrame() {
        return new ArrayList<>(LAST_FRAME);
    }

    public static List<String> lastFrameText() {
        List<String> out = new ArrayList<>(LAST_FRAME.size());
        for (double[] f : LAST_FRAME) {
            out.add(timerText(f[13]));
        }
        return out;
    }

    /** "Kill now": your ping in ms is more than the time left (the color flip). With no ping known, at zero. */
    static boolean killable(double remainingTicks, int pingMs) {
        return pingMs > remainingTicks * 50.0;
    }

    /** The measured round trip ({@link com.killer560.hub.util.PingTracker#automationMs}: median of the last pongs,
     *  the tab-list value before the first), ms; 0 when not connected. */
    static int pingMs(Minecraft client) {
        if (client.getConnection() == null || client.player == null) {
            return 0;
        }
        return com.killer560.hub.util.PingTracker.automationMs();
    }

    /** The label: the seconds left WITHOUT the +0.8-tick fudge the countdown carries, rounded half-up to one
     *  decimal, no unit ("1.9", "-0.3"). */
    static String timerText(double remainingTicks) {
        double seconds = (remainingTicks - 0.8) / 20.0;
        double rounded = Math.round(seconds * 10.0) / 10.0;
        // Memoized on the rounded value (fps pass 2026-10-19): a String.format per mob per frame, for a label that
        // changes a few times a second. Pure function of `rounded`; small direct-mapped table of immutable entries, so a
        // reader on another thread (the testkit) can only miss, never pair one value with another's text.
        long bits = Double.doubleToRawLongBits(rounded);
        int slot = (int) (bits ^ (bits >>> 32) ^ (bits >>> 47)) & (TIMER_SLOTS - 1);
        TimerText known = TIMER_TEXT[slot];
        if (known != null && known.bits == bits) {
            return known.text;
        }
        String text = String.format(Locale.US, "%.1f", rounded);
        TIMER_TEXT[slot] = new TimerText(bits, text);
        return text;
    }

    private record TimerText(long bits, String text) {
    }

    private static final int TIMER_SLOTS = 64;
    private static final TimerText[] TIMER_TEXT = new TimerText[TIMER_SLOTS];

    /** Testkit: the color the last countdown text was drawn in. */
    private static int lastTimerTextColor;

    public static int lastTimerTextColor() {
        return lastTimerTextColor;
    }

    private static void renderTimerText(LevelRenderContext context, double worldX, double worldY, double worldZ, String text) {
        Minecraft client = Minecraft.getInstance();
        Font font = client.font;
        Vec3 cam = McRender.cameraPos(context);
        // The reference draws at scale 2 x 0.025; Timer Text Scale (default 2.0) is that multiplier.
        float scale = 0.025f * BloodCampConfig.getInstance().getTimerTextScale();

        PoseStack poseStack = context.poseStack();
        poseStack.pushPose();
        poseStack.translate(worldX - cam.x, worldY - cam.y, worldZ - cam.z);
        com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(context));
        // (+s, -s, +s): the 26.1.2 nametag transform - see SimonSaysFeature.renderNumber for why not (-s, -s, s).
        poseStack.scale(scale, -scale, scale);

        float width = McRender.textWidth(font, text);
        // Centered across, hanging DOWN from the anchor (y 0 is the top of the glyphs), with a shadow and no
        // background plate, through walls - renderString draws it.
        // Timer Text Color (killer560, 2026-10-18), white by default as it always was.
        int color = BloodCampConfig.getInstance().getTimerTextColor();
        lastTimerTextColor = color;
        McRender.drawText(context, font, text, -width / 2f, 0f, color, true, poseStack,
                Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);

        poseStack.popPose();
    }
}
