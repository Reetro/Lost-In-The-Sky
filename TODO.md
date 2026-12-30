# TODO

## Factions and enemy airships

Goal: island regions belong to factions, and faction airships (real Create Aeronautics ships, built by hand and saved as structures, crewed by NPCs) attack the player.

### 1. Regions
- [ ] Split each layer into large region cells (e.g. 2,048 blocks, ~6x6 island cells), or a noise field for natural borders.
- [ ] Pick each region's faction from world seed + layer salt + region coords, like `IslandMath` does for islands. Allow unclaimed regions.
- [ ] Add `SkyWorld#factionAt(layer, x, z)` so the feature, structures and spawners agree on territory. No saved data needed.

### 2. Randomly generated factions (Justin, 2026-12-06)
Every world gets its own set of factions and alliances, rolled from the world seed. The datapack doesn't list the factions themselves, it lists **faction types** (what a kind of faction can be); the generator rolls actual factions from them.

How we'd do it:
- **Faction types**, `sky_faction_type` registry, files in `data/<ns>/lost_in_the_sky/sky_faction_type/`. One per kind of faction (sky pirates, merchant guild, militia, cultists, scholars...):
  - weight, layers it can live on, min/max count per world, minimum distance from spawn
  - name parts: word lists for generated names (`"The {adjective} {noun} {group}"` -> "The Crimson Gale Armada"); a type can also give a fixed name
  - look: banner patterns and color pools (one rolled per faction), block palette for its builds
  - members: entity types + gear (like `sky_encounter` entities; missing mods skipped)
  - ships: list of `sky_airship` entries
  - default stance: always hostile, or neutral until provoked
  - personality ranges: a few 0..1 values the generator rolls inside (e.g. `aggression`, `greed`, `order`, `faith`), which decide who likes whom
  - `likes` / `hates`: other faction types it's pushed toward or against (pirates hate merchants), as a bias, not a rule
  - `fixed: true` lets a modpack force one hand-made faction into every world (old `sky_faction` idea, still possible)
- **Archetypes** (Justin, 2026-12-06): every faction has one, and it's what a faction type is. The generator can roll the same archetype more than once per world (two rival pirate clans), each with its own name, colors and personality. The mod ships these three:
  1. **Merchant** (`lost_in_the_sky:merchant`)
     - Personality: high `greed` and `order`, low `aggression`. Likes militia-like types, hates Pirates.
     - Starts Neutral; never attacks first, only defends its convoys.
     - Names: "The {Gilded/Silver/Amber} {Wind/Route/Anchor} {Company/Guild/Exchange}".
     - Look: clean blocks (planks, copper, glass, white/gold wool), banners with coins/stripes.
     - Members: wandering-trader / villager types with guards.
     - Ships: cargo haulers that are slow and lightly armed, with escorts. Behavior: `patrol` along trade routes between their islands, flee when attacked.
     - Reputation up: deliveries, trading, protecting convoys, sinking pirates. Down: robbing cargo, attacking convoys.
     - Rewards: best trades (ship parts, rare blocks), safe docking at trading posts, maps to other islands.
  2. **Pirate** (`lost_in_the_sky:pirate`)
     - Personality: high `aggression` and `greed`, low `order`. Hates Merchants; mixed with Junkers.
     - Starts Hostile; attacks ships in its regions.
     - Names: "The {Crimson/Black/Howling} {Gale/Storm/Fang} {Raiders/Armada/Brethren}".
     - Look: dark wood, black/red wool, skull-ish banners.
     - Members: pillagers / vindicators (later custom pirates).
     - Ships: fast raiders with big cannons. Behavior: `broadside`, chase cargo ships, retreat when badly damaged.
     - Reputation up: sinking merchant ships, raiding merchant outposts, paying tribute. Down: killing pirates, escorting merchants.
     - Rewards: black-market trades (stolen goods, cheap ammo), Friendly+ pirates leave you alone or join your raids.
  3. **Junker** (`lost_in_the_sky:junker`)
     - Personality: middle `aggression`, low `order`, high `greed` for scrap. Neutral to most; dislikes whoever is strongest nearby.
     - Starts Unfriendly; attacks wrecks and weakened ships, not healthy ones.
     - Names: "The {Rusted/Patchwork/Scrap} {Cog/Bolt/Heap} {Clan/Crew/Yard}".
     - Look: mismatched blocks (scrap metal, cobble, rusty copper, mossy stone), patched banners.
     - Members: zombie-villager / piglin-like scavengers (later custom).
     - Ships: patched-together ships built from mixed parts, uneven but tough. Behavior: scavenge, follow fights and pick at the loser, salvage wrecks.
     - Reputation up: selling them scrap and wrecks, giving them broken ship parts. Down: stealing from their junkyards, sinking their salvagers.
     - Rewards: cheap repairs and used ship parts, salvage tools, junkyard islands where you can strip wrecks.
  - Fit the archetype into the code as the `sky_faction_type` file itself (`archetype` id = file id), plus an `archetype_behavior` field the attack spawner and AI graphs read (`trader`, `raider`, `scavenger`), so new archetypes from modpacks can reuse a behavior.
  - [ ] Write the three JSON files and their name word lists.
  - [ ] Each archetype gets a starter AI graph for its ships (`ship_graphs/`), built from existing nodes: merchant patrol + flee, pirate chase + broadside, junker follow fights + salvage.
- **Generator**, `faction/FactionGenerator`, plain Java so it can be tested standalone like `IslandMath`:
  1. Roll a faction count (config, e.g. 6-10) and pick types by weight (respect each type's min/max).
  2. For each: name, colors/banner, personality values, home layer(s).
  3. Relations: a -100..100 score for every pair = personality similarity (close values like each other, `order` vs low `order` clash) + `likes`/`hates` bias + a random roll.
  4. Alliances: group factions whose relations are all above +40 into alliances (greedy, best pairs first, at most 3 per alliance, a faction is in one alliance at most). Pairs below -40 are at war (enemies). The rest are neutral.
  5. Fix-ups so it's always interesting: every faction has at least one enemy (otherwise lower its worst relation), no alliance holds more than half of all factions, and each layer has at least two factions that aren't allied.
  6. Territory: give each faction a few region "capitals" on its layers and assign regions by nearest capital (Voronoi on the region grid from section 1), so a faction's regions sit together. Put enemies next to each other more often than not, so borders are war zones.
- [ ] **Save the result** in a `SavedData` (`FactionWorld`) on first world load, instead of re-rolling from the seed each time: otherwise adding a mod or a datapack faction type would reshuffle every faction in an existing world. Re-roll only with a command (`/faction regenerate`, op, warns).
- [ ] `SkyWorld#factionAt(layer, x, z)` reads territory from it (section 1).
- [ ] Standalone test: generate for 1,000 seeds and check the fix-up rules hold, names don't repeat in a world, every faction gets territory.
- **Factions interact with each other** (Justin, 2026-12-06): allies defend each other; factions at war have a chance to attack each other.
  - Only near players: the world isn't simulated where nobody is (unloaded chunks), so fights are *spawned* where a player can see them, and everything far away is a cheap off-screen roll (below).
  - **Faction encounter spawner** (alongside the attack spawner in section 7, sharing its caps): every N seconds per player in the sky, roll for a faction event nearby. The chance goes up near borders between enemies (section 1 territory) and with how much they hate each other (relation -40 -> small, -100 -> high). Events:
    - Skirmish: a ship from each side, spawned out of sight, already fighting.
    - Raid: one faction's ships attack the other's outpost or convoy (pirates on a merchant convoy, junkers picking at a wreck).
    - Patrol meeting: two enemy patrols run into each other; each rolls whether to attack (`aggression`) or back off.
    - Never between allies or neutrals (later: neutrals may fight over a rare event).
  - **Allies defend each other**: when a faction ship or outpost is attacked (by a player, a mob or another faction), it sends out a distress call: every allied ship within ~200 blocks comes to help (and its own faction's ships too); allied outposts within range may launch a defender. How likely an ally answers depends on their relation (+40 sometimes, +100 always) and the ally's `aggression`. Neutrals ignore it; the attacker's allies may answer the other side, so fights can grow.
  - **Who targets whom**: a faction ship or member attacks: members of enemy factions, players whose reputation with it is Hostile or worse, and anyone who just hit it or an ally (remembered for a few minutes). Never allies. Same rules for outpost guards.
  - **Reputation from it**: joining a fight changes reputation like any kill (spillover does the rest), and helping a faction's ship in a fight counts as extra (+). Firing on an ally's ship while it fights alongside them angers the whole alliance.
  - **Off-screen wars**: once per in-game day, roll each enemy pair: a win/loss shifts a little territory (regions near players don't change while they're there) and nudges relations. Announce big ones in chat ("The Crimson Gale Armada sacked a Gilded Route Company outpost"). Ties into alliances changing over time (next point).
  - [ ] `FactionRelations` (plain Java): who is enemy/ally/neutral, should X attack Y, does ally Z answer a distress call (with standalone tests).
  - [ ] Faction data attachment on members and the faction id on AI Controllers (section 3) is what lets ships and mobs tell sides apart.
  - [ ] AI graph pieces for faction ships (`docs/creating-nodes.md`): a `Distress Call` event (fires when an ally nearby asks for help, outputs where), a `Call for Help` task, `Is Enemy`/`Is Ally` (World Ref -> Boolean), and a `faction` option on Collision. Each archetype's starter graph uses them: merchants call for help and flee, pirates answer pirate calls and join fights against merchants, junkers come to fights late and go for the wreck.
  - [ ] Mob-vs-mob fighting for members: target goals so faction mobs attack enemy faction mobs and help allies (like iron golems defend villagers).
- [ ] Later, alliances that change over time: relations drift slowly, a big event (a player wiping out a faction's outpost, a war won) can break or form an alliance, announced in chat. Start with fixed alliances.

### 3. Hook into existing content
- [ ] Optional `faction_types` filter on `sky_encounter` and `sky_jigsaw`, so outposts, villages and bosses only appear in regions of that kind of faction (filter by type, since factions are generated).
- [ ] Faction members get a data attachment with their faction: members don't fight each other or their allies, they fight enemies they meet, and they know which player attacked them.
- [ ] Spawned faction ships: the AI Controller gets a faction id, so graphs can tell friend from foe (see AI graph below).

### 3b. Faction bases and the Faction Controller (Justin, 2026-12-06)
Every faction base (outpost, trading post, junkyard, hangar: `sky_jigsaw` structures) has one hidden **Faction Controller** block that runs it: who owns it, reputation, trade unlocks, and taking it over.

The block (`faction_controller`):
- [ ] Invisible like a barrier (`RenderShape.INVISIBLE`, no collision); shown only in creative while holding one (particle, like barrier/light blocks), so builders can see it in templates. Unbreakable in survival (hardness -1), so a base can't be cheesed by digging it out; it changes hands by capture (below).
- [ ] Placed by hand inside structure templates. On first load it binds itself: the faction of the region it's in (`SkyWorld#factionAt`), unless the block's data asks for an archetype or base type. Fields in its block entity: faction id, base type, radius (default 48), guard list, capture state.
- [ ] Registers itself in a `SavedData` (`FactionBases`: position, faction, base type), so distress calls, off-screen wars, `/faction info` and maps know where bases are even when unloaded.

Reputation (the controller is where reputation is earned and spent locally):
- [ ] Watches its radius: killing its guards, breaking its blocks, stealing from its chests (-); deliveries and quests turned in at the base, defending it during an attack (+). All through `FactionReputation`, so spillover applies.
- [ ] Hostile-or-worse players in the radius: guards attack, defenders launch (section 2 distress calls). Friendly+: the guns stay quiet and you can dock.

Trade unlocks:
- [ ] `sky_faction_trades` registry: per archetype (and optional base type), a list of trades, each with the minimum reputation tier. Merchant trading posts sell the most; pirate bases sell stolen goods; junkyards buy scrap and sell used parts.
- [ ] The faction's traders (villager or trader NPCs spawned and respawned by the controller) get their offers from the controller, built from the player's tier when they open the trade screen. Trades above your tier are shown locked, with the tier needed ("Honored"), so players know what to aim for.
- [ ] Quest board: each base's controller hands out the faction's quests (section 4b).

Taking over bases (Justin's idea, 2026-12-06: factions taking over other bases):
- [ ] **Capture**: a base's guards are all dead (and its defending ships gone), then the attacker holds the base: stays within the radius for N seconds (e.g. 60) with no defender alive. A boss bar shows progress; defenders coming back pause it. Then the controller flips to the attacker: new banners (swap the old faction's banner blocks/colors for the new one's palette), new guards and traders of the new faction, new trade list.
- [ ] **Factions take each other's bases**: a raid event (section 2) that wins near a player runs the same capture on screen. Off-screen wars flip unloaded bases by roll. Losing bases loses territory; a faction with no bases left is gone (announce it; its members become leaderless raiders, or it may come back later).
- [ ] **Players take bases**: same capture by a player. The base then belongs to the player (or their team): no guards respawn, the trades stop, but they keep the base and its hangar. The old owner's reputation drops hard, its enemies like you more (spillover), and its ships come to take it back now and then.
- [ ] **Players hand bases over**: a player who holds a base can give it to a faction they're Friendly+ with (big reputation gain), which then garrisons it.
- [ ] **Factions attacking players' own builds** (not structures): risky (griefing on servers). Off by default with a config option: only bases a player built a claim block for (a player version of the controller), only by factions hostile to them, and only while the player is within range so they can defend.
- [ ] Recapture: a faction that lost a base sends raids to take it back, more often the closer it is to its other territory.

### 4. Reputation (Justin, 2026-12-06: gaining it with one faction makes others mad)
How we'd do it:
- Score per player per faction, -1000..1000, starting from each faction's default stance (hostile types start lower). Tiers: Hated, Hostile, Unfriendly, Neutral, Friendly, Honored, Exalted.
- **Spillover**: every direct change to faction F also changes every other faction G by `change x relation(F, G) / 100 x 0.5`. So helping F raises its allies a bit and angers its enemies; hurting F pleases its enemies. Only direct changes spill (no chains), so one action can't snowball around the whole web.
  - Example: +100 with the Merchant Guild; its ally the Militia (relation +70) gets +35; its enemy the Sky Pirates (relation -80) gets -40.
- What changes it: killing a member (-), killing an enemy's member (+ through spillover), sinking/capturing a faction ship, destroying outposts, faction quests and deliveries (+), trading.
- What it controls:
  - Attack spawner (section 7): Hostile or worse = their ships hunt you in their regions; Unfriendly = patrols attack if you come close; Friendly+ = their ships leave you alone, Honored+ may escort you or join fights against their enemies.
  - Trades: villagers/traders in a faction's regions unlock trades by tier (Ideas: "Unlock trades with villagers depending on the faction").
  - Quests: the mod's own faction quests, gated by tier (section 4b).
  - Docking: Friendly+ outposts don't shoot when you land.
  - Progression: reputation tiers or faction boss drops unlock the next tier's airship parts (KubeJS).
- **Picking a faction** (Justin, 2026-12-06: once you pick a faction you're locked out of the others):
  - Before picking, a player is a free agent: reputation works as above with everyone, but quests and trades stop at Friendly with any faction.
  - At Friendly with a faction, its quest giver offers to let you **pledge** to it. Pledging is the choice: Honored and Exalted (their best quests, trades and vehicle parts) only open for its members.
  - Pledged: every other faction is locked out. Their quest boards and traders won't deal with you, and you can't pledge to them. Allies of your faction still don't attack you and still fight alongside you, but they don't give you quests or trades either.
  - Reputation with the others keeps moving (spillover still makes enemies of your faction hate you), it just can't unlock anything.
  - Pledge stored with the reputation data; shown on the reputation screen; `/faction pledge <player> <faction|none>` for ops.
  - Open: can a player ever leave (e.g. a costly betrayal quest), or is it for good? Planned as for good until Justin decides.
- [ ] Store it in a `SavedData` keyed by player UUID (works for offline players; stays per player even in a group, groups just give every member the same gains, section 4b), synced to the client for a reputation screen.
- [ ] `FactionReputation` plain Java (scores, tiers, spillover) with a standalone test.
- [ ] Commands: `/faction list`, `/faction info <faction>` (type, alliance, enemies, territory near you), `/faction rep <player> [get|set|add] <faction> [amount]` (add spills over; set doesn't).
- [ ] Small API + events (`ReputationChangedEvent`) so KubeJS scripts can read and change it (plain NeoForge events, no dependency on other mods).
- [ ] Feedback: a toast or action bar line on every change ("+20 Merchant Guild, -10 Sky Pirates") so players see the cost of picking a side.
- [ ] Client screen: every known faction, its banner, tier, allies and enemies.
- [ ] AI graph nodes (`docs/creating-nodes.md`): `Get Reputation` (faction + player -> Number), `Is Enemy` (World Ref -> Boolean: player by reputation, mob or ship by faction relations), and a `faction` Trigger option on Collision (enemy / ally / neutral). Lets graphs decide who to shoot.

### 4b. Faction quests (Justin, 2026-12-06: quests depend on your reputation)
Factions give out quests at their bases; which ones you get depends on your reputation tier with that faction. Quests are rolled (generated), not hand-written, so they fit the world's own factions, allies and enemies.

How we'd do it:
- **Fully random quests** (Justin, 2026-12-06): no hand-written quests. A generator (`FactionQuests`) builds each quest out of parts, every part rolled:
  1. **Objective**: picked by weight from what the giver's archetype and your tier allow (list below).
  2. **Target**: from the world as it is now: which enemy faction (by relation, and by who it's at war with right now), which of their ships, bases or members, which wreck, which island.
  3. **Where**: a real place: an island, a base, an enemy border region; picked by distance from the giving base (farther = harder = better reward).
  4. **Amount and difficulty**: how many items/kills, how big a convoy, how long to defend, scaled by tier and distance.
  5. **Twist** (optional, ~30%): a time limit, a rival faction's ships interfering, the cargo is fragile (convoy can't take damage), bring it back without being seen, the target ship is a named ace.
  6. **Chain** (optional, Friendly+): 2-4 linked quests, each rolled from the result of the last (find the pirate hideout -> sink its guard ship -> capture the base).
  7. **Reward**: vehicle parts rolled from the archetype + tier loot table, sized by the quest's difficulty score (steps 3-5).
  8. **Text**: title and description put together from word lists per archetype ("{Giver name} needs {amount} {item} at {base} before the {enemy} {raid word}"), so every quest reads differently.
  - The datapack doesn't list quests, it lists the **pieces**: objective types with their ranges, twists, chain shapes, word lists (`sky_quest_objective`, `sky_quest_twist` registries per archetype and tier). Modpacks add pieces, not quests.
  - Seeded from world seed + base + day + player, so a base's board is the same for one player on one day (no re-opening to re-roll), but different for every player, base and day.
- **Objective types** (each a small Java class, so modpacks/KubeJS can add more):
  - `deliver`: bring items to this base or another base (cargo runs).
  - `kill`: kill N members of a faction (by relation: `enemy`, or a named one).
  - `sink_ship`: destroy or capture a ship of a faction (its AI Controller broken or crew killed).
  - `escort`: keep a spawned convoy ship alive until it reaches a base.
  - `defend`: hold off a raid at this base for N minutes.
  - `capture_base`: take an enemy base for this faction (it gets the base, section 3b).
  - `salvage`: bring wreck parts / specific blocks from a wreck.
  - `explore`: reach an island, layer or structure and come back.
- **By tier**:
  - Hated/Hostile: none, except **amends** quests (pay tribute, return stolen goods) that bring you back up to Unfriendly.
  - Unfriendly: amends and simple deliveries.
  - Neutral: deliveries, salvage, explore, small kill jobs.
  - Friendly: escorts, defend the base, sink a ship. Also the pledge offer (section 4).
  - Honored (pledged members only): capture an enemy base, hunt an enemy faction's named ship.
  - Exalted (pledged members only): faction boss fight, the faction's best vehicle parts.
  - Once pledged, only your own faction's board gives you anything (section 4).
- **By archetype** (from the archetypes above):
  - Merchant: deliveries, escorts, sinking pirates, finding new trade islands.
  - Pirate: raiding merchant convoys, sinking ships, stealing cargo from a merchant base, paying tribute.
  - Junker: salvage wrecks, bring scrap, strip a downed ship, "acquire" parts from someone else's base.
- **Rewards** (Justin, 2026-12-06: only vehicle parts, never bases; players can build their own): reputation (with spillover, so a quest against an enemy makes that enemy and its allies mad, by design) plus **vehicle parts**: airship/vehicle blocks and items (propellers, burners, balloons, cannons, armor plating, controllers...), better parts at higher tiers, each archetype with its own kind (merchant: cargo/engines, pirate: guns/speed, junker: tough used parts, repairs). Rewards come from a loot table per archetype + tier (`data/<ns>/loot_table/faction_rewards/...`), so the pack sets which parts and ties them into the KubeJS progression. Show the reputation cost up front on the quest ("+60 Gilded Route Company, -30 Crimson Gale Armada").
- **Rules**: at most 3 active quests per faction per player; each base offers 3-5 at a time, re-rolled once per in-game day; optional time limits (escort/defend are timed); failing or abandoning costs a little reputation.
- **Groups** (Justin, 2026-12-06: players group up, do quests together and gain the same reputation):
  - The mod's **own group system**, no extra dependency (Justin, 2026-12-06: no FTB Teams/FTB Quests): `/skygroup create|invite <player>|join|leave|kick <player>|list`, a leader (passes on if they leave), max ~8 players, saved in a `SavedData` so groups survive restarts. Members see each other's names in the reputation screen and group quests in the HUD tracker. Later maybe a small group tab in the faction screen instead of commands.
  - Reputation stays per player, but anything a group quest gives, **every member gets the same**: the same reputation change (and the same spillover), and each member their own roll of the vehicle-part reward. Being in a group never splits or shrinks it.
  - Quest progress is **shared**: kills, deliveries and ships sunk by any member count for the whole group; any member can hand in at the giver. Members must have been within ~128 blocks of the action (or aboard the same ship) at some point during the quest to get the reward, so an AFK member at home gets nothing.
  - Taking a group quest: the leader (or any member) takes it from the board for the whole group. The group's board is rolled for the group (seeded by world + base + day + group id) and its tier is the **lowest** tier any member has with that faction, so a new player can't be carried into Exalted quests.
  - Pledges: a group can only take a faction's quests if every member may (pledged to that faction, or a free agent within the free-agent limit). Members pledged to different factions can still group and fly together, but share only quests nobody is locked out of. Their factions' war doesn't make them hostile to each other.
  - Reputation from fighting (kills, sinking ships, captures outside quests) also goes to every member nearby, so a gunner gets the same as the pilot.
  - Leaving mid-quest: you keep your own copy of the progress so far, but can't finish it alone if it was a group quest (it shows as failed for you, no penalty). Joining mid-quest: you join it from that point.
  - Difficulty scales a little with group size (more enemy ships for `defend`/`escort`/`sink_ship`), so groups still have to work.

Tasks:
- [ ] `FactionQuests` plain Java: building quests from rolled pieces + tier + relations (standalone test: no quest asks you to hurt the giver or its allies, every tier has something to do).
- [ ] Per-player quest state in a `SavedData` (active, progress, done), synced to the client. Group quests keep one shared progress record that every member's state points at.
- [ ] `FactionGroups`: the built-in groups (members, leader, invites, `GroupChangedEvent`), plain Java core with a standalone test.
- [ ] Reward split check: every eligible member gets the full reputation and their own reward roll; the "was nearby" tracker per member per quest.
- [ ] Objective tracking from game events (kills via the faction attachment, item hand-in at the controller, ship sunk, base captured, position reached).
- [ ] Quest board screen opened from the base's quest giver (NPC spawned by the Faction Controller); active quests listed in the faction/reputation screen with a small HUD tracker.
- [ ] Quest givers in a base you're Hostile with won't talk (or attack); the board shows only amends quests.
- [ ] Spawning for `escort`/`defend`/`sink_ship`: through the same spawner and caps as section 7.
- [ ] Events (`FactionQuestCompletedEvent`) and datapack quest pieces (objectives, twists) so modpacks can add to quests; plain NeoForge events, no dependency on any quest mod.
- [ ] Write starter pieces (objectives, twists, chain shapes, word lists) for each archetype and tier.
- [ ] Standalone test of the generator over many seeds: every archetype and tier gets varied quests, targets always exist in the world, difficulty scores and rewards line up.

### 5. Airships built like a player would
Workflow:
1. Build a working Aeronautics ship in creative (balloons, burners, propellers, CBC cannons, seats).
2. Add this mod's marker blocks:
   - **Ship Brain**: one per ship, the AI. Its block entity runs the ship.
   - **Crew markers**: on Create seats or deck spots; say which faction NPC goes there (pilot, gunner, guard).
   - **Weapon links**: link each cannon mount to the Brain.
3. Save with a structure block or Create schematic (`.nbt`) into `data/<ns>/structure/airships/`.

Tasks:
- [ ] `sky_airship` registry:
  ```json
  {
    "structure": "mypack:airships/raider_sloop",
    "factions": ["mypack:sky_pirates"],
    "layers": ["lost_in_the_sky:regular"],
    "weight": 10,
    "behavior": "broadside",
    "preferred_range": 40,
    "crew": { "pilot": "minecraft:pillager", "gunner": "minecraft:pillager", "guard": "minecraft:vindicator" },
    "weapons": {
      "ammo": "crate",
      "fire_cone_degrees": 3,
      "aim_error_degrees": 1.5,
      "max_range": 160,
      "big_cannon_charges": 2,
      "reload_ticks": 80
    },
    "loot_table": "mypack:airships/raider_sloop"
  }
  ```
- [ ] Behaviors: `broadside` (circle and fire), `ram`, `bomber` (fly over, drop TNT), `patrol` (ignores you unless provoked).
- [ ] Spawn: place the template in air in loaded chunks ~100 blocks from the player, assemble with `SubLevelAssemblyHelper.assembleBlocks(level, anchor, positions, bounds)` (Sable), then spawn and seat the crew.
- [ ] Ship Brain flight: the ship's own balloons/propellers give lift and thrust, driven through its controls (throttle lever, steering wheel, burners via redstone). The Brain adds small correcting forces with `RigidBodyHandle` (`applyImpulseAtPoint`, `applyTorqueImpulse`) in `SablePrePhysicsTickEvent` to hold altitude and turn.
- [ ] Crew stays seated (walking mobs on moving ships will likely break). Pilot dead: ship drifts or sinks. Gunners dead: cannons stop.
- [ ] Capture: kill the crew and break/take the Brain, and the ship becomes a normal player-controlled Aeronautics ship.
- [ ] Damage is free: cannon fire and explosions break real blocks.
- [ ] Cleanup: delete AI ships with no player within ~256 blocks for a while (never captured ships). Cap AI ships per player and per server.

### 6. AI firing Create Big Cannons
CBC is a required dependency (see AGENTS.md). From the 5.11.7 jar (signatures only, bodies not read yet):
- `CannonMountBlockEntity`: `setYaw(float)`, `setPitch(float)`, `onRedstoneUpdate(boolean, boolean, boolean, boolean, int)` (confirm what each arg means), `getContraption()`.
- `MountedBigCannonContraption` / `MountedAutocannonContraption`: `fireShot(ServerLevel, PitchOrientedContraptionEntity)`.
- `MountedAutocannonContraption#insertItemIntoCannon(ItemStack, boolean)` loads autocannon ammo.
- CBC has built-in Sable compat (recoil on ships, shells hitting ships).

Brain loop per linked cannon:
- [ ] Find a target (player or player's ship) in range.
- [ ] Solve the aim by simulating the shell's path (gravity and drag from the munition's CBC properties); lead moving targets.
- [x] Turn toward it a little each tick (3 degrees a tick) in the ship's own frame, so its rotation is taken out: Align Gun node (2026-12-05). Aims straight for now.
- [x] Never aim through its own deck or balloon (2026-12-05: Align Gun refuses, Fire holds while the barrel points into its own ship). Not yet: ships joined to it.
- [ ] Fire when within `fire_cone_degrees` and loaded; add `aim_error_degrees` (smaller on higher layers).
- [ ] Reload:
  - Autocannon: `insertItemIntoCannon` (easy, do first).
  - Big cannon, quick-firing breech: shell + charges through the breech (medium).
  - Big cannon, sliding breech: needs a cannon loader on the ship (hard, fragile).
  - Load exactly `big_cannon_charges`, so the barrel doesn't burst (CBC `fail(...)`).
- [ ] Ammo mode per ship: `infinite` (cheat) or `crate` (players can loot or blow up the crate to disarm the ship).
- [x] (Done 2026-12-05: `AutocannonCasingMixin`, see AGENTS.md.) Spawned enemy ships shouldn't drop spent cartridges (empty casings) on the ground when their cannons fire (Justin, 2026-12-05): they pile up below every fight. Only for spawned enemy ships; players' own ships keep CBC's normal behaviour. Find where CBC ejects the casing (breech / mounted contraption firing) and skip or delete the drop for cannons linked to an enemy ship's controller.

### 7. Attack spawner
- [ ] Server tick every N seconds: for each player in the sky (above the lower layer, or riding a ship), get the region's faction and the player's reputation.
- [ ] Roll for an attack, scaled by layer, reputation and time since the last attack; spawn ~100-150 blocks away, out of sight.
- [ ] Optional: faction outposts (`sky_jigsaw`) act as hangars; destroying one stops attacks in that region for a while.
- [ ] Faction filtering for spawned airships (Justin, 2026-12-07). Collision's Vehicle trigger finds any vehicle (sub-levels with a `lost_in_the_sky:vehicle_parts` block), so a spawned faction ship would also go after its own faction's ships and its allies. Give each spawned ship a faction (`/spawnship` and the attack spawner set it on its AI Controllers, like the `spawned` mark) and let Collision filter by it: e.g. Trigger options or a filter for enemies of my faction / my faction / allies / players' ships, using the alliances from section 2 and the player's reputation from section 4. Players' own ships have no faction.

### 8. Hostile mode for the AI Controller (ideas, 2026-11-29)
Builds on the AI Controller (see AGENTS.md): a controller that learns what its linked controls do and finds its way with A*.

Decided by Justin:
- Hostile ships are **spawned enemies**. Justin builds the ships by hand and saves them to files.
- **Create Big Cannons big cannons only**: no autocannons, no other mods' guns.
- They target **the player's ship** and can **destroy it**.

Where this differs from the sections above:
- "Ship Brain" is now the AI Controller, and it moves ships only through its controls. The "small correcting forces" in section 5 no longer apply.
- Autocannon steps in section 6 and "autocannons first" in the suggested order are out. That leaves loading a big cannon from code as the part to prove first.

First, fix what would make enemies weak:
- [ ] Better speed and turning: real test flights did about 1 block/s.
- [x] Save links and what the controller learned in the ship file, so a spawned enemy doesn't spend 30 s learning.
- [ ] Careful corrections in flight on top of what the test found (cargo, damage). Only nudge known values, never flip a sign.
- [ ] Enemy controllers are locked: players can't open the GUI or link to them (until captured).
- [ ] Share one pathfinding time limit between all AI ships (each can use about 3 ms a tick while searching).

Keeping its distance:
- [ ] Range band (do first): between a minimum and maximum (e.g. 40-60 blocks). Too far: approach. Too close: retreat. In between: turn to aim.
- [ ] Circle the target (broadside): A* between points on a ring around it.
- [ ] Attack runs: fly past firing, turn around far away, repeat. For nose guns and ships that can't reverse.
- [ ] Height preference: fight from above, level or below, by where the guns point.
- [ ] Line of sight: score ring points by whether the target is visible.
- [ ] Let the guns decide: side guns circle with that side facing the target, nose guns make attack runs.

Firing:
- [ ] Fixed guns first: turn the whole ship, fire when lined up. (Done 2026-12-05: cannon mounts linked straight to the controller, numbered, Fire node; kept out of control learning. Align Gun node turns a cannon mount at a target, Align turns the vehicle until a cannon or its front faces it; both aim straight, no shell drop or lead yet.)
- [ ] New **AI Gunner** block on or beside a cannon mount: sets yaw and pitch and fires. Linked with the wrench like the other controls.
- [ ] Lead from both ships' velocities; shell drop and drag (calculated, or learned by watching where shots land).
- [ ] Don't fire if its own hull, an ally or terrain is in the way.
- [ ] Skill setting: aim error and reaction time.
- [ ] Recoil: make sure it can't tip the ship or spoil what the controller learned.

Targets:
- [ ] The player's ship: the physics object they're riding, or one they left nearby. Decide what it does when the player has no ship.
- [ ] Aim point: hull, engines or balloon. Balloon shots are very strong, so make them a difficulty option.
- [ ] Detection range, and a give-up range.
- [ ] Teams (from the faction): AI ships don't shoot allies.

Behavior (patrol, spot, fight, retreat, return home):
- [ ] Retreat when controls stop working; relearn and limp home on what's left.
- [ ] Leash to an island or region.
- [ ] Loot or salvage for the KubeJS progression.

Order: speed and turning, saved learning + spawning a saved ship, range band + target choice, fixed guns, AI Gunner, then circling, retreat and teams.

# Idea's

- [ ] Make it so create big cannons can be broken and replaced
- [ ] Grappling Hook
- [ ] Ship grappling hook drag other ships towards you
- [ ] Swappable armor plating
- [ ] Ice and fire support
- [ ] Gun System these are the different gun types that will be in the mod
  - [ ] Flint lock
  - [ ] Break action
  - [ ] Semi Auto
  - [ ] Wonder weapons (Make them powered by emeralds they will act as batters that you will need to charge)
- [ ] Wonder Bosses - They drop items you use to create wonder weapons
  - [ ] The worm bosses a giant flying creature that can eat islands - level 1
  - [ ] Big Dragon Boi - level 2
  - [ ] Giant whale that shallows your ship, and you fight inside of it - level 3
  - [ ] Jean Jacket from Nope - Level 4
- [ ] Air ship bosses that allow you to upgrade your ship
- [ ] Have upgradeable steam vents to get to new area's
- [ ] Have the AI be programed in blueprint link system
- [ ] Island types
  - [ ] Small island connected by bridges
- [ ] Invisible brain on hostile ships
- [ ] Allow players to have a crew (Pay your crew in emeralds)
  - [ ] Automate tasks for the player 
- [ ] Faction reputation (This will be dynamic if you have high standing it lower with another faction) (planned in Factions sections 2 and 4 at the top)
  - [ ] Factions have quests you do
  - [ ] Unlock trades with villagers depending on the faction
- [ ] Random encounters
- [ ] AI Planes

# Level Progression

- [ ] Level 1 - Overworld (Low sky islands 200 blocks above ground)
- [ ] Level 2 - 
- [ ] Level 3 -
- [ ] Level 4 - Celestial Isles (Aether inspired islands with new ores)

# AI graph editor (plan, 2026-11-30)

Goal: right-click an AI Controller to open a node editor and program its AI as a behavior tree, like UE4's but simpler. Class based, easy to add nodes to, with graphs shared as files and codes. Justin: start with the editor, and use our own small file format instead of JSON.

`GraphDefinition` (data: nodes, children, params, positions, variables) -> `GraphCompiler` -> a behavior tree per controller, run by `AiBrain`. The editor only changes the data. `Pilot`, `PathFollower`, `ControlLearner` and linking don't change.

## Planes (Justin, 2026-12-20)

Done: the air test, tilting/banking, minimum speed and circling (see AGENTS.md). Next:
- [ ] Try it in game with a real plane, and save it as `lost_in_the_sky:test_plane` for headless tests.
- [ ] Surfaces on one-way keys: after a key moves a surface it can't undo, find its partner straight away (no settling in between) and press it as long.
- [ ] Spring-loaded swivels (Torsion Spring): learn how fast the surface springs back and let the kept position decay with it.
- [ ] Take-off and landing (Justin wants these as nodes later): a run along the ground at full push until past its min speed, then climb; landing: line up, sink on a shallow slope at ~1.2x min speed, cut the push on touching down.
- [ ] Paths fitted to its turn radius and climb angle (arcs at corners, no steep cruise climbs) for things that can't stop.

### Measuring a plane properly (Justin, 2026-12-29)

Airships stay as they are (one reading per control: their lift and push don't depend on speed). Planes' forces do, so fit them instead of reading once.

- [ ] Wind-tunnel sweep held still: `AeroProbe` at 10-60 blocks/s and nose -0.3 to +0.4, with each surface key held and let go, a few hundred probe calls on the pinned plane. Fit force against speed² (a line through 0) and angle of attack: lift per speed², lift slope, stall angle, slowest flying speed, each surface's strength. Check whether a surface really goes with speed² (prop wash doesn't).
- [ ] Propeller thrust against speed: a line (thrust at rest less some per block/s), not speed². The probe can't see it (no airflow on a pinned plane), so fit it in flight.
- [ ] Prop wash over the tail: depends on throttle as well as speed; in flight only.
- [ ] Everything about the centre of mass (Sable's `MassData`, read every tick since it moves when blocks are added, shot off or loaded), in the plane's own forward/up/right axes, turned into angular acceleration with the full inverse inertia tensor (a long thin plane's yaw also rolls it). `ForceSensor` already does this; keep it that way in anything new.
- [ ] Aerodynamic centre / pitch stability: from the sweep, pitching torque against angle; its slope says whether the air's push acts behind the centre of mass (stable, noses back down by itself) or in front (unstable, the autopilot must hold the nose). Show it in `/shipai` ("unstable in pitch: move weight forward").
- [ ] Torque test (Justin is building it): a rig that swings the plane through known motions and records the forces.
  - One axis at a time (roll, then pitch, then yaw), small swings (about ±0.2 rad) so the air stays linear.
  - A sine swing, angle = A·sin(2πft), so rate and acceleration are exact; two or three frequencies to tell damping from stiffness.
  - Fit per axis: torque = D·rate + K·angle + B·surface + τ0 (damping, stiffness, each surface's strength, trim). Some runs with surfaces held still, some sweeping one, so B comes out apart from D and K.
  - Damping needs airflow: either while it flies steady, or by giving `AeroProbe` each point's velocity (forward speed + rate × distance from the centre of mass; it already takes a spin input, now passed as zero), so damping shows without flying. Repeat at a few speeds and fit each against speed².
  - Read torque from `ForceSensor` (or the pin's reaction when pinned), not from the motion (differentiating twice is too noisy).
  - Drive it with `FlightAssist`'s sub-step hook (`addLinearAndAngularVelocity`) in flight, or by turning the pin's orientation a little each tick when pinned.
  - Generic: it swings whatever body it's given; planes just come out with big D and K.
  - Plain Java first, with a sim harness: a made-up plane with known coefficients, and check the fit gets them back before trying it in game.
- [ ] Feed what's fitted into `PlaneControl` (its gains and damping as starting values instead of autotuning from nothing) and `PlaneAutopilot`/`FlightAssist` (lift curve, stall speed, turn rate). Keep the in-flight least squares for what the probe can't see, with the assist covering the error until it settles.

## Decisions (Justin, 2026-11-30)
- [X] Behavior tree only, or Blueprint-style logic wires too? (Needed before step 1. Recommended: tree only, with variables; logic wires about double the work.)
  - We need logic with variables so blueprint style logic
- [X] Is a format that can't be edited by hand or diffed in Git fine? (Recommended: yes, with a text dump button.)
  - I want to keep this file small you should be able to do 2 things to share export it to a file or import a code
- [X] Top to bottom like UE behavior trees, or sideways like Blueprint? (Recommended: top to bottom.)
  - Top down
- [X] Keep quick orders? (Recommended: Follow, Stay and Off on the toolbar, setting variables any graph can read; new controllers start with the Companion graph.)
  - No I want you to have to program it but we will make simple nodes that can do this types of commands
- [X] Who can edit? (Recommended: anyone who can build there, except on enemy ships until captured.)
  - Am going to make spawned AI controllers invisible so any crafted controllers will be accessible for any player to edit 
- [X] Apply while flying? (Recommended: yes; restart the graph, hold still for a moment, keep what it learned.)
  - Yes you should be able to live edits
- [X] Player-made nodes ("Collapse to Custom Node")? (Recommended: after step 8, but leave room in the format.)
  - Yes this would be nice to have

## Build order
1. [ ] Node classes, params, graph model, `.skyai` byte format and a Java graph builder, tested outside the game. Write down the running rules first, so the nodes drawn are nodes the engine can run.
2. [ ] Canvas. Done when a hardcoded Companion graph displays properly.
   - [x] Grid, pan, zoom, opened by right-clicking the controller.
   - [x] The root node, in every graph.
   - [x] Variables panel (empty until there are variables).
   - [x] Node palette with the real nodes, which adds them. So far only Hold Still.
   - [x] Variables: `GraphVariable` array, 5 types, a control for each in the panel, dragged onto the canvas as variable nodes, wired into variable ports.
   - [x] Follow node, with a World Ref port.
   - [ ] Other nodes, tree wires and data wires.
3. [ ] Select, drag, connect, delete, (all done: select, box select of nodes and wires, drag, both kinds of wiring, delete) searchable right-click add menu. Every edit is a command object (`MoveNode`, `Connect`, `SetParam`). Done when Companion can be built from empty.
4. [ ] Side panel, variables, data wires and logic nodes, decorators, errors.
5. [x] Undo/redo (Ctrl+Z, Ctrl+Y, Edit menu; 100 steps).
6. [ ] Sharing.
   - [x] Import Code, Import File, Export Code and Export File in a File menu on the toolbar, with a first `.skyai` format (node types and positions).
   - [x] Variables, variable nodes and port wires in the format (version 2).
   - [x] The tree in the format (version 3).
   - [ ] Params, data wires and custom nodes in the format; keep unknown nodes instead of refusing them.
   - [ ] Preview, Add to Graph, undoing an import, dropping a file on the window, copy/paste of nodes.
7. [ ] Execution engine (done 2026-12-01: `GraphRunner` in the controller, Sequence/Selector, tasks are leaves, Root loops), Apply to controller, saved on the block (done: saved on closing the editor), old ships upgraded. Done when a ship flies from a graph and survives a schematic.
8. [ ] Live highlighting (nodes and values on wires), auto-layout, Collapse to Custom Node.
9. [ ] More nodes: patrol, targeting, combat (feeds hostile ships).

Done early (2026-12-01): the order screen and coded Follow/Stay are gone; Turn On/Off and the status are on the toolbar (no Learn Controls button: it tests unknown controls by itself). Controllers that are on hold still until graphs run. Old ones with a Follow or Stay order are just on. Keep steps 2-4 basic: the editor is the biggest part and the easiest to let grow.

## The graph language
Two kinds of wire, never mixed:
- **Tree wires**, top to bottom, say what runs. Children run left to right (dragging one past another renumbers them). One parent each, no cycles.
- **Data wires**, left to right into the side of a node, carry values. Colored by type, only fit pins of the same type (an entity also fits a position). Any number from an output, one into an input, no cycles.

The tree stays the only thing that runs. Logic nodes never run by themselves: they're worked out when a running node reads the pin, at most once per node tick. So there are no Blueprint-style events or execution wires; "when X happens" is a decorator or a branch.

- [ ] Root: one per graph.
- [ ] Composites: Selector, Sequence, If (done), Parallel.
- [x] Events: Collision (2026-12-04), run alongside the main tree.
- [ ] Decorators, attached to a node: If, Invert, Cooldown, Repeat, Time Limit.
- [ ] Tasks: Go To, Follow Player, Stay Here, Hold Still, Wait, Set Variable, Find Player, Emit Redstone. Follow Player and Stay Here are one node each, so what the order buttons did stays easy.
- [ ] Logic nodes (data wires only): Get Variable, Compare, And/Or/Not, Add/Subtract/Multiply/Divide, Min/Max/Clamp, Random, Select (A or B), Distance, Make/Break Position, Is Set. Sensors: Ship Position, Ship Speed, Owner, Nearest Player.
- [x] World Ref: Pick (right-click it in the world) and Nearby (a list, you first).
- [ ] World Ref: ones worked out while running (nearest player, the ship's owner), as nodes.
- [ ] Variables (blackboard): number, yes/no, position, entity. A param is an input pin: a fixed value until a data wire or a variable is put into it. Dragging a variable onto the canvas makes a Get or Set node.
- No Services at first.

## Adding nodes
- [ ] One class and one registration per node: `AiNode` -> `CompositeNode`, `DecoratorNode`, `TaskNode` (with `onStart`, `tick`, `onStop`) and `ValueNode` (with `get`; no side effects, no memory). Sketch:
  ```java
  public class GoToNode extends TaskNode {
      final Param<Vec3>   target = position("target");
      final Param<Double> range  = number("range", 3).range(1, 64); // a pin: fixed, variable or wire

      @Override protected Status tick(AiContext ai) {
          return ai.driveTo(target.get(ai), range.get(ai));
      }
  }

  NODES.register("go_to", GoToNode::new);
  ```
- [ ] Declared params generate the look, settings, saving, networking and validation, so a new node needs no GUI code.
- [x] Every class inheriting from `AiNode` is found by itself (`NodeScanner`), other mods' too, and is in the palette.
- [x] `AiNode#execute` is a node's logic, called by the execution engine (`run`, `stop`). The engine itself is step 7.
- [ ] Nodes from missing mods show as "unknown" and keep their data.
- [ ] Node and param IDs are saved in graphs: fix them early and never rename them.

## Editor
- [ ] Plain `Screen`, not a container screen: item list mods don't cover the canvas and the inventory key doesn't close it.
- [ ] Minecraft's own `GuiGraphics`, no UI library.
- [ ] One shared `NodeWidget` draws every node from its class: input pin on top, decorators stacked above the title, icon, title, run order, params, output pin (composites only), data pins on the sides. Size measured from the contents.
- [ ] Color by kind (composite gray, decorator blue, task purple, root green, logic teal), nine-slice body, optional icon per class.
- [ ] Wires: Bézier curves from thin quads, glowing when their branch is running.
- [ ] Zoom hides params, then text.
- [ ] Values are edited in a side panel, since text boxes don't work properly zoomed. One drawer and one editor per param type (slider, toggle, dropdown).
- [ ] Errors: red outline and a tooltip on the node.
- [ ] Box select. Toolbar: Apply, Export (file, code), Import (file, code), On/Off, status.
- [ ] Multiplayer: edit a local copy, send it on Apply. The server checks reach, that the player may build there and size, and validates it again. Any player can edit a crafted controller.
- [ ] Spawned controllers are marked in their data and invisible. Invisible blocks can still be clicked, linked and broken, so the server also refuses editing, linking and opening them, and they shouldn't be targetable.
- [x] Only one player at a time can have a controller's editor open (`AiControllerBlockEntity#editor`).
- [ ] Apply is only accepted from the player who has the editor open, so players can't overwrite each other.

## Execution engine
- [ ] `GraphCompiler` validates and builds a fresh tree per controller; each node keeps its own state.
- [ ] `AiBehaviors#root` (power, lock) stays outside the graph, so a bad graph can't break it.
- [ ] Sequence is today's `steps`: today's `sequence` restarts every tick, so "Go To A, Go To B" would never finish properly. Decorators are rechecked every tick.
- [ ] Hold still by default: if no task drove the ship this tick, its controls keep their last values and it could fly away.
- [ ] Live edits: Apply works while flying. Nodes are matched by ID: running ones that didn't change carry on, variables and what was learned are kept, and it holds still only if what it was doing is gone. A graph with errors is refused and the old one keeps flying.
- [ ] Data wires are read on demand and never block. A missing value makes the task reading it fail; dividing by zero gives 0.
- [ ] Parallel rejects two movement tasks that could run together.
- [ ] Limits: about 256 nodes, depth 32, a cap on expensive searches, no cycles.

## `.skyai` format
Same bytes for files, packets, ship NBT (`writeSafe` too, so graphs travel in ship files with the links) and share codes.
- [ ] Header: `SKYAI` marker, format version, checksum.
- [ ] Name table, variables, nodes (type, grid position, parent, order, decorators), params, data wires, custom nodes (graphs inside the graph). Compressed.
- [ ] Only params changed from their default are stored, each with its length so unknown ones can be kept. Each node type has a version, so changing a default in code doesn't change old graphs.
- [ ] Cap the decompressed size, so a malicious file can't crash the server.

## Sharing and importing
Two ways to share, nothing else: a file or a code.
Codes and files share one path: decode, unpack, validate, preview, import.
- [ ] Share code: `SKYAI1:` + URL-safe base64 of the file. Ctrl+V on the canvas or paste when importing. Ignores spaces, line breaks and code fences; the checksum catches half-copied codes. Works offline. Often too long for Minecraft chat (256 characters).
- [ ] Copying selected nodes makes the same kind of code, so one branch can be shared.
- [ ] Files: `<game folder>/lost_in_the_sky/graphs/`, an Open Folder button, and dragging a `.skyai` file onto the window. Restrict file names so they can't escape the folder.
- [ ] Built-in graphs (for spawned ships; not listed in the editor): `data/<ns>/lost_in_the_sky/ai_graph/`, for hostile ships and modpacks.
- [ ] Import window: Paste Code and My Files tabs, preview, node and variable counts, warnings. Replace, or Add to Graph (new IDs; asks about variable name clashes). Both can be undone.
- [ ] Nothing reaches the ship until Apply, and the server never trusts the client's validation.
- [ ] Leave out player IDs, world positions and the ship's links: those stay on the controller.
- [ ] Graphs can also be written in Java with the builder (built-in AIs, tests).
