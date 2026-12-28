---
paths:
  - "src/main/java/com/killer560/hub/luck/**"
  - "src/main/java/com/killer560/hub/rngmeter/**"
  - "src/main/java/com/killer560/hub/roomdatabase/**"
---

# Code lessons: tools (split from code-lessons.md, 2026-11-30)

- A Hypixel menu's slot layout is on the wiki's `<Menu>/UI` page, but only in the raw wikitext (the rendered page loses
  row/column positions): `Equipment_Menu/UI` gave "Your Equipment and Stats", necklace/cloak/belt/gloves in slots
  10/19/28/37 and armor in 11/20/29/38 (armorhud-1103). Set item ids are in each set page's raw infobox; some are written
  lowercase (glacite_*, mineral_*, armor_of_yog_*), so match ids case-insensitively.
- hypixelskyblock.minecraft.wiki answers `/w/<Page>?action=raw` with a "Please wait" bot-check page, but
  `index.php?title=<Page>&action=raw` (curl) returns the wikitext, and its slayer/loot tables are structured templates
  (2026-11-01). How Lucky Are You's drop table (`assets/killer560smod/rngtracker/drop-table.json`) is built from that by
  `tools/rng-table/fetch.sh`; rebuild it there, never hand-edit chances. Dungeon chest odds are the `/Loot` and
  `/Master_Mode_Loot` subpages' per-chest averages; Revenant's page has weights only (chance = weight/(token+main)).
- How Lucky Are You's chest bonuses (Treasure accessory, Boss Luck) are facts read about one account's profile: they are kept in the
  per-account `LuckStore` beside the slayer levels, never in `LuckConfig`, whose file rides in mod profiles. An API answer is filed
  only while the account it is about is still signed in. Testkit 1223-logic-luck-accounts.
- How Lucky Are You never counts a dungeon chest itself: chest attempts and drops are derived from the Croesus claim log
  (`CroesusProfitLog.allClaims`, resets ignored), so a new chest-counting hook would double count. Its own record
  (`RecordCatalog.LUCK`, `luck.json`) holds slayer and mob kills, Kuudra / Nucleus / Superpairs claims, drop lines, dye
  pickups, and per profile the slayer levels and slayer RNG Meters it read (luck2-1101). A claim with floor "Unknown" is
  given the one floor its items fit (`LuckStore.inferFloor`), else counted under `chest:Unknown:<chest>` with no odds.
- `tools/rng-table/fetch_mobs.py` gets every page using a wiki template in one request per 50 pages: `api.php?action=query&
  generator=embeddedin&geititle=Template:Mob_Drops_Table&prop=revisions&rvprop=content&rvslots=main` (590 mob and sea
  creature pages, 2026-11-02; api.php has no bot check either). Mob drop odds: Looting x(1+0.15L) first, then Magic Find
  only if the looted chance is under 5% (wiki Looting and Magic Find pages); Looting never applies to slayers or pets.

## Added on origin by workers, merged 2026-12-22 (docs-ready-1222)

- Per-unit loops over an item count flood the log and the client thread (luckflood-1116): `LuckDetector.onGain` ran once per UNIT of an inventory gain, logged INFO each time and scanned a per-unit loss queue (137,600 lines in 22 minutes while mining gold). Keep per-item COUNTS (a `Ledger` of time-stamped batches per name), match a gain by count in O(batches), and log once per item per scan. Any gain/loss diff of stack counts follows this; testkit 1116-luck-bigstack.
- Luck cases and default-off switches (luckfail-1116): 1102-luck-meter and 1102-luck-experiment failed on every origin jar because RNG Meter (`RngMeterConfig.enabled`) and the Experiments profit tracker (`ExperimentsConfig.profitTrackerEnabled`) start OFF since defoff-1104 and the cases never turned them on (no meter read from the menu, no Superpairs claim counted); the mod was right. A testkit case for a feature in the defoff-1104 TABLE sets its switch ON first and restores it after.
