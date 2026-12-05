package com.reetro.lostinthesky.ai.graph;

import java.util.List;

/**
 * A setting on a node picked from a dropdown, such as a Collision node's shape. Saved with the graph as the option's
 * place in the list, so only add options at the end.
 *
 * <p>Made with {@code choice(id, options...)} in a node's field initializer. The first option is the default.
 */
public final class Choice {
    private final String id;
    private final List<String> options;
    private int selected;

    Choice(String id, List<String> options) {
        if (options.isEmpty()) {
            throw new IllegalArgumentException("a choice needs options");
        }
        this.id = id;
        this.options = List.copyOf(options);
    }

    /** Saved and used for its translation: never change it. */
    public String id() {
        return id;
    }

    /** Ids of the options, each saved by its place here and used for its translation. */
    public List<String> options() {
        return options;
    }

    /** The picked option's place in {@link #options()}. */
    public int selected() {
        return selected;
    }

    public String selectedOption() {
        return options.get(selected);
    }

    /** Ignored if there's no such option. */
    public void select(int option) {
        if (option >= 0 && option < options.size()) {
            selected = option;
        }
    }
}
