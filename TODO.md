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

# AI graph editor (plan, 2026-11-30)

Goal: right-click an AI Controller to open a node editor and program its AI as a behavior tree, like UE4's but simpler. Class based, easy to add nodes to, with graphs shared as files and codes. Justin: start with the editor, and use our own small file format instead of JSON.

`GraphDefinition` (data: nodes, children, params, positions, variables) -> `GraphCompiler` -> a behavior tree per controller, run by `AiBrain`. The editor only changes the data. `Pilot`, `PathFollower`, `ControlLearner` and linking don't change.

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
