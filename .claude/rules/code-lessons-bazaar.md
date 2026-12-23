---
paths:
  - "src/main/java/com/killer560/hub/bazaar/**"
  - "src/main/java/com/killer560/hub/bazaaradvisor/**"
  - "src/main/java/com/killer560/hub/bazaarflip/**"
  - "src/main/java/com/killer560/hub/ahflip/**"
  - "src/main/java/com/killer560/hub/auction/**"
  - "src/main/java/com/killer560/hub/autosell/**"
  - "src/main/java/com/killer560/hub/experiments/**"
---

# Code lessons: bazaar (split from code-lessons.md, 2026-11-30)

- Anything that BUYS sizes by Hypixel's stacking, never the vanilla material's (2026-11-01: Kaleidoscopic Mineral is PAPER,
  stacks to 1, and the Bazaar Flipper typed 254): `bazaarflip/BazaarStackSizes` (catalog `unstackable`/`has_uuid`, reforge
  stones, books, the live "Fill my inventory!"); docs/LESSONS.md "Bazaar and Croesus".
- The sidebar Purse line shows a trade's coins up to about a second late (bzsmall-1215, his 12-15 log: Insta Buys of 58 and 98 Sulphur Cubes with a 40m purse, sized the tick the NPC sale ended). Anything that sizes a buy right after its own trade keeps its own ledger (`BazaarFlipAutopilot.purseMoved` / `purseSettling`: Bought lines minus, sales plus) and waits up to 2.5 s for the sidebar to agree. Testkit 1215-menu-bzflip-purse-settle.
- An unreadable purse is UNKNOWN, never unlimited (ahadvisor-purse-1222, his 12-22 log: a 353M Terminator flip announced in the middle of an F7 run with Max Buy Price at "Your purse"). The dungeon sidebar has no Purse line; `AhFlipper` turned `readPurse()`'s null into 0 and `AhFlipPricing.evaluate` and `FlipHub.ahPurse` read 0 as "no cap". A money cap takes no sentinel: `evaluate` rejects `price > purse`; advice with no live purse uses `BazaarFlipFeature.lastPurse()` (the last one read this session, per player) or is not given; the AH scan fetches and says nothing in a dungeon run or Kuudra. Where coins are SPENT a null purse still refuses. Testkit 1222-menu-ah-advisor-purse, 1222-menu-bazaar-advisor-purse.
- `util/ChatObserver` used to drop any line identical to one in the last 250 ms to merge its two sources, which also ate real repeats from the server: one 'You sold X x64 for N Coins!' per stack counted once, so `BazaarFlipNpcLimit` read 213m of 306m sold and the autopilot bought 33m of stock with no NPC room left. Since bzsmall-1215 a line from a Fabric event is never a duplicate; only its ChatComponent copy is dropped. A chat counter must not assume lines are unique. Testkit 1215-menu-bzflip-npc-count-repeat.
- AH Auto Relist's queue (`AhRelistMacro.TO_LIST`) is keyed by item, so it carries a per-key owed count (`OWED`): without it seven bought Lantern Helmets were one listing (bzsmall-1215, testkit 1215-menu-ah-relist-same-item).
- Hypixel's Auction House main menu (9x4) names its bids button 'Manage Bids' (slot 13, golden carrot; 15 = Manage Auctions), not 'View Bids'; 'Your Bids' (9x3) has 'Claim All' at slot 21, which closes the menu and prints one 'You claimed X from [RANK] Y's auction!' line per item (his logger session 12-15). Auto Relist matched only 'View Bids', so it claimed and listed nothing (ahclaim-1216, testkit 1216-menu-ahclaim-managebids). Match a menu button by every label seen, and record the real menu before writing a fixture.

## Moved from CLAUDE.md, 2026-12-22 (claudemd-condense-1222)

- The `/trades` menu is a container titled "Trades"; Auto Sell's default title pattern matches "sell" or "trade", and a
  saved old pattern is migrated on load.
