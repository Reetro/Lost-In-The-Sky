package com.reetro.lostinthesky.ai.graph;

import com.reetro.lostinthesky.ai.tree.Status;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What every node inherits from. A node is a class that extends this (or another that does), isn't abstract and has a
 * public constructor without parameters: that's all it takes to be found and be in the palette.
 *
 * <p>Every graph has its own node objects, so a node can remember things in fields. They aren't saved.
 */
public abstract class AiNode {
    private final String type;
    private final NodeKind kind;
    private final List<VariablePort> ports = new ArrayList<>();
    private final List<OutputPort> outputs = new ArrayList<>();
    private final List<Choice> choices = new ArrayList<>();
    /** Its bottom pins, left to right; one with no name unless the node says otherwise. */
    private final List<String> branches = new ArrayList<>();
    /** The node above it in the tree, set by {@link GraphModel}. */
    @org.jetbrains.annotations.Nullable
    AiNode parent;
    /** Which of its parent's bottom pins it hangs from. */
    int parentBranch;
    /** The nodes under each of its bottom pins, left to right, as the running graph has them ({@link GraphRunner#load}). */
    List<List<AiNode>> branchChildren = List.of();
    /** Under its first bottom pin. */
    List<AiNode> children = List.of();
    private int x;
    private int y;
    private boolean running;

    /**
     * @param type saved in graphs and used for translations, so don't change it. Other mods put their id and a colon in
     *             front: {@code "theirmod:dance"}
     */
    protected AiNode(String type, NodeKind kind) {
        this.type = type;
        this.kind = kind;
        if (kind.hasChildren()) {
            branches.add("");
        }
    }

    /**
     * Gives it these bottom pins instead of one, left to right, such as If's {@code "true"} and {@code "false"}. Call it
     * in the constructor of a node whose kind has children.
     *
     * @param ids saved in graphs by their place, and used for their translations: never change or reorder them
     */
    protected final void branchPins(String... ids) {
        if (!kind.hasChildren() || ids.length == 0) {
            throw new IllegalStateException(type + " can't have bottom pins");
        }
        branches.clear();
        branches.addAll(List.of(ids));
    }

    /** Each of its bottom pins takes one node: connecting another replaces it. */
    private boolean oneEach;

    /** Makes each of its bottom pins take one node only (If): connecting another to a pin replaces the one there. */
    protected final void oneChildPerPin() {
        oneEach = true;
    }

    public final boolean takesOneChildPerPin() {
        return oneEach;
    }

    /** Its bottom pins' ids, left to right; empty if nothing can go under it. */
    public final List<String> branches() {
        return Collections.unmodifiableList(branches);
    }

    /**
     * Adds a pin on its left side that gives out a value, for other nodes' ports. Call it in a field initializer, as
     * {@code private final OutputPort entered = output("entered", VariableType.WORLD_REF);}
     *
     * @param id saved in graphs and used for its translation, so don't change it
     */
    protected final OutputPort output(String id, VariableType type) {
        OutputPort output = new OutputPort(id, type, null);
        outputs.add(output);
        return output;
    }

    /**
     * An output that goes with one of its bottom pins, drawn beside it: what that pin's nodes get, such as the entity
     * that entered for a Collision node's On Enter.
     *
     * @param branch the bottom pin's id, as given to {@link #branchPins}
     */
    protected final OutputPort output(String id, VariableType type, String branch) {
        OutputPort output = new OutputPort(id, type, branch);
        outputs.add(output);
        return output;
    }

    /** Which bottom pin an output goes with, or -1 if it's an ordinary one (or the pin doesn't exist). */
    public final int outputBranch(int output) {
        String branch = outputs.get(output).branch();
        return branch == null ? -1 : branches.indexOf(branch);
    }

    public final List<OutputPort> outputs() {
        return Collections.unmodifiableList(outputs);
    }

    /**
     * Adds a dropdown setting, such as a shape. The first option is the default. Call it in a field initializer.
     *
     * @param id saved in graphs and used for its translation, so don't change it; options are saved by their place
     */
    protected final Choice choice(String id, String... options) {
        Choice choice = new Choice(id, List.of(options));
        choices.add(choice);
        return choice;
    }

    public final List<Choice> choices() {
        return Collections.unmodifiableList(choices);
    }

    /**
     * Adds a port on its right side that a variable of this type plugs into. Call it in a field initializer, as
     * {@code private final VariablePort target = variablePort("target", VariableType.WORLD_REF);}
     *
     * @param id saved in graphs and used for its translation, so don't change it
     */
    protected final VariablePort variablePort(String id, VariableType type) {
        return variablePort(id, type, false);
    }

    /**
     * The same, with its pin on the node's top edge, right of the tree pin, instead of on its right side, so what feeds
     * it comes in from above. Its row (and value box) stays on the node.
     */
    protected final VariablePort variablePort(String id, VariableType type, boolean onTop) {
        VariablePort port = new VariablePort(id, type, onTop);
        ports.add(port);
        return port;
    }

    /** Its variable ports, top to bottom. */
    public final List<VariablePort> ports() {
        return Collections.unmodifiableList(ports);
    }

    // ---------------------------------------------------------------- what it does

    /**
     * Its logic. Called every game tick while it runs: from when the tree gets to it until it answers something other
     * than {@link Status#RUNNING} or something else takes over.
     */
    protected abstract Status execute(AiContext ai);

    /** Before the first {@link #execute} of a run: forget the last one here. */
    protected void onStart(AiContext ai) {
    }

    /**
     * After a run, whether it ended by itself or something else took over. That may already have acted this tick, so
     * don't drive the vehicle here.
     */
    protected void onStop(AiContext ai) {
    }

    /** For the execution engine: a tick of this node. */
    public final Status run(AiContext ai) {
        runs++;
        if (!running) {
            running = true;
            onStart(ai);
        }
        Status status = execute(ai);
        if (status != Status.RUNNING) {
            stop(ai);
        }
        return status;
    }

    /** For the execution engine: something else has taken over. Does nothing if it isn't running. */
    public final void stop(AiContext ai) {
        if (running) {
            running = false;
            onStop(ai);
        }
    }

    public final boolean isRunning() {
        return running;
    }

    private int runs;

    /**
     * How many ticks it has been run, ever (wrapping). For the editor's live view: a node that finishes within a tick
     * (Print, Set) is never caught running between ticks, but this still changes.
     */
    public final int runs() {
        return runs;
    }


    /** The nodes under one of another node's bottom pins, as the running graph has them; empty if there's no such pin. */
    protected static List<AiNode> childrenOf(AiNode node, int branch) {
        return branch >= 0 && branch < node.branchChildren.size() ? node.branchChildren.get(branch) : List.of();
    }

    /** A running node it runs that isn't under it (a Call's event's nodes), or null. For debugging. */
    @org.jetbrains.annotations.Nullable
    public AiNode runningInside() {
        return null;
    }

    /** The node under it that's running now, whichever bottom pin, or null. For debugging. */
    @org.jetbrains.annotations.Nullable
    public final AiNode runningChild() {
        AiNode inside = runningInside();
        if (inside != null) {
            return inside;
        }
        for (List<AiNode> branch : branchChildren) {
            for (AiNode child : branch) {
                if (child.running) {
                    return child;
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- what it is

    public final String type() {
        return type;
    }

    /**
     * Whether its type is in the Nodes panel. False for one that's only made another way (Call Event, made from its
     * event).
     */
    public boolean inPalette() {
        return true;
    }

    /** The title to show if it hasn't been given one: null for its type's name (Call Event shows its event's). */
    @org.jetbrains.annotations.Nullable
    public String shownTitle() {
        return null;
    }

    /** Another node it points at (a Call Event's event), set by {@link GraphModel#link}. Saved with the graph. */
    @org.jetbrains.annotations.Nullable
    AiNode link;

    @org.jetbrains.annotations.Nullable
    public final AiNode linked() {
        return link;
    }

    public static final int MAX_TITLE = 32;
    private String title = "";

    /** The title given to it in the editor (event nodes can be renamed), or empty for its type's own name. */
    public final String title() {
        return title;
    }

    /** Empty for its type's name. Trimmed, and cut to {@link #MAX_TITLE} characters; nothing invisible is kept. */
    public final void setTitle(String title) {
        String clean = title.strip().codePoints().filter(c -> !Character.isISOControl(c))
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
        this.title = clean.length() > MAX_TITLE ? clean.substring(0, MAX_TITLE).strip() : clean;
    }

    public final NodeKind kind() {
        return kind;
    }

    /** The middle of its top edge, so it doesn't shift when it gets wider. */
    public final int x() {
        return x;
    }

    /** Its top edge. */
    public final int y() {
        return y;
    }

    final void moveTo(int x, int y) {
        this.x = Math.clamp(x, -GraphFormat.MAX_POSITION, GraphFormat.MAX_POSITION);
        this.y = Math.clamp(y, -GraphFormat.MAX_POSITION, GraphFormat.MAX_POSITION);
    }
}
