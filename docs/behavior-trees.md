# Making a new AI type with a behavior tree

An **AI type** is what an AI Controller does with its vehicle. Each type is one behavior tree. This guide shows how to
add one. The code is in `src/main/java/com/reetro/lostinthesky/ai/`.

## The parts

| File | Job | Do you edit it? |
|---|---|---|
| `AiTypes` | The list of AI types | **Yes**, register your type here |
| `AiBehaviors` | Actions and destinations trees are made of | **Yes**, if you need new ones |
| `tree/Behaviors` | Building blocks: `selector`, `sequence`, ... | Rarely |
| `AiBrain` | Runs the tree; what every behavior is given | Rarely |
| `AiVehicle` | The body: controls, learning, driving. Decides nothing | Only for new abilities |
| `AiOrders` | What the player told it (mode, distance, position) | Only for new orders |

## How a tree works

The tree runs from the top **every game tick** (20 times a second). Each behavior answers with a `Status`:

- `SUCCESS`: done, or true
- `FAILURE`: can't, or doesn't apply
- `RUNNING`: still at it

### Building blocks

| Block | What it does | Use it for |
|---|---|---|
| `selector(a, b, c)` | Does the first one that doesn't fail | Priorities: most urgent first |
| `sequence(a, b, c)` | Does them in order until one fails or is running. Starts over every tick | "If this, and this, then that" |
| `steps(a, b, c)` | One after another, **remembering where it was** | Routes: go to A, then to B |
| `parallel(a, b)` | All of them every tick. Fails if any fails | Moving and shooting |
| `when(test, a)` | Does `a` only while the test is true | A branch with a condition |
| `condition(test)` | Succeeds or fails by the test | A check inside a sequence |
| `once(action)` | Does it and succeeds | Messages, setting something. Runs again each time the tree gets to it |
| `always(action)` | Does it every tick, always running | Something to keep doing |

### Ready-made behaviors (`AiBehaviors`)

| Behavior | What it does |
|---|---|
| `goTo(destination)` | Drives there, round obstacles. `RUNNING` on the way, `SUCCESS` while stopped there, `FAILURE` if the destination is null |
| `waitHere()` | Stops and stays up |
| `followedPlayer` | Destination: near the player it was told to follow. Null if they're gone or aboard |
| `stayPosition` | Destination: where it was told to stay |

### Handled for you

`AiBehaviors.root` wraps every type, so your tree only runs when the vehicle can be driven. Don't handle these yourself:

- not on a physics object, no power, or switched off: everything off
- locked with the Physics Staff: controls left as they are
- controls not learned yet: learns them
- no controls linked: waits

## Adding a type

The example is a **patrol**: it flies back and forth between two points around where it was told to stay.

### 1. Add what's missing to `AiBehaviors`

A destination is a method that takes the brain and returns a `Destination`, or null if there's nowhere to go:

```java
/** A point this far east of where it was told to stay. */
@Nullable
static Destination besideStayPosition(AiBrain brain, double east) {
    Vector3d position = brain.orders.stayPosition();
    if (position == null) {
        return null;
    }
    position.x += east;
    return new Destination(position, 4.0, position);
}
```

`Destination` takes three things:

- `position`: where the **controller block** should get to, in world coordinates
- `range`: how close, horizontally, is close enough
- `target`: where the red `/shippath` line ends

### 2. Register the type in `AiTypes`

```java
/** Goes back and forth over where it was told to stay, or follows a player. */
public static final AiType PATROL = register("patrol", true, () -> selector(
        when(brain -> brain.orders.mode() == AiOrders.Mode.FOLLOW, AiBehaviors.goTo(AiBehaviors::followedPlayer)),
        steps(
                AiBehaviors.goTo(brain -> AiBehaviors.besideStayPosition(brain, 30.0)),
                AiBehaviors.goTo(brain -> AiBehaviors.besideStayPosition(brain, -30.0))),
        AiBehaviors.waitHere()));
```

Also import `steps`:

```java
import static com.reetro.lostinthesky.ai.tree.Behaviors.steps;
```

`register` takes three things:

- **name**: saved in the world as `lost_in_the_sky:<name>`. Don't change it later: controllers with an unknown type
  go back to `COMPANION`.
- **takes orders**: `true` means it's off until a player gives it an order on the screen. `false` means it's always on
  and ignores Off, for things like enemy ships.
- **tree**: must be a `() -> ...` that builds a **new** tree. Every controller needs its own, because trees remember
  what they were doing.

Read it from the top: follow if told to follow; otherwise patrol; if there's nowhere to patrol, wait.

### 3. Give it to a controller

There's nothing in the GUI for choosing a type yet. Code does it:

```java
controller.setAiType(AiTypes.PATROL);
```

`controller` is the `AiControllerBlockEntity`. The type is saved with it. Changing it keeps its links, orders and what
it learned.

**To try it in game**, add this to `handleButton` in `AiControllerBlockEntity` for now, then press Stay Here. Remove it
when you're done:

```java
case BUTTON_STAY -> {
    setAiType(AiTypes.PATROL);
    brain.orders.stay(vehicle.controllerPosition());
}
```

Removing that line doesn't change controllers you already switched. Break and replace them, or set them back to
`AiTypes.COMPANION`.

### 4. Test it

1. Run `./gradlew runClient`.
2. Build a vehicle, power the controller, link the controls and let it learn.
3. Turn on `/shippath on`: it draws the route, or says why there isn't one.
4. Check each branch, and what happens when one takes over from another.

## Writing your own behavior

### Without memory

If it only needs the brain, a lambda is enough:

```java
static Behavior<AiBrain> holdWhenStuck() {
    return when(brain -> brain.vehicle.noWay(), waitHere());
}
```

### With memory

If it has to remember something, write a class. This one waits a number of ticks, then succeeds:

```java
package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.tree.Behavior;
import com.reetro.lostinthesky.ai.tree.Status;

/** Holds still for a while. */
final class WaitFor implements Behavior<AiBrain> {
    private final int ticks;
    private int waited;

    WaitFor(int ticks) {
        this.ticks = ticks;
    }

    @Override
    public Status tick(AiBrain brain) {
        brain.vehicle.holdStill();
        if (++waited < ticks) {
            return Status.RUNNING;
        }
        waited = 0;
        return Status.SUCCESS;
    }

    @Override
    public void stop(AiBrain brain) {
        waited = 0;
    }
}
```

Use it like any other: `steps(goTo(a), new WaitFor(100), goTo(b))`.

`stop` is called when the behavior was `RUNNING` and another branch took over. It isn't called when the behavior
succeeds or fails by itself, so reset there too, as above. Nothing a behavior remembers is saved with the world.

### What a behavior can use

| From the brain | What it is |
|---|---|
| `brain.level()` | The server level |
| `brain.pos()` | The controller's block position, **in Sable's plot, not where the ship is** |
| `brain.vehicle.controllerPosition()` | Where the controller really is in the world |
| `brain.vehicle.carries(player)` | Whether a player is aboard |
| `brain.vehicle.noWay()` | The last search found no way all the way there |
| `brain.vehicle.canMove()`, `canTurn()` | What its controls let it do |
| `brain.orders` | Mode, followed player, distance, stay position |
| `brain.explain("key")` | Shows `commands.lost_in_the_sky.shippath.<key>` to whoever has `/shippath` on. Add the text to `en_us.json` |
| `brain.changed()` | Call it after changing something that's saved |

## Rules

1. **Drive every tick.** One branch should call `goTo`, `waitHere`, `driveTo` or `holdStill` each tick. If none does,
   the controls stay where they were and the ship keeps going. End the top `selector` with `waitHere()`.
2. **Only drive once.** Don't put two `goTo`s in a `parallel`: they'd fight over the controls.
3. **Never touch controls in `stop`.** The new branch may have already set them this tick.
4. **Never share a tree.** Build it inside the `() -> ...`, never in a static field.
5. **Keep it generic.** Don't look for propellers, burners or wheels. Tell the vehicle where to go and let it work out
   how, so the type works on ships, cars and boats alike.
6. **Keep it cheap.** Trees run every tick for every controller. For slow work, such as searching for targets, do it
   every 20 ticks and remember the answer.

## Common mistakes

| What you see | Likely reason |
|---|---|
| Does nothing | It takes orders and it's Off, or it has no power (`/shippath on` says) |
| A lower branch never runs | A branch above it never fails. `always` and `waitHere` never do |
| Starts over instead of carrying on | Used `sequence` where `steps` was meant |
| Never gets to the next step | It can't reach the destination, or keeps moving, so `goTo` never succeeds. Check `noWay()` or use a larger range |
| Keeps flying after its task ended | No branch drove it: end with `waitHere()` |
| Two ships act as one | They share a tree or a behavior object |
| Back to following after a reload | The type's name changed, or it isn't registered |
