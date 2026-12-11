# Trap pre-plans (`assets/killer560smod/autotrap/preplans.bin`)

The bundled New Trap and Old Trap routes walk their PATH pairs with a walk planned for the player's exact speed. For
every pair and every Skyblock speed 100..700 (step 1) the table holds the fewest-ticks walk from rest on the pair's first
node: clear of the walls where one is about as quick, no overshoot (it stays inside the second node's ring when the keys let go), and the same tick
count in all four rotations. At run time `autotrap/TrapPrePlans` picks the walk by `TrapPrePlans.speedOf(player)`; any
other speed or a moved node plans live as before.

A pair whose second node lies past the room's edge (`TrapPrePlans.isWayOut`, New Trap's #8 past its south door, the room's
only door) is a pass-through: the walk keeps full speed across the gate and the route ends when Auto Trap sees him leave
the room. A pair with a crossing (`TrapPrePlans.via`) is searched in two legs through a crossed waypoint (New Trap's pit
exit: one search from the pit floor cannot see the walkway above the lower pit). Searches charge `WALL_COST` per tick
that touches a wall, so the table holds walks clear of the walls whenever one is about as quick.

## Regenerate

Needs a cheat dev jar of the branch (any build that is not `-Prelease`, since `ap3/Ap3TrapPrePlanGen` refuses without
`BuildVariant.DEV_TOOLS`) and a testkit checkout with `1130-sim-trap-preplan-gen`. Run `tools/trap-preplans/regen.sh`
(edit its paths at the top). It plays each trap in the sim to its first PATH pair (Old Trap after #1's Superboom, so #5
is standable), searches every pair and speed in rotation 0, replays the kept plans in rotations 90/180/270, keeps the
shortest that holds in all four and writes `preplans.bin` plus `preplans.bin.report.txt` (ticks per speed, speeds with
no plan, plans that touch a wall). Copy the bin over the resource and run `1130-sim-trap-preplan`.

How a walk is picked per speed (the report marks each): a walk onto a node must coast to rest inside its ring without
meeting a wall; one that arrives too fast is cut early and finished with one back-key tick or none, then no keys, so it rests on
the node ("fast" = none did, it runs on past the node; "fast into a wall" is the last resort). A way out is crossed by
the tick's travel, as the live walk reads it. Every option is replayed from eight starts 0.03 and 0.01 blocks around its
own; one that then misses a step or arrives late ranks behind ("narrow", "thin"), because the game misses a stair the
model clears by a hair. No walk starts sneaking with a movement key down: the game moves at full pace on the tick the sneak key
goes down and the model does not. A walk the live code would refuse from 0.01 off (it leaves its line by 0.15) is thin too. At a node in a corner (three walked ticks from it meet a wall) the end align is played
out too, and a walk whose align meets a wall ranks last ("align meets a wall"). `TESTKIT_PREPLAN_PAIRS="#1->#2,#7->#8@617-620"` with `TESTKIT_PREPLAN_MERGE=1` regenerates only
those pairs (and speeds); the bundled walks of nearby speeds are candidates too.
`TESTKIT_PREPLAN_AVOID="#2->#3@480,#2->#3@687"` (with MERGE) searches only those speeds and never picks the walk bundled
for them now, for a walk the sweep showed failing live; every option's align is played out there. A walk whose wall graze
sits within 0.25 degrees of the sprint-stopping angle is refused (the game and the model can fall on different sides).

Rerun it after any change to a trap route's PATH nodes, the trap captures, or the walk physics (`Ap3RouteMath.step`,
`Ap3RouteCollide`).
