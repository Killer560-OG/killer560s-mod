package com.killer560.hub.gui;

import java.util.Map;

/** Descriptions for controls the 1209-ui-tooltips-all audit found with no hover text. Scoped "tab name/label". */
final class SettingTooltipsAudit {

    private SettingTooltipsAudit() {
    }

    static void register(Map<String, String> d) {
        d.put("crash reports/auto crash reports", "Off by default; skipping the first-launch tour without answering turns it on. ON: if the game crashes, the crash report, the mod version and your other mods and features are sent to killer560's staff, with your Minecraft name and linked Discord unless you turn those off. Taken out first: tokens, keys, your IP and server addresses. OFF: nothing is sent.");
        d.put("croesus/reroll advice", "Over the Reroll button in a dungeon reward chest, shows whether a new chest of this floor and type is worth more than the one on screen, from your own claims. Needs 10 claims of that floor and chest; it only shows text and never clicks.");
        String preset = "Built-in crosshair preset: replaces your crosshair settings with ";
        d.put("custom crosshair/classic", preset + "the default, a white cross with a black outline.");
        d.put("custom crosshair/vanilla", preset + "a copy of Minecraft's own cross: thin, with a center dot, drawn in inverted color against the world.");
        d.put("custom crosshair/green pro", preset + "a short green cross with a one pixel gap and an outline.");
        d.put("custom crosshair/dot", preset + "a small red dot.");
        d.put("custom crosshair/circle dot", preset + "a cyan ring with a dot in the middle.");
        d.put("custom crosshair/t-shape", preset + "a yellow T: a cross with no top arm.");
        d.put("custom crosshair/x", preset + "a cross turned 45 degrees, with a gap in the middle.");
        d.put("custom crosshair/valorant", preset + "a short cyan cross with a gap, a center dot and a dark outline.");
        d.put("custom crosshair/preset name", "A name for your own preset (letters, digits, space, - and _; up to 32 characters). Save Preset or Enter stores the crosshair you have now under it.");
        d.put("dungeons autopilot/learned room costs", "Plans with how long each room really took you to clear, once you have 3 or more clears of it, instead of one guess for every room. Times are kept on this PC.");
        d.put("dungeons autopilot/pick up missed secrets", "Also gets the secrets your route leaves in a room, worked out from the route and your past runs: walks or warps to each one, or digs through to a dropped item with the Dungeon Breaker, when the detour is worth the time. Off by default.");
        d.put("hide armor/hide armor", "Stops drawing the armor pieces you pick on the players you pick. Only changes what you see; nothing is sent.");
        d.put("inventory walk/inventory walk", "Cheat build only. Keeps your movement keys working while your own inventory is open, so you keep walking. Chests and server menus are not walked in. Whole key presses only; sneak is never held.");
        d.put("mod & hud/what's new", "Opens the list of what changed in the latest versions of the mod.");
        String renameColor = "Color of this rename's new name. Opens the color picker; the pick snaps to the nearest of Minecraft's 16 chat colors.";
        d.put("name changer/■", renameColor);
        d.put("player cosmetics/■", renameColor);
        d.put("player cosmetics/ribbon trail", "Opens or closes the Ribbon Trail settings: a ribbon that streams behind you.");
        d.put("player cosmetics/spotify in f5", "Opens or closes the settings for showing your Spotify lyrics and song in third person view.");
        d.put("profiles/new profile", "Saves your current settings as a new profile under the name you type. Enter in the box saves it too.");
        d.put("profiles/saved profiles", "Your saved profiles: Load applies one, Export copies it out, Rename and Delete manage it.");
        d.put("profiles/no saved profiles yet.", "Nothing saved yet. Type a name under New Profile to keep your current settings as a profile.");
        d.put("share to website/share to website", "After each dungeon run, adds the floor, time, boss result, secrets and your own terminal times to your page on the mod's website. Turning it off deletes your page and your board rows.");
        d.put("terminal solver/melody message", "The party chat line Send Melody Progress posts for each row. {done} is the rows finished, {rows} the total and {pct} the percent; leave it empty for the default.");
        if (com.killer560.hub.modules.Modules.installed("abilitycooldown")) for (com.killer560.hub.abilitycooldown.ItemAbility a : com.killer560.hub.abilitycooldown.ItemAbility.values()) {
            d.put("ability cooldowns/" + (a.label() + " (" + a.cooldownSeconds() + "s)").toLowerCase(java.util.Locale.ROOT),
                    "Times " + a.label() + " on the cooldown list; the number is its cooldown in seconds. Off hides just this ability.");
        }
        if (com.killer560.hub.BuildVariant.TESTING) {
            d.put("mark tested", "Testing build only: counts this feature as tested, so it leaves the Untested category.");
            d.put("mark untested", "Testing build only: puts this feature back in the Untested category.");
            d.put("mark bugged", "Testing build only: moves this feature to the Bugged category, so it is fixed and tested again.");
            d.put("unmark bugged", "Testing build only: takes this feature out of Bugged and back to Untested.");
        }
        String[][] rows = {
            {"turn on", "Turns this feature on, the same as its switch at the top. The settings below keep their values."},
            {"beacon ready alert/cooldown timer", "Shows a small countdown of your beacon's remaining cooldown until it is ready again."},
            {"chat mention alert/mention sound", "Plays a ping when someone says your name or one of your extra words in chat."},
            {"door keys/blood circle color", "Color of the pickup circle around a Blood Key. Left click opens the picker, right click resets it."},
            {"door keys/wither circle color", "Color of the pickup circle around a Wither Key. Left click opens the picker, right click resets it."},
            {"door keys/blood tracer color", "Color of the tracer line to a Blood Key. Left click opens the picker, right click resets it."},
            {"door keys/wither tracer color", "Color of the tracer line to a Wither Key. Left click opens the picker, right click resets it."},
            {"door keys/circle height", "Raises or lowers the pickup circle relative to the key, in blocks (-2 to 3)."},
            {"door keys/circle thickness", "How thick the pickup circle's line is drawn (1-10)."},
            {"door keys/reset key colors to default", "Puts the Wither and Blood key colors back to their defaults."},
            {"fast/auto leap/i3 leap keywords", "Words, comma separated, that pick this leap target when a party chat line names the spot."},
            {"fast/auto leap/i4 leap keywords", "Words, comma separated, that pick this leap target when a party chat line names the spot."},
            {"fast/auto leap/s1 to s2 keywords", "Words, comma separated, that pick this leap target when a party chat line names the spot."},
            {"fast/auto leap/s2 to s3 keywords", "Words, comma separated, that pick this leap target when a party chat line names the spot."},
            {"fast/auto leap/s3 to s4 keywords", "Words, comma separated, that pick this leap target when a party chat line names the spot."},
            {"fast/auto leap/s4 to core keywords", "Words, comma separated, that pick this leap target when a party chat line names the spot."},
            {"full block/ignore useless blocks", "Leaves blocks that are never part of a secret or puzzle (such as dummy levers) at their normal shape so Full Block does not widen them."},
            {"hide armor/boots", "Hides the boots layer on the chosen players."},
            {"hide armor/chestplate", "Hides the chestplate layer on the chosen players."},
            {"hide armor/helmet", "Hides the helmet layer on the chosen players."},
            {"hide armor/leggings", "Hides the leggings layer on the chosen players."},
            {"hide armor/hide on", "Whose armor is hidden: Self, Other Players or Everyone."},
            {"hide players/clear", "Hides other players during the dungeon clear, before the boss room (blood rush and blood camp included)."},
            {"hide players/p1 (maxor)", "Hides other players while you are in this boss phase."},
            {"hide players/p2 (storm)", "Hides other players while you are in this boss phase."},
            {"hide players/p3 (goldor)", "Hides other players while you are in this boss phase."},
            {"hide players/p4 (necron)", "Hides other players while you are in this boss phase."},
            {"hide players/p5 (wither king)", "Hides other players while you are in this boss phase."},
            {"hide players/s1", "Hides other players while you are in this Goldor section."},
            {"hide players/s2", "Hides other players while you are in this Goldor section."},
            {"hide players/s3", "Hides other players while you are in this Goldor section."},
            {"hide players/s4", "Hides other players while you are in this Goldor section."},
            {"ice path solver/show silverfish hitbox", "Outlines the silverfish so you can see where it stands while you push it."},
            {"ice path solver/solver hitbox color", "Color of the silverfish outline. Left click opens the picker."},
            {"insta clear warning/party message text", "The party chat line sent when the warning fires. Clear it to get the default line back."},
            {"insta clear warning/sound", "Plays a low note pling when the warning fires."},
            {"inventory sorter/sell/drop listed items before sorting", "Before a sort starts, sells or drops the items on your Auto Sell and Quick Drop lists so they do not take layout slots."},
            {"inventory walk/jump", "Your jump key also works while your inventory is open and Inventory Walk is moving you."},
            {"inventory walk/sprint", "Your sprint key also works while your inventory is open and Inventory Walk is moving you."},
            {"invisibug highlight/box color", "Color of the box drawn around the Invisibug. Left click opens the picker."},
            {"mining events/raffle", "Alerts you when a Raffle event starts in your mining area."},
            {"party commands/officer (oc)", "Lets officer chat messages trigger your enabled party commands, as well as party chat."},
            {"pet wheel/next", "Shows the next page of pets on the wheel."},
            {"pet wheel/previous", "Shows the previous page of pets on the wheel."},
            {"player cosmetics/letter colors", "One swatch per letter of your display name; click a swatch to pick that letter's color."},
            {"player cosmetics/reset name to default", "Clears your custom name, its colors and its animation."},
            {"player cosmetics/reset to defaults", "Puts every held item transform value back to its default."},
            {"player cosmetics/edit", "Held Item Transform: opens the sliders over the game on the side away from your held item, so you can watch it change as you edit."},
            {"player cosmetics/scale", "Size of your first-person held item, 0.1x to 2.0x."},
            {"player cosmetics/color", "Opens the color picker for this name."},
            {"player cosmetics/x offset", "Moves the held item left or right, in blocks (-1 to 1)."},
            {"player cosmetics/y offset", "Moves the held item up or down, in blocks (-1 to 1)."},
            {"player cosmetics/z offset", "Moves the held item toward or away from you, in blocks (-1 to 1)."},
            {"player cosmetics/x rotation", "Tilts the held item around the side-to-side axis, in degrees."},
            {"player cosmetics/y rotation", "Turns the held item around the up-down axis, in degrees."},
            {"player cosmetics/z rotation", "Rolls the held item around the front-to-back axis, in degrees."},
            {"score calculator/bad color", "Color of the score line when it is below the S threshold. Left click opens the picker."},
            {"score calculator/good color", "Color of the score line when it is at or above the S threshold. Left click opens the picker."},
            {"secret aura/no-look lever click (flags grim)", "Clicks a lever without turning toward it. GrimAC can flag this, so it stays off unless you accept that."},
            {"sound effects/apply to all", "Sets every sound effect row to the sound chosen on the left."},
            {"sound effects/set all sounds", "Chooses the sound the Apply To All button gives every row. Left click forward, right click back; it plays a preview."},
            {"sound effects/set all volume", "Sets the volume of every sound effect row at once when you release the slider."},
            {"storage search/x", "Removes this open key bind."},
            {"tick timers/show total", "Shows the total time since Goldor's phase began instead of the 3-second tick countdown."},
            {"video browser/sign in to youtube shorts", "Opens the sign-in page for the chosen site so your account's feed and likes work in the browser."},
        };
        for (String[] r : rows) {
            d.put(r[0], r[1]);
        }
    }
}
