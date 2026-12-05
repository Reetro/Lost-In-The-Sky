package com.reetro.lostinthesky.ai.graph;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * One of a graph's variables. It has a field for every type a variable can be, and its {@link #type()} says which one
 * is used. A graph keeps them in an array ({@link GraphModel#variables()}); nodes connected to one keep its index.
 */
public final class GraphVariable {
    public static final int MAX_NAME = 32;
    public static final int MAX_STRING = 256;

    private String name;
    private final VariableType type;
    private boolean bool;
    private final Vector3d vector = new Vector3d();
    private double number;
    private String string = "";
    private WorldRef worldRef = WorldRef.NOTHING;

    public GraphVariable(String name, VariableType type) {
        this.name = name;
        this.type = type;
    }

    /** Not blank, at most {@link #MAX_NAME} characters, nothing invisible. */
    public static boolean validName(String name) {
        return !name.isBlank() && name.length() <= MAX_NAME && name.equals(name.strip())
                && name.chars().noneMatch(Character::isISOControl);
    }

    public String name() {
        return name;
    }

    /** Use {@link GraphModel#rename}, which keeps names apart. */
    void setName(String name) {
        this.name = name;
    }

    public VariableType type() {
        return type;
    }

    public boolean bool() {
        return bool;
    }

    public void setBool(boolean bool) {
        this.bool = bool;
    }

    public Vector3dc vector() {
        return vector;
    }

    /** Ignored unless all three are ordinary numbers. */
    public void setVector(double x, double y, double z) {
        if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)) {
            vector.set(x, y, z);
        }
    }

    public double number() {
        return number;
    }

    /** Ignored unless it's an ordinary number. */
    public void setNumber(double number) {
        if (Double.isFinite(number)) {
            this.number = number;
        }
    }

    public String string() {
        return string;
    }

    /** Cut to {@link #MAX_STRING} characters. */
    public void setString(String string) {
        this.string = string.length() > MAX_STRING ? string.substring(0, MAX_STRING) : string;
    }

    public WorldRef worldRef() {
        return worldRef;
    }

    public void setWorldRef(WorldRef worldRef) {
        this.worldRef = worldRef;
    }

    /** Takes the value of another of the same type. False, and nothing changed, if it's another type. */
    public boolean setValue(GraphVariable other) {
        if (other.type != type) {
            return false;
        }
        bool = other.bool;
        vector.set(other.vector);
        number = other.number;
        string = other.string;
        worldRef = other.worldRef;
        return true;
    }
}
