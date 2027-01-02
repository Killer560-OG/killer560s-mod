# Dungeon Sim - quirks and lessons

Everything learned the hard way about `roomsim/`. Split out of the project `CLAUDE.md` on 2026-09-29, and split by
topic on 2026-10-25 when this file passed 3,000 lines. Read the file for the area you are touching:

- [SIM-ROOMS.md](SIM-ROOMS.md): the room library and its captures, bad captures, a room's y band, measuring a room's
  floor, capture rotation (roof marker, vote, secret rotation), `/mage` re-captures.
- [SIM-FLOORS.md](SIM-FLOORS.md): floor generation and layout, the path to blood, pinned rooms, builds and the build
  queue, single-room loads, landings and `/goto`, the Map Designer and its filters, the room cycle, run replays, the
  floor bench.
- [SIM-DOORS.md](SIM-DOORS.md): doorways (one height, the carve, seams, impassable doorways), wither doors in the sim,
  the fill pass, Deuces' doorway.
- [SIM-PUZZLES.md](SIM-PUZZLES.md): the sim's puzzles and what each solver reads; [SIM-AUTOPUZZLES.md](SIM-AUTOPUZZLES.md):
  the puzzle autos in the sim.
- [SIM-SECRETS.md](SIM-SECRETS.md): scoring and room clears, item secrets, bats and chests, the mimic, crypts,
  Superboom, princes, levers, keys.
- [SIM-SERVER.md](SIM-SERVER.md): the sim as Hypixel's server - gates and reach, packets and abilities, trap rooms,
  teleports, weapons, mobs and damage, minibosses, live mobs, world rules, tab list and sidebar, per-tick cost.
- [SIM-BOSS.md](SIM-BOSS.md): the F7/M7 boss in the sim (`bosssim/`) - the room, the phases, P3's stations and
  terminals, the reference recordings and what of it may be used (facts only).
- [SIM-MAP.md](SIM-MAP.md): the live map in the sim, the Interactive Map's executor and its etherwarp planning (path
  search, the warp graph, the quick floor graph, the exact search).

Sim lessons that sit with a feature rather than the sim are in [LESSONS-AUTOCLEAR.md](LESSONS-AUTOCLEAR.md),
[LESSONS-ROUTES.md](LESSONS-ROUTES.md), [LESSONS-AUTOMATION-PUZZLES.md](LESSONS-AUTOMATION-PUZZLES.md) and
[LESSONS-DUNGEONS.md](LESSONS-DUNGEONS.md).

## Rules for the whole package

- The sim takes a Wither Impact only from 2 server ticks after the last accepted one (alpha 12-29: 16 of 16 refused at 1, 51 of 51 taken from 2; a refused one costs nothing). Refused here: no blast, sound, line or shield. The dash still goes: every alpha refusal was cast straight down, so whether Hypixel moves you is unmeasured (it did send no "blocks in the way" line).
- Wither Impact's reach is his box grown 6 blocks each way, not a sphere: his recorded bat kills are up to 8.4 away (6.5 up, 5 across). Auto Clear's planner (`autoclear/WeaponReach`) still plans with a 6 sphere, which is inside it.
- A new sim command or feature adds its line to the guide `/help` opens (`roomsim/SimHelp.pages()`, simhelp-1117): a `Line.cmd` row on the Commands page with every name the command answers to, or a `Line.text` on the page it belongs to. Testkit 1117-sim-help compares the live command dispatcher with the guide and fails on a sim command with no row, so a command added without its line breaks the gate.
- The dungeon sim (`roomsim/`) is the ONE place this mod writes positions, and that is correct there: the
  no-direct-movement rule exists because Hypixel reconstructs your movement and lags you back, and in the sim the
  integrated server is ours. Everything sim-only gates on `SimState.canAct`, which requires a singleplayer world
  AND no connected server. If that gate is ever wrong, those files write positions on Hypixel - treat it as the
  single safety boundary of that package and do not add a second way in.
- **The sim must never act on somebody else's server, and `canAct` alone does not guarantee it.** `canAct`
  needs a singleplayer server to already exist, so it is useless to anything whose job is to CREATE one.
  `SimBuilder.build(code)` had no gate at all and read `getSingleplayerServer() == null` as "no world yet",
  so `/simbuild code <x>` typed on Hypixel called `SimWorld.open` and tried to tear him out into a sim world
  (found 2026-09-29). The check belongs at the one chokepoint every entry into the sim passes through:
  `SimWorld.open` now refuses whenever `getCurrentServer() != null`, via `SimState.canOpen`. Audited at the
  same time: all six sim commands, all eight puzzle resets, and every block write in the package. The other
  writers (`SimSecrets`, `SimBuildQueue`, `RoomPlacer`) take a `ServerLevel` they can only get from a
  singleplayer server, and `SimBreakerState` ticks on `END_SERVER_TICK`, which never fires on a remote
  server - so those are structurally safe rather than gated. Scenario 88 fires every sim command at a real
  dedicated server and fingerprints the arena block for block before and after.
- The sim menu runs from the MAIN MENU, where there is no world yet. Every builder had a `server == null`
  branch that returned silently or opened an empty sim with a "run the command again" message, so nothing the
  menu offered ever built anything (found 2026-09-28: "no room ever loaded"). `SimWorld.open` now takes the
  build as a callback and runs it once the world exists, behind `SimLoadingScreen`. Any new entry point must
  go through that, not call a builder directly.
- The sim's held map (`HeldMap`) opens the room behind the gate as the run starts and the room behind a wither or blood door as
  that door opens, with nobody in them, and draws an unopened room as one tile, as Hypixel does: [SIM-MAP.md](SIM-MAP.md),
  "What the held map shows".
- Scenario setup (2026-11-03, dungeonmap-1103): Predictive Rooms paints unopened rooms on a timer, which made map
  room counts flaky - turn it off in map scenarios. A wither door in an unloaded chunk is not carved: go to the room
  before `makeWitherDoor`. A random floor's first key room can hold only 2 starred mobs: a Blood Rush case builds a
  new floor rather than skipping ahead (the helper shows the first key room on the rush path).

## Crushers

Table `crushers/Crushers` (room-relative boxes, step, period), measured from recordings. Each room starts its cycle at its
own moment (not world time, not player presence), so `crushers/CrusherField` learns the phase from the blocks it sees and
`roomsim/SimCrushers` picks a random start. A mover not yet seen to change counts as clear.

## Blood camp and real mob looks (simblood-1110)

`SimBloodCamp` (Sim Settings "Watcher Blood Camp", default OFF) runs the Watcher's camp on the server tick; `SimMobLooks`
("Real Mob Looks", default OFF, shown with Spawn Starred Mobs) dresses a starred mob in a spawn box as its recorded look.
Positions always come from `BloodRushData.boxes` (the shared table, a static fallback for rooms it lacks; one spot at the middle of each box, brboxes-only-1117); a look only adds
type, gear, skin and yaw, read from the shared store (`RecordCatalog.SIM_MOB_LOOKS`, `sim-mob-looks.json`) by `SimMobLooks.lookIn`. Nothing records new
looks since brboxes-only-1117 (the recorder rode on Learn Spawn Spots); a recorder belongs in the logger mod if wanted again.
MINIBOSS SPOT (sim-minispawn-1121): miniboss (CHAMPION) rooms have no spawn boxes, so their miniboss stood on a random seeded tile. Blood Rush Helper (`trackMobs`, a newly seen Player-type starred mob; once per room, skipped with a real player within 4 blocks) now calls `SimMobLooks.recordMiniboss`: room-relative xyz, yaw and name in the same record (`"miniboss":true`, never a box look: `lookIn` skips it). `SimLiveMobs` puts the room's miniboss on that spot (`SimMobs.placeBoss`, turned with the room) when Real Mob Looks is on; a room with none recorded keeps the old placement. Rooms known at the 1121 start: none (his store held no miniboss).

`SimBloodCamp` follows the camps recorded on Hypixel main (830 logs to 12-31, 438 of them F7; scripts in
killer560s-mod-logs/watcher-remake-1231; medians, in ticks after the greeting unless said):

- Starts 2 ticks after the blood door opens (the sim also starts it for a player who got into Blood another way).
- 8 + floor mobs (Entrance 8, F7/M7 15). Boss bar "The Watcher", mobs left over the total. First wave 4 (F2 5) leaving at
  121 / 161 / 201 / 250 (E 393.., F1 334.., F2 275..), 77-tick flights of 16.1 blocks; later 39 ticks, 11.9 blocks; the
  first later one 166 after the move line, then each 13 to 35 ticks plus the flight apart (more mobs alive, sooner).
- Watcher's feet 3 over the room center block at rest, 1 over a skull's stand and a block in front of it at a case.
  Flies straight at 0.6 blocks a tick, turns 35 degrees a tick. Two Watchful Eyes from Floor IV.
- Lines: greeting per floor (F5, F7, Master III on "Ah, we meet again. As I foresaw..."), the longer E, F1 and F2 openings,
  move line 307 (E 564, F1 520, F2 542, F4 314, F5 302; later when far cases leave him not back yet), a summon line on some departures and a kill line after some
  kills (never within 40 ticks of another), "That will be enough for now." 45 after the last departure in 1 camp in 9, the
  pass line 10 after the last kill.
- Mobs: a random skull head and undead name, weapon and armor at the recorded rates, affixes on F5/F7/M7 (Boomer drops
  TNT, Stealth is invisible, Golden wears gold, Healthy reads more), about 2% giants on F7/M7, tags with the floor's health.
  Unhittable until `BloodCampMoveTimer.fastWatcherMoveTicks(floor)`. Case grid x/z 12 out from the center (one wall pair at
  -4/0/4, the other at +-9), center y + 1.75 / 5.75 / 9.75, turned by the Blood capture's cauldrons.

Standing in for the real thing: the sim has no damage figure for any weapon, so any player's hit kills a blood mob whatever
its tag says; blood mobs are zombies in the skull (Hypixel's are player models).

**Unknown (not recorded, left as it was or guessed):** the boss bar's color and style; the Watchful Eyes' skins and path
(they hold 1.65 beside him, 0.5 up); what the other affixes do (name only) and their rates on F1-F4, F6 and master; F3 and F6
greetings and timing; health on F3, F6, M1, M2, M5, M6 (their tags read 1); which kills and departures get which line;
landings (aimed within 4 blocks of the center); damage the mobs deal.

Testkit 1231-sim-watcher-door / -height / -count, 1121-sim-watcher-real, 1110-sim-reallooks, 1110-sim-bloodcamp,
1110-sim-bloodcamp-off, 1110-sim-switches, 1129-sim-boomer; 1104-bloodrush-known checks the recorder.

## Spirit Leap and InfiniLeap (siminfleap-1116)

`SimLeap` answers a use of `SPIRIT_LEAP` (ENDER_PEARL, RARE) or `INFINITE_SPIRIT_LEAP` ("InfiniLeap™", a SKULL_ITEM with
its own skin, EPIC; api.hypixel.net 2026-11-16) on the sim's server, so a co-op guest leaps through the same code. Facts used:
the wiki's ability text, cooldowns (5 s / 2 s), "one leap used up per teleport" and "1 second of immunity after teleporting,
cancelled upon dealing damage"; from his 26.3 logs the menu title "Spirit Leap" (297 opens with the InfiniLeap), the line
"You have teleported to Name!" (739 times), Hypixel's generic "This ability is on cooldown for Ns." and clicked slots 11-15;
from his logs the teleport's look (the target's, absolute; relative 0/0 within about 1 s of another teleport on 11-04, absolute every time by 11-16: 297 of 297 leaps, norotate-rm-1118).
"Teleport to Player" is the ghost menu, not the InfiniLeap's. Trap rooms refuse leaps (the wiki says so).

**Sim Teammates** (Sim Settings, 0-4, default none; `SimTeammates`): standing FakePlayers named by their class (Healer, Tank, Archer, Berserk, Mage: the four he does not play; picking another Sim Class re-places them under the new names, simleapnames-1118), placed round
him on the next server tick at a run's countdown and when a sim opens, listed in the tab's party after the real players
(`SimCoop.partyNames`), and skipped by every real-player loop (`SimMiniboss.isPlaced`). They never move, take no damage and
are leap targets only.

**Estimated:** head slots (1: 13; 2: 12, 14; 3: 11, 13, 15; 4: 11, 12, 14, 15), the black glass filler, the heads' green
name with no lore, the line's colors (light purple, name aqua), the cooldown line in red, and that the cooldown starts at the
teleport, not at the use. Refine from a real leap menu if a log ever records one.

**Boss leap spots** (simleapspots-1117, killer560 2026-11-17; every spot and look is his, in
killer560s-mod-logs/simleapspots-1117/SPEC.md): `bosssim/BossLeapSpots` maps (phase, P3 section, F7/M7, target class,
leaper class) to a spot, null = a wrong leap. `SimLeap` uses it while `BossFight` is in P1-P5 for every head that is not
a real player, and for real players too unless Co-op Leaps is Player Leaps (`SimMenuPrefs.playerLeaps`, the HOST's
setting decides, the leap runs on his server). Alone the menu is always the four classes he does not play, named by class (`SimClasses.teammate(i)`, the
class on the head's lore), placed or not; an unplaced one is only a head. A wrong leap closes the menu, says
"[Sim] You leaped wrong: Name (Class) has no spot in Stage. Try again!" and takes no leap and no cooldown. The landing is
exact (no clear-spot search) with the spot's absolute look, unless another teleport came within a second (Hypixel's
relative 0/0, as before). The open core (section 5) uses S4's spots. Necron on M7: the two Healer spots in the P5 arena
(y 5-6). Necron on F7 (simleapspots2-1117, owner: "In necron have any leap be to the /tpto necron in f7"): a leap to any
class lands on `BossSpots` "necron" (54.5, 65, 76.5, yaw 180, pitch 0); F7 ends after Necron (no P5). P5: `BossFight.leapDragon`, the first dragon
in this fight's spawn order whose burst showed and that has not appeared (`dragonSpawnAt <= t < +100`), else the latest
burst, else the first to come; the stand height is `BossArena.standY` from the P5 floor up to the spawn point; the look
is kept. **Estimated:** the lore line, and the wrong-leap line (the sim's own, Hypixel has no such thing).

**Terminal types** (Sim Settings, section Terminals, all on; `SimMenuPrefs.termsOff`): `BossTerminals.pick` draws evenly among
the types left on (all on: the same draws as before), the last one on cannot be turned off, and a station whose kept type
was turned off is drawn again at its next open. Only P3 stands open terminals (device practice has none); in co-op the
host's switches count. Termism, where the player picks the type himself, is not the sim and does not read them.

**Only My Class's Terminals** (Sim Settings, default off; `bosssim/SimClassTerms`): `owners(station, ee3Heal)` is the table
(the owner's own; S2 "bottom right" lever = low lever, S2 "top" lever = high lever, S3 "furthest terminal" = T4, S3 Healer
T2 and Berserk T3). Under it, **EE3: Heal** swaps the owners of S2's high lever and terminal 1, and **i3 / i4 Already
Done** take the S3 / S4 device from everyone. Every entry no real player's class owns is done as P3 begins, in all four
sections, with no chat line; a section with nothing left when it opens gets one "(7/7)" teammate line, which the mod's
section trackers need, and its gate opens. While no player has its class, gates 1-3 are blown by a teammate (Mage, Tank,
Archer) 60, 120 and 160 ticks into the section, the medians of 1300+ real sections in the owner's logs; the usual 5 s
after a finished section stays. Devices go through `BossDevices.teammateDone`. A stand is named before it is
spawned: the server sends a stand's later changes only inside simulation distance, so one renamed afterwards reads its old
text from afar.

## Dungeon classes (simclasses-1116)

`SimClasses` holds each player's class and level (his own from `SimMenuPrefs.simClass` / `classLevel`; a co-op guest's
from the `sim_class` payload; Sim Teammates take the classes he does not play, Healer, Tank, Archer, Berserk, Mage). The tab's
party rows read `[100] Name (Mage L)` and the sidebar gets Hypixel's teammate lines `[M] Name 20❤` (green over half, yellow
over a quarter, else red), so PartyTracker, Fast Leap's class targets, Auto Ult and Low Health Alert read the sim as they read
Hypixel. `SimClassAbilities` takes Drop (ultimate) and Drop Stack (ability) on the sim's server (`SimDropActionMixin`, HEAD of
`handlePlayerAction`, server thread only) and never drops the item.

Facts used: the wiki's class pages (Healing Circle 2 s, Wish 120 s heals to full and shields 20% +1% a level, Guided Sheep 30 s,
Thunderstorm 10-block radius for 15 s, Efficient Spells 25%, Throwing Axe 10 s, Ragnarok 60 s for 15 s, Explosive Shot 40 s
less 2 s every 5 levels with a 4-block blast, Rapid Fire 5 arrows a second for 4 s +1 s every 10 levels, Seismic Wave 15 s,
Castle of Stone 150 s for 20 s, 70% reduction; drop is the ultimate, Ctrl+drop the ability) and his 26.3 logs (the lines
"Used Healing Circle!", "Healing Circle is now available!", "Thunderstorm is ready to use! Press DROP to activate it!",
"Your Archer ULTIMATE Rapid Fire is now available!", "This ability is on cooldown for 1s.", "Your Guided Sheep hit N enemies
for N damage.", the three Wish heal lines and no "Used Wish!", "You have selected the Archer Dungeon Class!", "Your Mage stats
are doubled because you are the only player using this class!"; measured cooldowns Explosive Shot ~24 s, Rapid Fire 100 s,
Guided Sheep 9-10 s, Thunderstorm 154 s, Castle of Stone 152-157 s, Seismic Wave 15 s).

**Estimated:** the Mage cut (25% + 1% every other level, that part doubled as the only Mage, at most 75%: fits his 9-10 s
sheep and 154 s storm from a 500 s base), the reminder timing (21 s after GO, then every 30 s while the ultimate waits: his
logs show 21-22 s and then ~30 s), Healing Circle's base radius 3 and 2 s length, the sheep's 0.6 blocks a tick for 3 s and
4-block blast, Thunderstorm striking once a second, Seismic Wave 12 blocks long and 2 wide, Throwing Axe's 20-block reach,
vanilla Resistance III (60%) standing in for Castle of Stone's 70%, the sidebar's health colors, teammates at level 50, and
the "stats are doubled" line at GO. Not simulated: milestones and every damage passive (sim mobs have 1 health and there are
no damage numbers), Healing Aura, Ragnarok's speed and minions, Castle of Stone's aggro, Thunderstorm hit lines (cadence
unknown), ghost abilities, and lore on the leap menu heads. Hypixel shows cooldowns only as these chat lines (nothing on the
wiki says otherwise), so the sim draws no HUD for them.

## Where the old sections went

Code comments cite sections of this file by title. Each old title, and the file that now holds it:

- Unreproduced: "this room is not part of supertall it is its on 1x1": SIM-MAP
- A crypt wall is NOT a solid slab of cracked brick, and decoration is speckled: SIM-SECRETS
- The Terminator's three arrows were hitscan; The Spirit Sceptre fired all along: SIM-SERVER
- A room's y band is per room, not a constant: SIM-ROOMS
- The generated floor's doors are written in plan(), not linkDoors(); isBusy() is not a completion signal: SIM-FLOORS
- Secret rotation: the translation is right, the DATA is what is missing: SIM-ROOMS
- Where a doorway's floor is, and three wrong answers about it: SIM-DOORS
- The single-room load never published its own map, and the build timer lied about it: SIM-FLOORS
- Open: impassable doorways cluster on the rooms whose doorways cannot be MEASURED: SIM-DOORS
- Never iterate the level's entity list while removing from it; Sim mobs are invulnerable to any damage with no
  entity behind it: SIM-SERVER
- FlatTestRoom is one tile and must declare margin 0; Measuring a captured room's floor is harder than it looks:
  SIM-ROOMS
- A doorway can be completely clear and still impossible to cross; Three different bugs were all reporting as "one
  doorway in eight is impassable": SIM-DOORS
- The 2026-09-30 round: SIM-ROOMS (roof marker, shape strings, `SimBuildAudit`), SIM-FLOORS (a flag set before
  `SimWorld.open`)
- Captures that hold another room's blocks: SIM-ROOMS
- Small ones from 2026-09-30: SIM-FLOORS (Load a Room picker), SIM-SERVER (Dungeon Breaker, hitscan weapons),
  SIM-SECRETS (highlighted secrets)
- Ice Path: the whole puzzle was already in the capture; Water Board: the real mechanic; A failed sim puzzle can now
  turn its room red: SIM-PUZZLES
- The sim publishes a Hypixel-shaped tab list: SIM-SERVER
- The map is a fixed square with the floor's grid inside it; The green room's open faces: SIM-MAP
- Every solver was pointing at Hypixel's height; Three Weirdos is three weirdos now; Lower Blaze was looking for its
  floor at Hypixel's height too: SIM-PUZZLES
- Levers that open a way through, and why they are a table; The prince has a second signature; One mimic, and only
  from Floor 5: SIM-SECRETS
- Trap rooms take your abilities; A use PACKET is not an ability in here; Teleporting up had only one fallback, and it
  was downward: SIM-SERVER
- Boulder was three writes of scenery: SIM-PUZZLES
- Where a diagnostic went in instead of a guess: SIM-PUZZLES (Ice Path), SIM-FLOORS (Archway, blood without the fairy)
- Making the fairy a real stop on the way to blood; A single-room load never armed anything; Rooms that want a
  different spawn than their middle: SIM-FLOORS
- Water Board's gates are its back wall: SIM-PUZZLES
- One held shot is twenty clicks: SIM-SERVER
- The one line that broke every solver in the sim; Hypixel heights hardcoded where the sim moves the floor: SIM-PUZZLES
  (the heights table is in SIM-AUTOPUZZLES)
- Auto puzzles: the sim's Terminator was not a shortbow: SIM-AUTOPUZZLES
- Teleport Maze: the start pad; Tic Tac Toe: the marks were painted where the solver never looks; Creeper Beams: a
  correct first shot was painted as a failure; Quiz (corridor, Oruo's cooldowns, walking in starts it); Boulder: a
  boulder is three blocks tall; Blaze: the solver only looks at armor stands; A button has to be allowed to be a
  button: SIM-PUZZLES
- Etherwarp onto the roof, and what the interactive map actually needs: SIM-MAP
- Verified against the captures this round: SIM-ROOMS (and SIM-PUZZLES)
- Ice Fill's path is feet positions, not ice: SIM-PUZZLES
- Smaller ones from the same round: SIM-PUZZLES (Teleport Maze pairs, Tic Tac Toe), SIM-MAP (predicted position),
  SIM-FLOORS (big rooms repeating, `/goto Higher Blaze`), SIM-ROOMS (Balcony and Archway roof markers)
- The 2026-10-04 list: SIM-SERVER (listener SUCCESS, `requires()`, `freezeWorld`, sidebar), SIM-SECRETS (Secret Aura,
  picked-up items), SIM-FLOORS (room variety, Change Room button, routes filter, All Rooms, single-room map code,
  landings), SIM-MAP (L room on the map)
- The 2026-10-04 Map Logger round: damage, the key, crypts, landings and the sidebar: SIM-SERVER (damage, sidebar),
  SIM-SECRETS ("No Wither Key drop", crypt zombies), SIM-FLOORS (`/goto` landings)
- The 2026-10-04 round: traps, the designer's doors, and the map's etherwarp: SIM-FLOORS (every floor has a trap),
  SIM-DOORS (the sim never builds a wither door), SIM-MAP (the map's etherwarp, off by one, path search speed)
- Blank cells, theoretical wither doors, and the path search, round two: SIM-FLOORS (blank cells), SIM-DOORS
  (theoretical wither doors), SIM-MAP (path search, bench)
- The 2026-10-02 puzzle round; the 2026-10-04 auto puzzle round; the 2026-10-04 puzzle rounds (14:12, 18:01): split by
  puzzle across SIM-PUZZLES and SIM-AUTOPUZZLES
- Capture rotation by vote, and how Hypixel does it: SIM-ROOMS
- The sim answers packets, like Hypixel's server: SIM-SERVER
- The path to blood is laid first: SIM-FLOORS
- Auto Ice Path never shoved, and Auto Boulder had no chest: SIM-AUTOPUZZLES
- The map's etherwarp plans the whole floor at once, by warps: SIM-MAP
- The map's executor checks its landings; Tic Tac Toe, and the Teleport Maze's one loop: SIM-MAP
- The floor bench was not building the game's floors: SIM-FLOORS
- Ice Path, Blaze and Creeper Beams played to the end by their autos; 93-solve round B; Auto Teleport Maze and Auto
  Boulder under the autopilot: SIM-AUTOPUZZLES and SIM-PUZZLES
- The map's etherwarp: block changes, cheaper aims, a denser graph: SIM-MAP
- Ice Fill is judged on the server, every landing; Ice Fill: a broken section is waited out and re-entered: SIM-PUZZLES
  and SIM-AUTOPUZZLES
- A click during the first warm-up: the quick floor graph: SIM-MAP
- Exact floors, and Generate keeps his room: SIM-FLOORS
- Water Board: whole color layers, and the reward chest: SIM-PUZZLES
- The Map Designer's room filters; One Filters panel, and /next only in All Rooms: SIM-FLOORS
- Room clears, star tags and blast radii: SIM-SECRETS
- A single-room rebuild kept the last run's Dungeon Breaker regrows; A new floor carried the last session's starred
  mobs: SIM-FLOORS
- Fewest warps, proved: the exact search: SIM-MAP
- The 2026-10-09 list: pickup range, one boom for every crypt, bats, the prince and four lever doors: SIM-SECRETS
- The seam between rooms was a way out of the map: SIM-DOORS
- Superboom: a real radius, and whole groups: SIM-SECRETS
- Water stands still outside the Water Board: SIM-SERVER
- Two placed levers and Hypixel's Redstone Key: SIM-SECRETS
- Every floor fills its real rectangle; the designer's Load list: SIM-FLOORS
- Deuces' doorway (cold braziers; again; third look; recreated exactly): SIM-DOORS
- Doorways are at one height, and the openings above it are not doors: SIM-DOORS
- /mage: re-capturing one room from a real dungeon: SIM-ROOMS
- 1446 after the re-capture; One-door rooms got a second door through the fill's carve: SIM-DOORS
- Boulder is done when its chest is opened: SIM-PUZZLES
- /reset: a solo room loaded again, and what had to be pinned: SIM-FLOORS
- A room's last secret, got as he leaves, never reached the map: SIM-SECRETS
- Supertall's prince, and the obsidian tomb; Room levers, room by room: SIM-SECRETS
- Moved from CLAUDE.md (2026-10-15): split by topic across every SIM-* file
- Sarcophagus' prince, one Redstone Key, chests that appear like bats; The key takes the room's redstone batch; King
  Midas: the altar is the crypt: SIM-SECRETS
- Live mobs and the trap room counted cleared: SIM-SERVER
- Key rooms: SIM-SECRETS (the sim side; the Auto Clear side is in LESSONS-AUTOMATION.md)

## The Room Recorder was removed (2026-10-04)

killer560: "Remove [the Room Recorder] entirely but remember the code in case we ever need it again." The
recorder (the dev-only F7 loop and `/killer560 roomrecorder` that captured rooms off Hypixel and the reference into
`config/.../killer560smod-rooms`) is gone from the source tree. The sim still loads the shipped captures
(`assets/killer560smod/rooms`) and any local ones already on disk; `RoomLibrary` is read-only now. The code
lives at git tag **`room-recorder-last`** (commit 6d4e09f); restore with
`git checkout room-recorder-last -- <paths>`.

Removed files: `roomsim/RoomRecorderFeature`, `RoomRecorderConfig`, `RoomEntryWalk`,
`DungeonInstanceCooldown`, `MissingRoomsHud`, `MissingRoomsConfig`, `SimMeasure` (wither door measuring, only
called from the recorder's scan), `RoomLibraryScreen`, and `gui/tab/RoomRecorderTab`. Also removed: the
capture / rescan / save half of `RoomLibrary` (`capture`, `captureBox`, `captureAt`, `resolveFootprint`,
mob capture, `recordMobSpawn`, `resetForRescan`, `resetAllBroken`, the pending-rescan file, `saveAll`,
`saveDirty`, `toJson`, `floorProgress`, `completeCount`, `expectedCount`, `incomplete`, `Room.cutOff`),
`RoomDatabase.allEntries`, `RunSummaryFeature.puzzleCount()`, `ActionGate.Actor.ROOM_RECORDER_MENU`, the
New-tab entry, both HUD/feature registrations, and its FEATURES.md entry. Restoring it means putting those
`RoomLibrary` methods back as well.

Lessons that only concerned the recorder, kept here in brief:
- `captureAt` replaced a room whose footprint changed with an empty one, and `DungeonLayout`'s grouping on an
  the reference line preset merged runs of rooms (up to 11x1), so one scan wrecked 43 good captures. Footprint must
  come from the room database's shape, and a mismatch must REFUSE, not clamp - clamping kept the wrong anchor.
- `Level.isLoaded(pos)` is false for any y outside the build height. Hypixel's dungeon world starts at y 0, so a
  load check asked at -64 captured nothing on Hypixel from 2026-09-29 to 2026-10-04. Clamp the y first.
- Capture skips seen columns, so a complete room is never re-read without explicitly emptying it (the old
  `rescan`), and the shipped copy must not win over a room being rescanned.

## World export (removed 2026-11-05)

`/k560worldexport`, `/killer560 record <name>` / `stop record`, the `worldexport/` package (CaptureGuide, EntityRecorder),
`compat/McChunkExport` and the Chunk Cache's forced mode were cheat-dev-only island capture tools; they were removed
(cmdtrim-1105, killer560: "you can now remove the record stuff"), and testkit 1101-cmdclean-gone keeps them out. To bring
them back, restore from commit 45d991134. The captures he already took stay on disk, PRIVATE (Hypixel's builds are their
property: never in a jar, a commit or an upload): `<game dir>/killer560-world-captures/` and
`C:\Users\Hunter\killer560s-mod-logs\world-captures\` (both folder names stay in `.gitignore`).

Using a capture in the testkit still works: `TestServer.seedWorldFrom(<export folder>, {x,y,z})` (the folder holds
`level.dat`, `data/`, `dimensions/`; FairyHubTests seeds the cropped hub this way). A capture is only loadable by the
Minecraft version that wrote it (26.3 and 26.2 world formats differ). A loaded capture has no light, so grass dies to
dirt on random ticks (`gamerule random_tick_speed 0` first).
