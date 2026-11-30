package com.reetro.lostinthesky.ai;

import static com.reetro.lostinthesky.ai.tree.Behaviors.once;
import static com.reetro.lostinthesky.ai.tree.Behaviors.selector;
import static com.reetro.lostinthesky.ai.tree.Behaviors.sequence;
import static com.reetro.lostinthesky.ai.tree.Behaviors.when;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.tree.Behavior;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceLocation;

/** The kinds of AI there are. To add one, register its tree here. */
public final class AiTypes {
    private static final Map<ResourceLocation, AiType> TYPES = new HashMap<>();

    /** Follows whoever told it to, or stays where it was told to. */
    public static final AiType COMPANION = register("companion", true, () -> selector(
            when(brain -> brain.orders.mode() == AiOrders.Mode.FOLLOW, AiBehaviors.goTo(AiBehaviors::followedPlayer)),
            when(brain -> brain.orders.mode() == AiOrders.Mode.STAY, AiBehaviors.goTo(AiBehaviors::stayPosition)),
            sequence(once(AiBehaviors::explainNoTarget), AiBehaviors.waitHere())));

    private AiTypes() {
    }

    private static AiType register(String name, boolean takesOrders, Supplier<Behavior<AiBrain>> task) {
        AiType type = new AiType(ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, name), takesOrders, task);
        TYPES.put(type.id(), type);
        return type;
    }

    /** The default if there's no such type. */
    static AiType byId(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? COMPANION : TYPES.getOrDefault(location, COMPANION);
    }
}
