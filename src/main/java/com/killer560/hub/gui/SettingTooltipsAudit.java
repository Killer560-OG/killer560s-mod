package com.killer560.hub.gui;

import java.util.Map;

/** Descriptions for controls the 1209-ui-tooltips-all audit found with no hover text. Scoped "tab name/label". */
final class SettingTooltipsAudit {

    private SettingTooltipsAudit() {
    }

    static void register(Map<String, String> d) {
        d.put("2x powder alert/2x powder alert", "Shows a title when a 2x Powder event starts while you are on a mining island. Display only.");
        d.put("armor hud/armor hud", "A movable HUD with the four armor pieces you wear, drawn as item icons. Move it in the HUD editor.");
        d.put("armor hud/layout", "Vertical stacks the icons in a column, Horizontal puts them in a row. Left click goes forward, right click back.");
        d.put("auction house//ah override", "Makes /ah open this browser instead of Hypixel's menu; the Hypixel AH button still opens Hypixel's.");
        d.put("carry tracker/add player", "Starts counting runs for the player named in the box, using the Default Runs below. Enter in the box does the same.");
        d.put("carry tracker/player name", "The Minecraft name of the player you are carrying, up to 16 characters. Press Add Player or Enter to add them.");
        d.put("chest loot compact/chest loot compact", "In the Crystal Hollows, replaces the long chat block a treasure chest prints with one short line of what it gave; Show picks which items it lists.");
        d.put("crash reports/auto crash reports", "ON: if the game crashes, the crash report, the mod version and your other mods and features are sent to the mod's developers. Never tokens, keys, your IP or server addresses. OFF: nothing is sent.");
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
        d.put("dungeon queue/party finder style preview", "A preview of how a party member line looks in Party Finder tooltips with the style chosen above.");
        d.put("dungeons autopilot/learned room costs", "Plans with how long each room really took you to clear, once you have 3 or more clears of it, instead of one guess for every room. Times are kept on this PC.");
        d.put("dungeons autopilot/party inner loop", "Shares what the pilot is doing with party members who have this on and plans around theirs: a door or room another member owns is left to them.");
        d.put("dungeons autopilot/predict doors", "When nothing is left to clear and 300 is not reached, goes to a door the rooms seen so far prove exists but whose chunk never loaded. Once per door per run; a wrong guess costs one trip.");
        d.put("hide armor/hide armor", "Stops drawing the armor pieces you pick on the players you pick. Only changes what you see; nothing is sent.");
        d.put("inventory equipment/inventory equipment", "Shows your four equipment pieces (necklace, cloak, belt, gloves or bracelet) in a column left of your inventory. Click it to run /stats. Open /equipment once to load them.");
        d.put("inventory walk/inventory walk", "Cheat build only. Keeps your movement keys working while a menu is open, so you keep walking in your inventory or a chest. Whole key presses only; sneak is never held.");
        d.put("invisibug highlight/invisibug highlight", "On Galatea, boxes the Invisibugs the server marks only with particles, tracks their circles and remembers the spots where they spawn. Display only.");
        d.put("leap counter/alert text", "The title shown when everyone has leaped. & color codes work. Enter or Set saves it; empty shows no title.");
        d.put("lockpick helper/lockpick helper", "In the Crystal Hollows, boxes where to click a treasure chest's lock and marks the chest face you are on.");
        d.put("mod & hud/what's new", "Opens the list of what changed in the latest versions of the mod.");
        d.put("player cosmetics/ribbon trail", "Opens or closes the Ribbon Trail settings: a ribbon that streams behind you.");
        d.put("player cosmetics/spotify in f5", "Opens or closes the settings for showing your Spotify lyrics and song in third person view.");
        d.put("profiles/new profile", "Saves your current settings as a new profile under the name you type. Enter in the box saves it too.");
        d.put("profiles/saved profiles", "Your saved profiles: Load applies one, Export copies it out, Rename and Delete manage it.");
        d.put("profiles/no saved profiles yet.", "Nothing saved yet. Type a name under New Profile to keep your current settings as a profile.");
        d.put("puzzle hud/hide in boss", "Hides the Puzzle HUD while you are in a boss fight.");
        d.put("share to website/share to website", "After each dungeon run, adds the floor, time, boss result, secrets and your own terminal times to your page on the mod's website. Turning it off deletes your page and your board rows.");
        d.put("watcher helper/predict end camp time", "Estimates when the Watcher's mobs will all be dead from the kills so far and how fast you kill, with a range that narrows as kills arrive.");
        d.put("wrong armor alert/wrong armor alert", "While you mine, shows a movable \"Wrong Armor!\" line if any worn slot (an empty one counts) is not a piece of a mining armor set. Mixing pieces of two mining sets is fine.");
        if (com.killer560.hub.modules.Modules.installed("abilitycooldown")) for (com.killer560.hub.abilitycooldown.ItemAbility a : com.killer560.hub.abilitycooldown.ItemAbility.values()) {
            d.put("ability cooldowns/" + (a.label() + " (" + a.cooldownSeconds() + "s)").toLowerCase(java.util.Locale.ROOT),
                    "Times " + a.label() + " on the cooldown list; the number is its cooldown in seconds. Off hides just this ability.");
        }
        String[][] rows = {
            {"bazaar advisor/change the answers with /bzflip", "Run /bzflip to redo the setup questions; this line only shows your current answers."},
            {"bazaar flipper//bzscan - price the market now, no clicks", "Run /bzscan to price the whole Bazaar right now from the live prices, without opening any menu or clicking."},
            {"bazaar flipper/needs a booster cookie (remote /bz, selling from /trades).", "Remote Bazaar (/bz from anywhere) and selling from /trades only work while a booster cookie is active."},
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
            {"insta clear warning/party message text", "The party chat line sent when the warning fires. Press Enter to save; empty sends nothing."},
            {"inventory sorter/sell/drop listed items before sorting", "Before a sort starts, sells or drops the items on your Auto Sell and Quick Drop lists so they do not take layout slots."},
            {"inventory walk/jump", "Holds the jump key for you while a menu is open and Inventory Walk is moving you."},
            {"inventory walk/sprint", "Holds sprint for you while a menu is open and Inventory Walk is moving you."},
            {"invisibug highlight/box color", "Color of the box drawn around the Invisibug. Left click opens the picker."},
            {"mining events/raffle", "Alerts you when a Raffle event starts in your mining area."},
            {"party commands/officer (oc)", "Lets officer chat messages trigger your enabled party commands, as well as party chat."},
            {"pet wheel/next", "Shows the next page of pets on the wheel."},
            {"pet wheel/previous", "Shows the previous page of pets on the wheel."},
            {"player cosmetics/letter colors", "One swatch per letter of your display name; click a swatch to pick that letter's color."},
            {"player cosmetics/reset name to default", "Clears your custom name, its colors and its animation."},
            {"player cosmetics/reset to defaults", "Puts every held item transform value back to its default."},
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
