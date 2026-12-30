package com.reetro.lostinthesky.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Whether a shader pack is drawing the world (Iris, through its public API, found by reflection so Iris is never
 * needed). False when Iris isn't installed or its API can't be reached.
 */
final class ShaderPacks {
    private static final MethodHandle IN_USE = find();

    private ShaderPacks() {
    }

    private static MethodHandle find() {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance = api.getMethod("getInstance").invoke(null);
            return MethodHandles.publicLookup()
                    .findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class))
                    .bindTo(instance);
        } catch (Throwable missing) {
            return null;
        }
    }

    static boolean inUse() {
        if (IN_USE == null) {
            return false;
        }
        try {
            return (boolean) IN_USE.invokeExact();
        } catch (Throwable failed) {
            return false;
        }
    }
}
