package com.reetro.lostinthesky.client.graph;

import java.util.List;

/** Names to fill the editor with until there are real nodes and variables. Not translated: they won't stay. */
final class Placeholders {
    record Category(String name, int color, List<String> nodes) {
    }

    record Variable(String name, String type, int color) {
    }

    static final List<Category> NODES = List.of(
            new Category("Flow", 0xFF7C8598, List.of("Selector", "Sequence", "Parallel")),
            new Category("Decorators", 0xFF3F74C4, List.of("If", "Invert", "Cooldown", "Repeat", "Time Limit")),
            new Category("Tasks", 0xFF8A4FBF, List.of("Go To", "Follow Player", "Stay Here", "Hold Still", "Wait",
                    "Set Variable", "Find Player", "Emit Redstone")),
            new Category("Logic", 0xFF2C9A94, List.of("Get Variable", "Compare", "And", "Or", "Not", "Add", "Subtract",
                    "Multiply", "Divide", "Select", "Distance")),
            new Category("Sensors", 0xFFB8862B, List.of("Ship Position", "Ship Speed", "Owner", "Nearest Player")));

    static final List<Variable> VARIABLES = List.of(
            new Variable("Target", "Entity", 0xFF4FA3E0),
            new Variable("Home", "Position", 0xFFE0B84F),
            new Variable("Range", "Number", 0xFF6FCF6F),
            new Variable("Alarmed", "Yes/No", 0xFFD9534F));

    private Placeholders() {
    }
}
