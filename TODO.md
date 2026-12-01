# TODO

## Factions and enemy airships

Goal: island regions belong to factions, and faction airships (real Create Aeronautics ships, built by hand and saved as structures, crewed by NPCs) attack the player.

### 1. Regions
- [ ] Split each layer into large region cells (e.g. 2,048 blocks, ~6x6 island cells), or a noise field for natural borders.
- [ ] Pick each region's faction from world seed + layer salt + region coords, like `IslandMath` does for islands. Allow unclaimed regions.
- [ ] Add `SkyWorld#factionAt(layer, x, z)` so the feature, structures and spawners agree on territory. No saved data needed.

### 2. `sky_faction` datapack registry
Files in `data/<ns>/lost_in_the_sky/sky_faction/`. Fields:
- [ ] layers, weight, minimum distance from spawn
- [ ] look: banner pattern/colors, block palette for its builds
- [ ] members: entity types + gear (like `sky_encounter` entities; missing mods skipped)
- [ ] stance: always hostile, or neutral until provoked
- [ ] ships: list of `sky_airship` entries

### 3. Hook into existing content
- [ ] Optional `factions` filter on `sky_encounter` and `sky_jigsaw`, so outposts, villages and bosses only appear in that faction's regions.
- [ ] Faction members get a data attachment with their faction: members don't fight each other, and they know which player attacked them.

### 4. Reputation
- [ ] Per-player, per-faction score in a player data attachment.
- [ ] Killing members lowers it; quests raise it.
- [ ] Commands + small API so KubeJS and FTB Quests can read/change it.
- [ ] Score controls how often and how hard ships attack.
- [ ] Progression: faction boss drops or reputation levels unlock the next tier's airship parts.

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
- [ ] Turn toward it a little each tick (capped at mount turn speed); subtract the ship's own rotation; never aim through its own deck or balloon.
- [ ] Fire when within `fire_cone_degrees` and loaded; add `aim_error_degrees` (smaller on higher layers).
- [ ] Reload:
  - Autocannon: `insertItemIntoCannon` (easy, do first).
  - Big cannon, quick-firing breech: shell + charges through the breech (medium).
  - Big cannon, sliding breech: needs a cannon loader on the ship (hard, fragile).
  - Load exactly `big_cannon_charges`, so the barrel doesn't burst (CBC `fail(...)`).
- [ ] Ammo mode per ship: `infinite` (cheat) or `crate` (players can loot or blow up the crate to disarm the ship).

### 7. Attack spawner
- [ ] Server tick every N seconds: for each player in the sky (above the lower layer, or riding a ship), get the region's faction and the player's reputation.
- [ ] Roll for an attack, scaled by layer, reputation and time since the last attack; spawn ~100-150 blocks away, out of sight.
- [ ] Optional: faction outposts (`sky_jigsaw`) act as hangars; destroying one stops attacks in that region for a while.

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
- [ ] Save what the controller learned in the ship file, so a spawned enemy doesn't spend 30 s learning. Links are plot positions, so they must be remapped when the ship is placed.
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
- [ ] Fixed guns first: turn the whole ship, fire through an AI Redstone Emitter when lined up. Keep fire controls out of control learning.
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
- [ ] Faction reputation (This will be dynamic if you have high standing it lower with another faction)
  - [ ] Factions have quests you do
  - [ ] Unlock trades with villagers depending on the faction
- [ ] Random encounters
- [ ] AI Planes

# Level Progression

- [ ] Level 1 - Overworld (Low sky islands 200 blocks above ground)
- [ ] Level 2 - 
- [ ] Level 3 -
- [ ] Level 4 - Celestial Isles (Aether inspired islands with new ores)