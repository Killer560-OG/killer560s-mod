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
- How Lucky Are You never counts a dungeon chest itself: chest attempts and drops are derived from the Croesus claim log
  (`CroesusProfitLog.allClaims`, resets ignored), so a new chest-counting hook would double count. Its own record
  (`RecordCatalog.LUCK`, `luck.json`) holds slayer and mob kills, Kuudra / Nucleus / Superpairs claims, drop lines, dye
  pickups, and per profile the slayer levels and slayer RNG Meters it read (luck2-1101). A claim with floor "Unknown" is
  given the one floor its items fit (`LuckStore.inferFloor`), else counted under `chest:Unknown:<chest>` with no odds.
- `tools/rng-table/fetch_mobs.py` gets every page using a wiki template in one request per 50 pages: `api.php?action=query&
  generator=embeddedin&geititle=Template:Mob_Drops_Table&prop=revisions&rvprop=content&rvslots=main` (590 mob and sea
  creature pages, 2026-11-02; api.php has no bot check either). Mob drop odds: Looting x(1+0.15L) first, then Magic Find
  only if the looted chance is under 5% (wiki Looting and Magic Find pages); Looting never applies to slayers or pets.
