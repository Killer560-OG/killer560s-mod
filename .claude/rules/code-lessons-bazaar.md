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
- Hypixel's "[Bazaar] Placing orders is on cooldown for up to 1 minute!" refuses buy orders, sell offers and relists only: an Insta Buy went through
  19 s after it (flipcooldown-1222, his 07-09 log). `FlipAutopilot.decide(s, true)` passes over whatever places an order.
- The daily NPC cap answers "You've reached the daily limit of coins you may earn from NPC shops.", closes Trades in the same tick and sends the refused
  stack back about 4 ticks later (his 12-15 log). Until then neither the clicks nor the inventory say what was sold, only the "You sold" lines do.
- `BazaarFlipAutopilot.hisScreen` (chat, his inventory, a menu of the mod) makes the flipper wait; anything else that judges an open screen, such as
  `BazaarFlipFeature.swallowPress`, asks it too, or his keys are dead in his own inventory.
- /viewauction of an auction that is gone opens nothing and says "This auction wasn't found!" (his 12-15 log).
- Hypixel's "Your Sell Offer ... was filled!" line is in none of his logs: that an offer has sold is only seen in Manage Orders. A click on an
  order there is predicted by the client (the item goes onto the cursor), so the page "changes" at once: only the next read of the orders says
  whether the claim went through (flipsettings-1223, `BazaarFlipAutopilot.hisClaims`).
- `FlipOrder` is built by position in the testkit (`Flip1101LogicCases.record`): a new component breaks its logic cases.
- An auction that sold while he was away gives only "You collected N coins from selling NAME to X in an auction!", never the "[Auction] X bought
  NAME" line, and he sells flips reforged (his 12-15 logs): look for the bought name inside the sold one (`AhUnsold.find`).
- Manage Orders in a co-op lists every member's orders (a "By: [RANK] Name" line, none outside a co-op) and `BazaarOrderParser.Order.key()` has no
  owner in it: whatever adopts, claims, cancels or finds an order by key looks at `owner()` first (flipfollow-1223, testkit
  1223-menu-bzflip-coop-order).
- `FlipSpeed` reads its history on first use, with Hold Time Scoring off only when a flipper reports. A sale can be a game's first report (it sold
  while he was away), so what ends a clock waits for the read (`finished`, `whenRead`). An AH flip's clock ends by the copy's key
  (`AhUnsold.holdEnds`), never by the sale line's name alone.
- The two price pages say "Unit price: N coins", the two confirm pages "Price per unit: N coins" (fixtures reskin-bazaar-offer-price and
  -confirm-sell): `BazaarFlipAutopilot.lorePerUnit` reads both.
- "Best Offer -0.1" lists at the live best offer, whatever the core decided. The driver holds the floor (`leastOffer`: cost after tax, or the
  decided price when Max Hold Time already sent it under cost) on the price page, by Custom Price, and again on Confirm Sell Offer. The words on
  the Custom Price sign are not known (`isPriceSign` takes any caret prompt but the amount one): his log's "is not Hypixel's price prompt" names
  them if it fails (flipolder-1223, testkit 1223-menu-bzflip-offer-*).
- A step counter with a cap ("clicked the order 3 times") goes up only when `click(...)` returned true. The gate refuses every
  click in the tick of a server position packet and for 6 ticks after a jump, and a cap that counted those tries ended the
  session with nothing sent (flipolder-1223, testkit 1224-menu-bzflip-moved and 1224-menu-ahbids-moved).

## Moved from CLAUDE.md, 2026-12-22 (claudemd-condense-1222)

- The `/trades` menu is a container titled "Trades"; Auto Sell's default title pattern matches "sell" or "trade", and a
  saved old pattern is migrated on load.
- Its bottom center slot (49) is the sell hopper, or the last item sold. A Close barrier there means no Cookie Buff:
  every shift-click is refused and the menu sent again. Anything that sells in it asks `AutoSellFeature.noSellSlot`
  first (Auto Sell, the Bazaar Flipper's `NpcSale`), and a test menu that is meant to sell needs the hopper. Testkit
  1222-menu-autosell-no-sell-slot, 1222-menu-bzflip-no-sell-slot.
