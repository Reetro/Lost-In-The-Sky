package com.reetro.lostinthesky.client.graph;

import com.reetro.lostinthesky.ai.graph.GraphVariable;

/** Ways to set a World Ref, offered wherever one is edited. */
interface WorldRefActions {
    /** Hides the editor until the player right-clicks something in the world, which it's then set to. */
    void pick(GraphVariable value);

    /** A list of what's nearby, the player first, opened at that place on the screen. */
    void nearby(GraphVariable value, int screenX, int screenY);
}
