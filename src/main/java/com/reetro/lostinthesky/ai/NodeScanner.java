package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.AiNode;
import com.reetro.lostinthesky.ai.graph.NodeTypes;
import com.reetro.lostinthesky.ai.graph.RootNode;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforgespi.language.ModFileScanData;
import org.objectweb.asm.Type;

/**
 * Finds every node there is: every class, in any mod, that inherits from {@link AiNode}, however far up. Goes by what
 * NeoForge noted about all classes when it read the mods, so only nodes get loaded.
 */
final class NodeScanner {
    private NodeScanner() {
    }

    static void register(IEventBus modEventBus) {
        modEventBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(NodeScanner::scan));
    }

    private static void scan() {
        Map<Type, List<Type>> children = new HashMap<>();
        for (ModFileScanData data : ModList.get().getAllScanData()) {
            for (ModFileScanData.ClassData found : data.getClasses()) {
                children.computeIfAbsent(found.parent(), parent -> new ArrayList<>()).add(found.clazz());
            }
        }
        List<Type> nodes = new ArrayList<>();
        collect(Type.getType(AiNode.class), children, nodes);
        // The same way round every time, in case two want the same type: ours first.
        String ours = LostInTheSky.class.getPackageName() + ".";
        nodes.sort((a, b) -> {
            int order = Boolean.compare(b.getClassName().startsWith(ours), a.getClassName().startsWith(ours));
            return order != 0 ? order : a.getClassName().compareTo(b.getClassName());
        });
        nodes.forEach(node -> add(node.getClassName()));
        LostInTheSky.LOGGER.info("Found {} AI nodes", NodeTypes.all().size());
    }

    private static void collect(Type parent, Map<Type, List<Type>> children, List<Type> nodes) {
        for (Type child : children.getOrDefault(parent, List.of())) {
            nodes.add(child);
            collect(child, children, nodes);
        }
    }

    /** One that can't be used is only left out: it may be another mod's. */
    private static void add(String name) {
        try {
            Class<?> found = Class.forName(name, true, NodeScanner.class.getClassLoader());
            if (Modifier.isAbstract(found.getModifiers()) || found == RootNode.class) {
                return;
            }
            Constructor<? extends AiNode> constructor = found.asSubclass(AiNode.class).getConstructor();
            NodeTypes.NodeType taken = NodeTypes.register(() -> create(constructor));
            if (taken != null) {
                LostInTheSky.LOGGER.error("AI node {} isn't used: type \"{}\" is taken", name, taken.type());
            }
        } catch (NoSuchMethodException e) {
            LostInTheSky.LOGGER.error("AI node {} isn't used: it needs a public constructor without parameters", name);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LostInTheSky.LOGGER.error("AI node {} isn't used", name, e);
        }
    }

    private static AiNode create(Constructor<? extends AiNode> constructor) {
        try {
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("couldn't make " + constructor.getDeclaringClass().getName(), e);
        }
    }
}
