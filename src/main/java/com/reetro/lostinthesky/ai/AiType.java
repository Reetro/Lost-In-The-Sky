package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.ai.tree.Behavior;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceLocation;

/**
 * A kind of AI: what it does with its vehicle. The task only runs when the vehicle can be driven; see
 * {@link AiBehaviors#root} for what comes before it.
 *
 * @param id          saved with the controller, so don't change it
 * @param takesOrders does what it's told on the controller's screen, so it's off until someone does; otherwise it's
 *                    always on
 * @param task        builds the behavior tree, a new one for each controller
 */
public record AiType(ResourceLocation id, boolean takesOrders, Supplier<Behavior<AiBrain>> task) {
}
