# Co-op dungeon sim (phases 1, 2, 3 and 5, party chat)

Branch `staging-coopsim` (post-2.0 staging: never shipped before 2.0). A second player joins the host's sim world over
LAN (vanilla "Open to LAN"). The host's integrated server stays the only thing that writes the world; a guest's client
only reads and predicts.

## Protocol

Three Fabric play payloads, `killer560smod:` namespace, defined in `roomsim/SimCoop` (protocol `SimCoop.PROTOCOL` = 2 since phase 2;
bump it on any field change, a guest refuses any other number).

- `sim_hello` (S2C) and `sim_state` (S2C), one record `SimCoop.Info`: protocol, mod version, MC version, mode
  (`room` / `floor` / `boss`), floor label, master, boss phase (`BossFight.Phase` name), P3 section, owner name, nonce.
  Strings are capped at 64 characters.
- `sim_hello_ack` (C2S), `SimCoop.Ack`: protocol, mod version, MC version, short commit, variant. The host logs it
  (`[SimCoop] <name> joined with ...`).
- `sim_arrive` (S2C), `SimCoop.Arrive(seq, x, y, z)`: sent by `SimCoop.hold` from every `SimArrival.teleport` of a
  guest. `sim_arrived` (C2S, `seq`) answers it once the guest has the chunks.
- `sim_click` (C2S, empty): a guest's left-click PRESS with the Terminator in hand.

Host side (`SimCoop.serverTick`, every 10 server ticks, only while `SimState.isActive()`, this client's own integrated
server and 2+ players): greets each non-host player whose client registered the channel (`ServerPlayNetworking.canSend`)
once, then sends `sim_state` when mode/floor/master/phase/section changed. The host is `server.isSingleplayerOwner`.
It also keeps the party (host first) that `SimTabList` shows as `Party (n)`; with one player the tab is unchanged.

Nonce: a plain LAN or address join has no ticket (0). A join through the Join page carries the room's key as the hello's
nonce and the relay ticket's nonce in the ack (`SimGuest.Pending`, `ticketMatches`; see Multiplayer below).

## Guest side and gates

`roomsim/SimGuest` registers its two receivers PER CONNECTION in `ClientPlayConnectionEvents.INIT`, and only when the
connection is eligible: no singleplayer server, server data present, address name without `hypixel.net`/`p3sim.net`,
and a remote `InetSocketAddress` that is loopback, site-local, link-local or IPv6 ULA. A global client receiver would put
the channel in the client's `minecraft:register` to every server, Hypixel included. Each payload is checked again on
receipt (protocol, eligibility, a state only after a hello). The testkit's loopback GrimAC server is labeled
`mc.hypixel.net`, so it is refused by name.

On accept: `DungeonState.setRoomSim(true)`, the boss flags follow the phase (`simBossBegins(master)` / `simBossEnds`),
and the ack goes back. On DISCONNECT (netty thread) a flag is set and the render thread's END_CLIENT_TICK drops the state.

`SimState.isGuest(client)` (read-only) is true while that state is held on a remote, non-singleplayer connection. It opens:
`CheatUtils.isOnDungeonServer`, `SecretsFeature.isOnDungeonServer`, `I4SensorsFeature.isOnDungeonServer`, and the client
halves of `SimAbilities.onClientUse` and SimItems' AttackBlockCallback (prediction only: "no local mining", send the held
slot first). It is never read by anything that writes a position, block or entity; `SimState.canAct`/`canOpen` are
unchanged, so every sim ability stays host-only on the client.

## Server fixes for more than one player

- Maxor crystals: carried count and the saved slot 8 are per UUID (`BossFight.carriedForTest(uuid)`); every player's
  slot 8 comes back on stop or Maxor down.
- Devices: the player who pressed the SS button, flipped the Lights lever, used the Arrow Align frame or whose arrow hit
  the Target device is credited (`BossDevices.lastBy`); levers and terminals already passed their player.
- A phase change (`BossSim.buildAndBegin`) keeps every player's inventory, by UUID.
- `SimBuilder.holdPlayer` holds and `SimArrival.teleport`s every player.
- The fight ends only after every player has been out of the boss box for 40 server ticks (`BossSim.leaveCheck`).
- The Blood portal is server-side (`BossPortal.serverTick`): any player in Blood opens it, any player stepping in starts P1.
- A guest's Terminator and Spirit Sceptre fire from that guest (`SimAim.of(sp)`, arrows owned by it, the blast hurts as
  it, its own fire rate). Host behavior is unchanged (guest UUID null).
- Salvation is per shooter (`SimTerminator.ARMED`, hits counted per arrow owner, 3 distinct mobs each). The host's left
  click is still SimClass reading his attack key; a guest's press goes up as `sim_click`, and the server fires
  `SimTerminator.use(.., true, guest)` from the guest's aim: its beam, its damage, its own fire rate, never hitting itself.
- Far teleports of a guest (issue: its own client falls through chunks it does not have yet; nothing on the guest may
  write its position): `SimArrival.teleport` calls `SimCoop.hold`, which sends `sim_arrive`. The guest's
  `SimArrival.clientTick` holds its loading screen until the 3x3 chunks are in (it has no server to put itself back),
  then `sim_arrived`. Until then the HOST's server puts the guest back on the spot (`SimArrival.move`, server-side
  teleport, rotation relative) whenever it is below it and within 2 blocks sideways, at most every 5 ticks; the hold
  ends on the answer, after 340 ticks, or when the guest leaves. A vanilla client (no channel) and sim minibosses are
  skipped.
- Spirit Sceptre: the launch sound, the explosion particles and sound are sent by the server (`sendParticles`,
  `playSound(null, ..)`), so every player sees and hears them; the bats were already server entities.
- `PlayerBlockBreakEvents.BEFORE` never refused anything: Fabric fires it on the server with the ServerPlayer, and the
  old `player != client.player` test was always true. It now refuses every survival player on the sim's server (logged
  `[Sim] vanilla break refused`); creative still breaks.
- Terminals: a second player opening a terminal someone else has open gets `This Terminal is being used by someone
  else!` and nothing opens. Hypixel's real rule was not found in any capture or doc; this line is ours, not a captured one.

## Two-client test assertions (testkit staging-coopsim: CoopSimTests 1109-coop-two / -rules / -p3 / -portal / -fakeguest, hx 1109-coop-hypixel-refused)

Test counters: `SimGuest.acceptedForTest/refusedForTest/guestForTest()` ({arrives, clicks}), `SimCoop.acksForTest`,
`SimCoop.holdsForTest()` ({started, answered, put-backs}), `SimTerminator.salvationArmedForTest(uuid)` and
`salvationsForTest()`, `SimSpiritSceptre.lastBlastViewersForTest()`, `BossFight.carriedForTest(uuid)`, `BossDevices.lastBy`.

1. Handshake: guest accepted 1 hello, host acks +1, `[SimCoop] <guest> joined with` logged; `SimState.isGuest` true on
   the guest only; guest `canAct` stays false.
2. Privacy: on the testkit's GrimAC server (labeled mc.hypixel.net) the guest registers no `killer560smod:sim_*` channel.
3. Tab: both clients' tab shows `Party (2)` and both names (the guest's tab is the host server's sim tab rows;
   `SimCoop.partyNames` is the host's own list, the guest's stays just itself).
4. Boss flags: guest's `DungeonState.isSimBoss` follows the host's phase; drops on leave.
5. Maxor crystals per UUID: a guest walking into a tower crystal carries it (carried count, slot 8, the pickup line
   names it), the host carries none.
6. Device credit: guest presses SS / flips Lights lever / Arrow Align / Target: `lastBy` is the guest.
7. Terminal in use: second opener gets the line and no screen.
8. Leave rule: the fight continues while one player is inside the boss box; ends 40 ticks after both left.
9. Portal: the guest stepping into the Blood portal starts P1.
10. Vanilla break refused for the guest, survival AND creative, like the host: `SimItems.onServerAttack` answers every
   START on the sim's server (the BEFORE guard is the second gate and is never reached by a START).
11. Guest Terminator: arrows owned by the guest, from its eye; guest Spirit Sceptre: blast damage source is the guest.
12. Guest far-teleport hold: after a boss phase teleport the guest's `guestForTest()[0]` rises, `holdsForTest()` started
    and answered rise by one each, the guest never ends below the landing (y within 0.2 when released) and its client
    never wrote its position (no setPos: assert by the put-backs count, server-side only).
13. Sceptre picture for all: a blast with both players within 32 blocks (vanilla's particle range) reports
    `lastBlastViewersForTest() == 2`.
14. Guest Salvation: 3 distinct mobs hit by the guest's arrows arm only the guest (`salvationArmedForTest(guest)` true,
    host false); a guest left click fires it (`salvationsForTest` +1, `guestForTest()[1]` +1) and the beam's damage
    source is the guest; the host's own Salvation is unchanged.

## Multiplayer (phase 2: Create, Join, Session, requests)

The sim menu's **Multiplayer** entry (`SimMenuNav`, its own separator above Back, set apart from the builders) opens
`SimMultiplayerScreen`: tabs Create and Join, and a Session page while hosting or joined (a guest reaches it from the pause
menu's "Sim Session", `SimPauseEntry`).

- **Create** (`SimHost.create`): Room Name (relay cap 32), Password (optional), Max Players 2-5. Starts the F7 boss sim,
  publishes the integrated server on a free port (LAN; guests are authenticated, as in vanilla's Open to LAN), asks the router
  (`SimUpnp`), and lists the room (`SimRooms.create`, relay `/simrooms/*`, metadata only: name, lock, players, max, mode,
  versions and the gateway port the relay probes; never an address). The room is refreshed every 600 server ticks and at once when a
  guest comes or goes (the relay's capacity is players + live tickets); the refresh answer carries new tickets. Close or
  leaving sends a relay delete and removes the port mapping. With guests in, Close Room and the pause menu's quit ask
  first ("N player(s) will be disconnected.").
- **UPnP** (`SimUpnp`): SSDP M-SEARCH, the WANIPConnection/WANPPPConnection control URL, AddPortMapping (TCP, lease 0 = until removed; Close and leaving delete it),
  GetExternalIPAddress. Only the device that answered the search is asked: a description or control URL on another host is
  ignored and no redirect is followed. Every failure says why and what is left: "Your router did not open the port (<reason>): friends on
  your network can still join; others need port forwarding of TCP port N." In a client gametest UPnP is OFF unless
  `-Dkiller560.simcoop.ssdp=host:port` names a gateway (the testkit's `FakeGateway`), so no test ever asks the real router.
- **Join**: the relay list for this MC version (fetched on opening Join, on Refresh, and at most every 30 s while open),
  rows "[Locked] name  -  owner  p/max  mode  vX". A locked room asks for its password. `SimRooms.join` gets a ticket
  (nonce, 120 s), never an address; 403 "Wrong password.", 409 "That room is full.", 404 "That room is gone.", then the
  game goes through the relay proxy (see "Private proxy"), another `protocol` refused before asking. Also join by address
  (host:port) and the LAN list (vanilla `LanServerDetection`). A ticket's address is trusted like a private one by
  `SimGuest.eligible` (the receivers register for that connection only).
- **Admission** (`SimHost.serverTick` / `acked`): in a locked or listed room a guest must name a live ticket for its uuid in
  its `sim_hello_ack` within `ADMIT_TICKS` (240 server ticks), else it is kicked "Join through the Multiplayer menu.". A
  ticket unknown to the host forces a refresh first. Until then (in a locked or listed room) its requests, `/pc`, Terminator
  clicks and class picks are refused (`SimHost.mayAct`). A guest over Max is refused "This room is full." at once. The owner's
  Session page lists guests with Kick ("The owner kicked you.").
- **Ended**: a guest dropped by the owner sees `SimSessionEndedScreen`, "Session ended: the owner left" / "...kicked you" /
  "...closed the room", with Back to Sim Menu.
- **Requests** (`SimRequests`, C2S `sim_request(kind, arg)`): Teleport (to the owner or a room), Speed (100-500), Fly,
  Apply My Loadout, Item. The host's server runs each for the SENDER only and answers "[Sim] ..." in its chat; each kind
  sits behind a saved owner switch (`SimCoopConfig`, `killer560smod-sim-coop.json`, on by default, in `ProfileManager`),
  refused "The owner does not let guests <verb>.". The owner's own requests are refused. Nothing here writes a position on
  the guest's client: a teleport is the server's (`SimArrival.teleport`, held as in phase 1).

Testkit (staging-coopsim, `CoopMultiplayerTests`, relay stub `coop/SimRoomsStub`, `coop/FakeGateway`): 1109-mp-menu (entry
placement, Join list, password, full, protocol, Refresh), 1109-mp-upnp (off, silent, refused, mapped, unmapped), 1109-mp-host
(publish, mapping, listing with the public endpoint, ticketless kick, ticket admit, Max refusal, every request for the sender
only, a switched-off kind refused and saved, Kick, the two warnings, Close deletes listing and mapping), 1109-mp-two (two
clients through `run-coop.sh -s 1109-mp-two`: Join page, wrong then right password, admitted and kept, Session page via the
pause menu, speed honored then refused, Kick -> ended screen -> Back, rejoin, owner leaves -> "Session ended: the owner left").

## Invites (phase 3)

The owner invites friends by name; the receiver joins without the password. Relay side (relay `src/simreach.ts`, routes in
`src/simrooms.ts`, contract in the relay CLAUDE.md "Sim invites"): ONE Durable Object `simreach` holds every receiver's
HIBERNATING WebSocket (`GET /simreach?token=&mc=&protocol=`), tagged with the token's uuid and lower-case name; idle sockets
cost nothing (the mod sends only WebSocket ping frames, which the runtime answers without waking the object). Reach
(`POST /simrooms/reach`, up to 50 names, 6 a minute) and invite (`POST /simrooms/invite`, 10 a minute, 60 an hour, the same
target once per 30 s) go through SimRooms, so only the owner of a live room can ask; an invite key lives 10 minutes with the
room, is bound to the target's uuid, single use, and `POST /simrooms/join {invite}` skips the password with it (capacity
still applies). Offline, OFF, blocked, another MC/protocol and yourself all answer the same 404 "not reachable", so a block
is not revealed. The Presence object is untouched (no player data there, owner's rule).

Mod side:
- `roomsim/SimReach`: the socket while Sim Settings' "Receive Sim Invites" is ON (default ON, `SimCoopConfig.receiveInvites`,
  BoolFields, in ProfileManager through SimCoopConfig). Connects from a client tick every second (never at boot), retries
  after `relay/RelayRetry`'s random waits (at most 10 min) and after two unanswered pings, reconnects on an account switch, closes when OFF and on client stop; the socket is stored in
  `onOpen`, before any message can arrive. It sends the block list (`SimCoopConfig.blocked`, at most 100, saved as
  `blockedInviters`) after connecting and on every change. An invite shows as a chat line with [Join] [Decline] [Block]
  (`/siminvite join|decline|block <n>`) in a world, or a Join / Decline prompt on the title and sim menus; live invites
  (10 kept, dropped at expiry) are also listed at the top of the Join page with Decline and Block. The socket also carries
  the Online Count's question (`where`, answered with the island) and a new safety list (`blocklist`). Join leaves the current
  world, opens the Join page and asks the relay with the invite key (`SimMultiplayerScreen.join(roomId, name, null, key)`),
  then the phase-2 ticket path. Joining while hosting is refused.
- Owner: Session page -> "Invite Players": the relay is asked which of his mirrored /fl friends, Best Friends and mod users
  (at most 50) can take an invite now (on opening and on Refresh, at most once per 30 s); each has an Invite button, and
  "Invite by name" (Enter = Invite) invites anyone with the mod. A room not on the list yet (its listing failed) cannot invite.
- Cost on the Cloudflare free plan (100k Worker and 100k DO requests a day): a receiver is 1 Worker + 1 DO request per
  connect and nothing idle; a reach and an invite are 1 Worker + 2 DO each; the accepted join is 1 + 1.

Testkit 1109-mp-invite (two clients, `run-coop.sh -s 1109-mp-invite -w`, which starts a local wrangler dev relay with the
test secret): guest OFF -> socket closed, OFF survives a reload, the reach list is empty and an invite by name is refused;
ON -> the reach list shows the guest, the row's Invite sends, the guest's title-screen prompt is declined (nothing pending,
no world); a second invite by name with Enter, Join -> in the owner's world as a guest, admitted with its ticket, no password.

## Phase 5: the whole sim in co-op (coopsim-p5)

The OWNER picks what is played (floor, boss stage, Load a Room, Route Practice); every builder landing moves the party:
`SimBuilder.snapPlayerTo(..., party=true)` teleports the host and then every other player to the same spot through
`SimArrival.teleport` (guests are held until their chunks load). Personal teleports (/goto, guest requests) pass
party=false. Route Practice (`SimRoomCycle`) follows the owner's route: only he steps /next and /back, each room's
landing moves everyone.

Click rules that ran only on the host's client (`level.isClientSide() && player == client.player`) take a guest's use
packet on the server side of the same event: `SimCoop.isGuestUse(player, level)` (server side, a non-host real player,
sim active on this integrated server) and then the rule body runs on the host's client thread through
`client.execute(...)`, so it sees the same state the host's own click does. The host's path is unchanged. Done for
doors and keys (`SimDoors`, the guest's own held key is used, the WITHER door line names the opener and goes to the
party), room levers, Creeper Beams (right click, and a guest's left click arrives in `SimItems.onServerAttack` and is
judged from the guest's eye), Tic Tac Toe, Water Board levers, the Quiz chests (and a guest walking in alone is asked;
the lines are broadcast while guests are present). Ice Fill follows whoever stands on its tiles; the bound Teleport
Maze keeps a landing lock per player (`LOCKS`) and moves the player who stepped on the pad. Boulder, the bound Quiz
room and Weirdos were already server-side for any player.

`SimCoop.guestSpots()` (the non-host players' positions, refreshed every server tick, empty in single player) feeds the
per-room rules that read the host's position: entering a room clears it (`SimMobs.markEnteredRoomCleared`), Entrance and
Fairy count once visited (`countGivenRoom`, read every client tick: a warp through the Fairy room stays a tick or two), the tab's visited rooms (`SimTabList.VISITED`), the PUZZLE SOLVED line's
solver name (the player standing in the room) - broadcast to the party in co-op.

Score is the party's (Hypixel's score is): `SimScore` counts secrets and deaths for the team and, per player,
`secretsBy(uuid)` / `deathsBy(uuid)` (cleared with the run). A wither essence is credited to its clicker, a picked-up
item secret to the nearest player. Deaths now count at all (`SimSurvival`, only after the run started): before phase 5
`SimScore.died` was never called, so Skill never lost its 2 points per death, single player included.

The score, clock and party reach a guest through what Hypixel uses: the sim tab (party rows, Time, Secrets Found, Team
Deaths, Crypts, puzzles) and the sidebar are server-sent, and the run's chat lines (Mort, "Starting in", Blood, Watcher)
were already broadcast. No extra payload, so PROTOCOL stays 2.

Mobs: sim mobs are NoAi combat dummies (killer560's spec); nothing targets anyone, host included, and a guest's hit
hurts and kills them like the host's (vanilla `hurtServer`), so kills, room clears and Fel's wake work for everyone.

The dungeon map: a guest's client is not in the sim, so its map features read a Hypixel map item in hotbar slot 9.
`SimCoopMap` paints one from the host's stand-in (`HeldMap`, `SimRoomState`) in Hypixel's format (16 px rooms, 20 px
pitch, corner 5,5; room colors 30/18/66/74/82/62/63, unopened 85 with a 119 center, checks 34/30, failed 18, doors
119/18/30/63/85 as 4x4 in the gap, separators fill it) and sends it to the guests only: map id 1234560, a
`filled_map` put in slot 9 if that slot is empty (never over his own item), one `ClientboundMapItemDataPacket` when the
picture changed or a guest has not had it. Painted every 10 client ticks while guests are present and the run has
started (Hypixel hands the map over at the start). Its calibration assumes the F5-F7 corner; E-F4 floors read 6x6
as well in the sim, but a guest whose floor reads E-F4 would use the corner for that floor.

Class text: each player's tab row reads their own `SimClasses` pick (a guest's arrives in `sim_class`). The Ice Path fish is put back when ANY real player is within 24 blocks of its
cell, read on the server (`SimCoop.playerNear`), not the host's position (1109-coopfloor-ice: host 60 blocks away, guest on the cell, fish
removed, a new one appears). Blaze and Water Board have no guest test (their puzzle code answers any player; only Tic Tac Toe, doors,
essences, room clears, deaths and the Ice Path respawn do).

Tests: testkit `CoopFloorTests` 1109-coopfloor-fake (fake guest on a real F7: map sent and calibratable, a room cleared
by its visit, its essence credited to it, its wither key opens a door, its death counted for it, its Tic Tac Toe move
played, a rebuild lands it beside the host) and 1109-coopfloor-two (`run-coop.sh -s 1109-coopfloor-two`: a rebuild lands
the real guest with the host, its tab shows the party and a moving clock, its own map scanner calibrates from the map
item, it steps into Blood's portal and both reach the boss).

Test lessons (coopsim-p5): a fake guest (testkit GuestPlayer) never acknowledges a teleport, so after any server teleport
(a sim death puts him back in the room) vanilla drops every use packet he sends until GuestPlayer.moveTo clears
awaitingPositionFromClient; a real client acks at once. Sim doors are carved only in loaded chunks and a floor may have no
shut wither door near the party, so the door check makes one (SimDoors.makeWitherDoor) on the door nearest the host.
Two runs in one testkit checkout at once kill each other (the client exits -1): run them one after another.

## Relay tunnel, MC versions and the arena (coopnet-1110)

killer560 2026-11-10: "rooms should never be lan only". A friend behind a router that refuses UPnP got "That room is LAN only".
- **Tunnel**: REMOVED in coopfree-1111 (killer560 2026-11-11: "I don't want it to ever fall back to the relay otherwise they can
  spam use that relay and then everything else in the mod that relies on it won't work"). No game byte goes through the relay;
  `/simtunnel` is 426 since coopproxy-1120; game bytes go through the stateless `/simproxy` Worker (see "Private proxy" below), which no Durable Object carries. The old game tunnel is in git
  history (coopnet-1110, mod `roomsim/SimTunnel.java` before 2026-11-11).
- **Versions**: the list is fetched with `all=1`, each room carries `mc`, rows read `[26.3] ...` or `[26.2 - other version] ...`,
  and pick() refuses another version with "Host is on 26.2 - open 26.2 to join." (no join call). A real cross-version join
  would need protocol translation (ViaVersion-style, both directions, every packet and registry the sim uses), not built.
  Relays without `all=1` (old mods) keep getting their own version only.
- **Arena**: the reskinned F7 arena is his captures, which sat only in his shared store, so a friend hosting built the built-in
  plan ("the very original one"). In co-op the HOST builds the world, so guests see the host's arena. His P1 and P3 captures
  now ship in the jar (`assets/killer560smod/sim-boss/`, ~1 MB) and are always used, with no way to override them (his call,
  2026-11-10); the plan is an ERROR fallback only. Nothing is downloaded and nothing is sent to guests.
- Testkit: 1109-mp-menu (other-version row and blocked Join, every list call has all=1).

## Party chat (coopsim final pass)

`roomsim/SimPartyChat` hooks `ClientSendMessageEvents.ALLOW_COMMAND` for `/pc`, `/pchat`, `/party chat` and `/p chat` while the sim's state is held
(host: `SimState.canAct`; guest: `SimState.isGuest`), and swallows the command. There is ONE path, `SimPartyChat.handle(command)` (simpc-1110): the ALLOW_COMMAND hook calls it for a typed command and
`util/ServerCommands.toServer` for a mod-sent one (which also swallows the other channel commands silently, no "Unknown command"). With one player a
/pc with text shows the local "Party > Name: text" line and a bare /pc "You are not in a party right now.".
With a session, the host's line is handled on his server (`SimPartyChat.say`); a guest's goes up as the C2S payload `sim_pc` (`SimCoop.PartyMsg`,
text capped at 256, registered with the other payloads, so a guest's `/pc` is never sent to the host's server as a command and nothing writes a
position). The host's server broadcasts `Party > Name: message` (blue, dark gray, aqua name, white text; no rank, the sim has none) to every real
player through `SimCoop.broadcast`. Nothing is registered on Hypixel: a guest's receivers exist only on a private non-Hypixel address, and the hook
acts only while the sim's state is held. PROTOCOL stays 2 (a new payload, no changed field). Test: 1109-coopfloor-two (`/pc` both ways in party format,
`SimPartyChat.sentForTest`, no "Unknown or incomplete"); simlights' 1109-boss-lights keeps the alone line; 1110-sim-partychat covers the mod-sent solo path.

## Private proxy, Share My IP opt-in (coopproxy-1120; replaced coopfree-1111's direct/hole punch)

killer560 2026-11-20: "Make the new variant of it that will be essentially free to run and make an option to share your IP in
case that other one goes down but by default have it go through the essentially free option make sure it has a hard cap as
well to never charge me". By default no player ever learns another's address.
- **Relay** (relay `src/simproxy.ts`, PROTOCOL.md "Co-op sim rooms"): a guest's `/simproxy?net=3` WebSocket (headers
  `x-sim-room` + `x-sim-key` = the join ticket, which becomes a 12 h session key on first use so the same key resumes) is
  piped by a plain Worker to `connect(host's address as the relay saw it, host's mapped gateway port)`. Workers bill one
  request per connection and only CPU per message; the relay's hard cap (`COOP_MONTHLY_CPU_MS` 10M est. CPU-ms, a third of
  Workers Paid's 30M) refuses new connections with 503 "co-op relay is full for this month" and ends live ones with 4009.
- **Host** (`roomsim/SimProxy` host gateway): publish opens a ServerSocket on its own port beside the LAN port, `SimUpnp`
  maps THAT port (one-hour leases, NAT-PMP/PCP, as before), and create/refresh send `proxyPort` (the external port) +
  `probeKey` (32 hex, per room). The relay probes it (`K5PROBE1\n` -> `K5KEY <key>\n`); only a probed room is listed, and
  an unprobed host hears once in chat "Friends outside your network cannot reach you: turn on UPnP ... or forward TCP port
  N, or let a friend host. Friends on your network can still join from the LAN list." (re-probed every 4th refresh). A
  guest session (hello `K5G1 <nonce> <sid> <recv>` -> `K5OK <recv>`) is spliced to the LAN port, so vanilla and every
  server-side check see a local connection; at most 16 sessions. A new session needs a ticket nonce the relay handed this
  host, used once (`SimHost.redeem`: an unknown one forces a refresh, at most every 2 s, and waits 6 s); anything else is
  answered `K5NO` and closed. A resume is matched by session id and nonce. At most 32 connections without a session are
  held at once (more are closed unread), each with 8 s in all to send its hello.
- **Guest** (`SimProxy.guest`): a 127.0.0.1 port for vanilla, framed both ways ([type u8][len u16][payload]: 1 DATA, 2 ACK
  u64, 3 CLOSE), unacked bytes kept (8 MB max) and resent from the peer's count after a drop: a dropped relay link (4010 at
  90,000 messages or 2 h, network blip) resumes within 60 s and says "Co-op connection resumed." Refusals map to plain
  text (`SimProxy.text`): 503 full month, 502/409 host unreachable, 426 update the mod, 401/403/404 ticket, 429 busy.
- **Share My IP** (`SimCoopConfig.shareIp`, Sim Settings "Share My IP (direct connection)", default OFF, BoolFields, so it
  survives restarts and profile applies): the host flags the room `shareIp`; only then may a guest whose relay join was
  refused as FULL or RELAY_DOWN see a ConfirmScreen ("This room is a direct connection: the host will be able to see your
  IP address. Join anyway?", `SimMultiplayerScreen.DIRECT_NOTICE`); on yes it asks `/simrooms/join` with `direct: true`
  and connects to `{host, port}` through the same framed stream. Off, the relay answers 403 to a
  direct join and the guest never falls back. Never silent.
- Logs never carry an address: "[SimCoop] join path: Relay|Direct", "[SimProxy] gateway open on port N", "[SimProxy] guest
  session opened|resumed", "[SimProxy] <side> session ended (<why>): N frames out, M in over S s (R / s), K resumes".
- PROTOCOL 3 (the transport changed): an older mod's create/join gets 426 "update the mod to play co-op".
- Testkit: 1120-mp-proxy-two (two clients through a local wrangler dev proxy, bytes counted, no address in logs or room
  list), 1120-mp-proxy-full (cap -> message, no connection), 1120-mp-shareip (off: no fallback; on + full: notice, joins
  only after confirm), 1120-ui-shareip-persist.
