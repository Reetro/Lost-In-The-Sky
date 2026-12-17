# Creating new nodes

To add a node to the AI Controller's graph editor, write **one class** and give it **a name**. There's no list to add it
to: every class that inherits from `AiNode` is found when the game starts and put in the **Nodes**
panel on the left of the editor.

The example is **Wait**: it holds still for five seconds, then it's done.

## 1. Write the class

In `src/main/java/com/reetro/lostinthesky/ai/graph/nodes/`, called `WaitNode.java`:

```java
package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.tree.Status;

/** Holds still for five seconds. */
public final class WaitNode extends AiNode {
    private static final int TICKS = 100;

    private int waited;

    public WaitNode() {
        super("wait", NodeKind.TASK);
    }

    @Override
    protected void onStart(AiContext ai) {
        waited = 0;
    }

    @Override
    protected Status execute(AiContext ai) {
        ai.holdStill();
        return ++waited < TICKS ? Status.RUNNING : Status.SUCCESS;
    }
}
```

It needs:

- to extend `AiNode`, directly or through another class
- a **public constructor without parameters**
- a **type**, here `"wait"`. It's saved in every graph that uses the node, so never change it or use it twice. Lower
  case letters, digits and `_`, at most 50. Other mods put their id in front: `"theirmod:wait"`
- a **kind**, which decides its color, its pins and where it is in the palette

The class can be in any package, even in another mod. Ours go in `ai/graph/nodes/`.

## 2. Give it a name

In `src/main/resources/assets/lost_in_the_sky/lang/en_us.json`:

```json
  "node.lost_in_the_sky.wait": "Wait",
  "node.lost_in_the_sky.wait.text": "Holds still for 5 seconds",
  "node.lost_in_the_sky.wait.description": "Holds still for Seconds, then succeeds.",
```

The first is its title, the second the line under it, the third the tooltip shown when the mouse is over it in the Nodes
panel: what it does, when it succeeds or fails, and what its ports mean (without one, the tooltip shows the `.text` line).
Another mod's node is `node.theirmod.wait`.

That's all. Run `./gradlew runClient`, right-click an AI Controller on a ship, and find it in the **Nodes** panel on
the left of the editor: open **Tasks** or type part of its name in the search box, then drag it onto the canvas (or click
it to put it in the middle of the view). Saving to files and codes works by itself.

## The logic

The execution engine (`GraphRunner`, owned by each AI Controller) calls these. You only have to write `execute`.

| Method | When | What for |
|---|---|---|
| `onStart` | Before the first `execute` of a run | Forgetting the last run |
| `execute` | Every game tick (20 a second) while it runs | What it does |
| `onStop` | After a run, however it ended | Letting go of things |

`execute` answers:

- `SUCCESS`: done
- `FAILURE`: can't, so something else should be tried
- `RUNNING`: call again next tick

A run ends when `execute` answers `SUCCESS` or `FAILURE`, or when something else takes over. `onStop` is called once
either way.

Every graph has its own node objects, so a node can keep things in fields, like `waited`. They aren't saved with the
world.

`FAILURE` isn't an error. It's how a node says "not me", so the tree can try the next branch.

## Using the vehicle and the world

`AiContext` is the only way a node gets at them:

| Method | What it does |
|---|---|
| `ai.holdStill()` | Stops and stays up. Call it every tick for as long as it should |
| `ai.driveTo(goal, range, target)` | Goes to `goal`, round obstacles, a step a tick. `true` once it's there (within `range`, sideways) and stopped. `target` is where the `/shippath` line ends |
| `ai.locate(ref)` | Where a World Ref is now, or `null` if it's unset, unloaded, dead or a spectator |
| `ai.isAboard(ref)` | It's on this vehicle |
| `ai.variable(index)` | The graph's variable at that index, or `null`. Use `port.get(ai)` instead for ports: see "Variable ports" |
| `ai.fire(cannon, ticks)` / `ai.ceaseFire(cannon)` | Fires the linked cannon with that number (0 = all) for `ticks` / stops it now |
| `ai.aimGun(cannon, target, tolerance)` | Turns that cannon's mount (0 = all) a step toward pointing straight at a world position, until within `tolerance` degrees; `Aim.FAILED` / `TURNING` / `AIMED` / `BLOCKED` (a shot at the target would hit its own vehicle; it doesn't turn). Call every tick until `AIMED`. The vehicle doesn't move |
| `ai.align(cannon, target, tolerance)` | Turns the vehicle on the spot a step until that cannon's barrel (0 = its lowest-numbered cannon, or its front if none) points at a world position, seen from above, within `tolerance` degrees; `Aim` as above. Drives the vehicle, like `driveTo` |
| `ai.print(message)` | Puts `[Ship AI] message` in the chat of players within 64 blocks, and the server log |
| `ai.entitiesInside(sphere, size, filter)` | Entity refs of what's in a box or (squashed) sphere `size` across round the vehicle's middle; `filter` is an `EntityFilter` (`VEHICLE` gives other vehicles instead, sub-levels with a block from the `lost_in_the_sky:vehicle_parts` tag, as block refs in their middle that follow them). Shown by `/shipcollision` |

A new `AiContext` method also has to be passed on in `GraphRunner.Lane` (the compiler says so): nodes are given that,
not the context itself, so only one thing moves the vehicle each tick.

It's short because only what nodes have needed so far is there. When yours needs more, add it. Say what's wanted ("go
there"), never how ("spin that propeller").

For example, a node that needs to know how high the ship is. In `AiContext`:

```java
    /** How high the controller is in the world. */
    double height();
```

In `AiBrain`, which is what nodes will be given in game:

```java
    @Override
    public double height() {
        return vehicle.controllerPosition().y;
    }
```

Then a node can use it. This one succeeds if the ship is high up, and fails if not:

```java
package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.tree.Status;

/** Whether it's above y 500. */
public final class IsHighUpNode extends AiNode {
    public IsHighUpNode() {
        super("is_high_up", NodeKind.TASK);
    }

    @Override
    protected Status execute(AiContext ai) {
        return ai.height() > 500.0 ? Status.SUCCESS : Status.FAILURE;
    }
}
```

Hand over plain Java or JOML values (numbers, `Vector3d`), not Minecraft's own classes: see rule 2.

## Variable ports

A node can have ports on its right side that a variable plugs into. Each takes one type of variable: dragging a wire
from a variable of another type onto it is refused. **Follow** (`FollowNode`) has one, for what to follow:

```java
    private final VariablePort target = variablePort("target", VariableType.WORLD_REF);
```

Declare them as fields like this, in the order they're shown, top to bottom. `"target"` is the port's id: it's saved in
graphs, so never change it. Its label goes in `en_us.json`:

```json
  "node.lost_in_the_sky.follow.port.target": "Target",
```

Every port also has **its own value**, which players set on the node itself when nothing is wired in: a box left of
the pin, hidden while a variable is connected. When a variable is wired in, the port keeps that variable's **index** in
the graph's list of variables, and the graph keeps it right if variables before it are removed.

Read a port in `execute` with `get`. It gives the wired-in variable, or the port's own value if nothing is wired in:

```java
        GraphVariable variable = target.get(ai);
        if (variable == null) {
            return Status.FAILURE; // a variable is wired in that isn't there
        }
        WorldRef ref = variable.worldRef();
```

To start a port off with something other than 0, false, "" or Nothing, set its own value in the constructor:

```java
    public FollowNode() {
        super("follow", NodeKind.TASK);
        distance.value().setNumber(16.0);
    }
```

A `GraphVariable` has a getter for each type: `bool()`, `vector()`, `number()`, `string()` and `worldRef()`. Only the
one for its `type()` means anything.

| Type | Holds | Notes |
|---|---|---|
| `BOOLEAN` | true or false | |
| `VECTOR3` | three decimals (JOML `Vector3dc`) | |
| `NUMBER` | a decimal (`double`) | Never NaN or infinite |
| `STRING` | text, at most 256 characters | |
| `WORLD_REF` | an entity (by UUID) or a block position | Not shared in codes and files, since it points at something in one world |

Players make variables in the editor's Variables panel (+), set their values there, and drag them onto the canvas to
get a variable node to wire from.

## Sharing code between nodes

Put what they share in an `abstract` class that extends `AiNode`. It isn't put in the palette itself, but every class
that extends it is:

```java
package com.reetro.lostinthesky.ai.graph.nodes;

import com.reetro.lostinthesky.ai.graph.AiContext;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeKind;
import com.reetro.lostinthesky.ai.tree.Status;

/** Something that takes a number of ticks. */
public abstract class TimedNode extends AiNode {
    private final int ticks;
    private int done;

    protected TimedNode(String type, int ticks) {
        super(type, NodeKind.TASK);
        this.ticks = ticks;
    }

    /** Every tick until then. */
    protected abstract void act(AiContext ai);

    @Override
    protected void onStart(AiContext ai) {
        done = 0;
    }

    @Override
    protected final Status execute(AiContext ai) {
        act(ai);
        return ++done < ticks ? Status.RUNNING : Status.SUCCESS;
    }
}
```

## Testing a node

Nodes don't need the game, so a node can be tried with a made-up `AiContext`. Call `run`, as the execution engine will,
and not `execute`: `run` is what calls `onStart` and `onStop`.

```java
int[] held = {0};
AiContext ai = new AiContext() {
    @Override
    public GraphVariable variable(int index) {
        return null;
    }

    @Override
    public void holdStill() {
        held[0]++;
    }

    @Override
    public boolean driveTo(Vector3dc goal, double range, Vector3dc target) {
        return false;
    }

    @Override
    public Vector3dc locate(WorldRef ref) {
        return null;
    }

    @Override
    public boolean isAboard(WorldRef ref) {
        return false;
    }
};
AiNode node = new WaitNode();
int ticks = 1;
while (node.run(ai) == Status.RUNNING) {
    ticks++;
}
System.out.println(ticks + " ticks, held still for " + held[0]); // 100 ticks, held still for 100
```

Also check that:

1. it works a **second time**: whatever it remembers has to be forgotten in `onStart`
2. it works after `node.stop(ai)` halfway, which is what happens when something else takes over
3. it's in the palette in game, with a name, and comes back from **File > Export to Code** and **Import from Code**
4. a dedicated server starts (`./gradlew runServer`)

## Outputs, dropdowns and several bottom pins

Declared like ports, in field initializers or the constructor; the editor draws them by itself.

```java
    private final OutputPort entered = output("entered", VariableType.WORLD_REF);  // pin on the left
    private final Choice shape = choice("shape", "cube", "sphere");                 // a dropdown; first is the default
    ...
    public MyNode() {
        super("my_node", NodeKind.EVENT);
        branchPins("enter", "leave");                                               // bottom pins, left to right
    }
```

- **Outputs** give out a value: set `entered.value()` while the node runs, and any port wired to it reads that. Not
  saved. `output(id, type, "enter")` ties one to a bottom pin: it's drawn at the bottom, right of that pin, with
  its own label (what that pin's nodes get, like Collision's Entered beside On Enter).
- **Ports on top**: `variablePort(id, type, true)` puts the pin on the top edge, right of the tree pin, labelled above
  it, so what feeds it comes from above (Set Variable's Value). Its row and value box stay on the node.
- **Choices** are saved as the option's place in the list: only add options at the end. Read `shape.selected()`.
- **Bottom pins**: a `CompositeNode` gets what's under each with `children(branch)`. Only nodes whose kind has children
  can have them.
- Names: `node.<mod>.<type>.output.<id>`, `.choice.<id>`, `.choice.<id>.<option>` and `.branch.<id>` in `en_us.json`.

## Events

Extend `EventNode` (kind `EVENT`: no top pin, so never under the Root). Its `poll(ai)` is called every tick the graph
runs; answer the bottom pin to run, or `-1`. Set outputs before answering: they're kept with the event until it runs.
`CollisionNode` is the example. `CustomEventNode` never fires by itself: it's a named piece of graph, and a Call Event made from it runs its nodes in
place, like a task (`CallEventNode`, which points at it with `AiNode#linked`; the Nodes panel lists one for each Custom
Event in the graph).

A port or output of type `VariableType.ANY` is a wildcard: any variable or output can be wired to it, and the value keeps
its own type (check `value.type()` before reading it).

## How a graph runs

Every tick the controller's `GraphRunner` runs the graph from its Root, as long as the controller is on, powered and
has controls:

- **Root** runs its children left to right, like a Sequence. When it's done (or one fails) the graph starts over on the
  next tick.
- **Sequence** (Flow) runs its children one after another: each must succeed before the next starts. It fails as soon as
  one fails.
- **Selector** (Flow) tries its children one after another until one succeeds: a failing one hands over to the next.
- **Tasks are leaves:** nothing goes under them. A task that finishes in a tick lets its parent go on in the same tick.
- A tick in which no node calls `holdStill` or `driveTo` holds still anyway, so the controls never stay where they were.
- Switching the controller off, losing power or being locked stops whatever is running (`onStop`); it starts at the Root
  again.
- A new graph (saved when the editor closes, or loaded with the world or a ship file) replaces the old one and starts
  from the Root. Running nodes of the old graph get `onStop`.
- The order of children is fixed when the graph is loaded: moving nodes on the canvas changes it once the graph is saved.
- **Events** (`EventNode`, palette category Events) are always on. When one fires, what's under that pin runs left to
  right, like a Sequence, **alongside** the main tree, which carries on. An event node firing again while its last one
  is still running waits its turn (at most 4 per event node, so one can't crowd out the others).
- **Only one thing moves the vehicle each tick:** events first (oldest first), then the main tree. Once something has
  called `holdStill` or `driveTo` in a tick, later calls that tick do nothing (`driveTo` answers `false`).
- **If** (Flow) has True and False bottom pins, each taking **one** node (connecting another replaces it; put a
  Sequence there for several). It looks at Condition every tick and runs that pin's node,
  answering what it does; if Condition changes while a node is running, that node is stopped and the other pin's
  starts. `oneChildPerPin()` in a node's constructor does this for any node.
- **Set** nodes (Set Number, Set World Ref...) change the variable wired into Variable while the graph runs; the saved
  graph keeps the value given in the editor.

## Adding a kind

`NodeKind` has `ROOT`, `COMPOSITE`, `TASK`, `EVENT` and `VARIABLE`. `ROOT` is only for the Root, which every graph makes by
itself, and `VARIABLE` only for variable nodes, which come from the Variables panel. Tasks have only a pin on top;
composites (extend `CompositeNode`, which gives them `children()`) have one on top and one at the bottom. A new kind is
three lines:

1. In `NodeKind`: `DECORATOR(true, true, true)`, with a comma between it and the one before. Whether it has a pin on
   top, whether it has one at the bottom, and whether its nodes are in the palette.
2. In `NodeText#color`: its color. Without one the mod won't compile.
3. In `en_us.json`: `gui.lost_in_the_sky.graph.category.decorator`, its heading in the palette.

## What works so far

The editor is still being built (plan: "AI graph editor" at the end of `TODO.md`). Keep this guide current.

| Part | State |
|---|---|
| Finding nodes, the Nodes panel, adding them to the canvas | Works |
| Variables, variable nodes, wiring them into ports | Works |
| Saving to files and codes | Works |
| Saved on the controller (when the editor closes) | Works |
| `execute`, `onStart`, `onStop` | Called by the execution engine (see How a graph runs) |
| Wiring the tree (top and bottom pins) | Works. Children run left to right. Tasks have no bottom pin |
| Moving and deleting nodes | Works |
| Outputs wired into ports, dropdowns, several bottom pins, events | Works (format version 6) |
| Decorators | Not yet |

Graphs from before tasks became leaves load with a task's children left unwired.

## Rules

1. **Never change a type** once anyone may have saved a graph with it.
2. **Nothing from `client`, and nothing from Minecraft,** in our nodes or anything else in `ai/graph`: a dedicated server loads it, and it's tested
   without the game. Whatever a node needs from the game goes through `AiContext`.
3. **No drawing code in a node.** If it has to look different, teach `NodeView` about it for every node.
4. **Keep it generic.** No looking for propellers, burners or wheels, so it works on ships, cars and boats alike.
5. **Drive every tick, and only in `execute`.** Not in `onStop`: whatever took over may already have acted this tick.
6. **Keep it cheap.** It runs every tick on every controller. Do slow work every 20 ticks and remember the answer.
7. **Nothing in the constructor but `super`.** One is made for the palette that never runs.

## Common mistakes

The log (`run/logs/latest.log`) says how many nodes were found, and why any were left out, on lines with `AI node` in
them.

| What you see | Likely reason |
|---|---|
| Not in the palette; log says it needs a public constructor | Add one, without parameters |
| Not in the palette; log says the type is taken | Another node has that type |
| Not in the palette; log says bad type | Capital letters, spaces or `-` in it, or it's too long |
| Not in the palette; log has another error | Its constructor threw that |
| Not in the palette; nothing in the log | It's `abstract`, doesn't extend `AiNode`, or its kind isn't listed |
| Title is `node.lost_in_the_sky...` | Its lines are missing from `en_us.json` |
| A port's label is `node.lost_in_the_sky...port...` | Its port line is missing from `en_us.json` |
| A variable won't wire into a port | It's the wrong type: the status bar says which type fits |
| "Needs a newer version of the mod" on import | The graph uses a node this game doesn't have |
| The wrong node has the type | Two have it. Ours win over other mods', then whichever class name comes first |
| Works once, then not again | It isn't reset in `onStart` |
| It's gone after reopening the editor | It was edited by someone out of reach, or the saved graph had a node this game doesn't have (the status bar says so on opening) |
