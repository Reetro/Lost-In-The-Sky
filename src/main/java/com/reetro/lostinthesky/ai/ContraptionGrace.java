package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.world.entity.Entity;

/**
 * Contraptions (propeller blades, mounted cannons) that have just loaded and can't find their bearing or mount yet: on
 * a Sable ship the ship's blocks may load a moment after them. Create (and Create Big Cannons) would delete or take
 * them apart at once and they'd be lost; for {@link #GRACE_TICKS} after loading they wait instead. After that, it's
 * Create's own rule again (the bearing really is gone).
 */
public final class ContraptionGrace {
    static final int GRACE_TICKS = 200;
    /** Each one waiting is logged once. */
    private static final Set<Entity> LOGGED = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private ContraptionGrace() {
    }

    /** True if it should wait rather than be removed: on the server, within its first {@link #GRACE_TICKS}. */
    public static boolean waiting(Entity entity) {
        if (entity.level().isClientSide() || entity.tickCount >= GRACE_TICKS) {
            return false;
        }
        if (LOGGED.add(entity)) {
            LostInTheSky.LOGGER.info("[Ship AI] {} at {} can't find its bearing or mount yet; waiting for it to load instead of removing it",
                    entity.getType().toShortString(), entity.blockPosition());
        }
        return true;
    }
}
