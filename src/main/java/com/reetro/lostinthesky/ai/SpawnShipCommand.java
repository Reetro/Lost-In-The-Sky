package com.reetro.lostinthesky.ai;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.ai.graph.GraphFormat;
import dev.ryanhcode.sable.api.command.SableCommandHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.jetbrains.annotations.Nullable;

/**
 * {@code /spawnship <schematic> <graph> [position]} (op): spawns a ship from a Create schematic as a Sable sub-level,
 * gives every AI Controller on it the graph and switches them on. Placed like Sable's own {@code /sable spawn schematic}.
 * <p>
 * Each name is looked up in the game folder first ({@code <game folder>/schematics/<name>.nbt},
 * {@code <game folder>/lost_in_the_sky/graphs/<name>.skyai}, where the Schematic and Quill and the graph editor save),
 * then in the mod and datapacks ({@code data/<namespace>/lost_in_the_sky/ships/<name>.nbt} and
 * {@code data/<namespace>/lost_in_the_sky/ship_graphs/<name>.skyai}), named {@code namespace:name}; a name without a
 * namespace is this mod's. So ships and graphs can ship inside the mod jar and modpacks can add or replace them.
 */
@EventBusSubscriber(modid = LostInTheSky.MODID)
public final class SpawnShipCommand {
    private static final String SCHEMATIC = ".nbt";
    /** Where ships and their graphs are in the mod and datapacks, under {@code data/<namespace>/}. */
    private static final String SHIP_RESOURCES = LostInTheSky.MODID + "/ships";
    private static final String GRAPH_RESOURCES = LostInTheSky.MODID + "/ship_graphs";
    /** Schematics bigger than this aren't read. */
    private static final long MAX_SCHEMATIC_BYTES = 64L * 1024 * 1024;

    private SpawnShipCommand() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("spawnship").requires(source -> source.hasPermission(2))
                .then(Commands.argument("schematic", StringArgumentType.string()).suggests(names(SpawnShipCommand::schematics, SHIP_RESOURCES, SCHEMATIC))
                        .then(Commands.argument("graph", StringArgumentType.string()).suggests(names(SpawnShipCommand::graphs, GRAPH_RESOURCES, GraphFormat.EXTENSION))
                                .executes(context -> spawn(context, context.getSource().getPosition()))
                                .then(Commands.argument("position", Vec3Argument.vec3())
                                        .executes(context -> spawn(context, Vec3Argument.getVec3(context, "position")))))));
    }

    private static Path schematics(MinecraftServer server) {
        return server.getServerDirectory().resolve("schematics");
    }

    private static Path graphs(MinecraftServer server) {
        return server.getServerDirectory().resolve(LostInTheSky.MODID).resolve("graphs");
    }

    /** The files in a folder with that extension, without it. */
    private static List<String> list(Path folder, String extension) {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(Files::isRegularFile).map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith(extension))
                    .map(name -> name.substring(0, name.length() - extension.length())).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** The ones in the mod and datapacks in that folder, as {@code namespace:name}. */
    private static Map<String, ResourceLocation> resources(MinecraftServer server, String folder, String extension) {
        Map<String, ResourceLocation> found = new TreeMap<>();
        for (ResourceLocation location : server.getResourceManager()
                .listResources(folder, location -> location.getPath().endsWith(extension)).keySet()) {
            String path = location.getPath();
            String name = path.substring(folder.length() + 1, path.length() - extension.length());
            found.put(location.getNamespace() + ":" + name, location);
        }
        return found;
    }

    /** Game folder names first, then the mod's and datapacks'. Quoted, since names may have spaces or colons. */
    private static SuggestionProvider<CommandSourceStack> names(java.util.function.Function<MinecraftServer, Path> folder,
                                                                String resources, String extension) {
        return (context, builder) -> {
            MinecraftServer server = context.getSource().getServer();
            List<String> all = new ArrayList<>(list(folder.apply(server), extension));
            all.addAll(resources(server, resources, extension).keySet());
            return SharedSuggestionProvider.suggest(all.stream().map(StringArgumentType::escapeIfRequired), builder);
        };
    }

    /** That file in that folder, if it's one of the files listed there (so no "../" tricks). */
    private static Path file(Path folder, String name, String extension) {
        return list(folder, extension).contains(name) ? folder.resolve(name + extension) : null;
    }

    /**
     * The bytes of that name: the game folder's file, else the mod's or a datapack's ({@code namespace:name}, no
     * namespace = this mod's), at most {@code max} bytes. Null if there's none.
     */
    @Nullable
    private static byte[] read(MinecraftServer server, Path folder, String resources, String name, String extension,
                               long max) throws IOException {
        Path file = file(folder, name, extension);
        if (file != null) {
            if (Files.size(file) > max) {
                throw new IOException("too big");
            }
            return Files.readAllBytes(file);
        }
        String key = name.contains(":") ? name : LostInTheSky.MODID + ":" + name;
        ResourceLocation location = resources(server, resources, extension).get(key);
        if (location == null) {
            return null;
        }
        try (InputStream in = server.getResourceManager().getResourceOrThrow(location).open()) {
            byte[] bytes = in.readNBytes((int) Math.min(max + 1, Integer.MAX_VALUE - 8));
            if (bytes.length > max) {
                throw new IOException("too big");
            }
            return bytes;
        }
    }

    private static int spawn(CommandContext<CommandSourceStack> context, Vec3 position) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        ServerLevel level = source.getLevel();
        String schematicName = StringArgumentType.getString(context, "schematic");
        String graphName = StringArgumentType.getString(context, "graph");

        byte[] graph;
        StructureTemplate template = new StructureTemplate();
        try {
            byte[] schematic = read(server, schematics(server), SHIP_RESOURCES, schematicName, SCHEMATIC, MAX_SCHEMATIC_BYTES);
            if (schematic == null) {
                source.sendFailure(Component.literal("No schematic called \"" + schematicName + "\" in " + schematics(server)
                        + " or data/<namespace>/" + SHIP_RESOURCES));
                return 0;
            }
            graph = read(server, graphs(server), GRAPH_RESOURCES, graphName, GraphFormat.EXTENSION, GraphFormat.MAX_BYTES);
            if (graph == null) {
                source.sendFailure(Component.literal("No graph called \"" + graphName + "\" in " + graphs(server)
                        + " or data/<namespace>/" + GRAPH_RESOURCES));
                return 0;
            }
            GraphFormat.read(graph); // readable here, or nothing is spawned
            CompoundTag tag = NbtIo.readCompressed(new ByteArrayInputStream(schematic), NbtAccounter.create(512L * 1024 * 1024));
            template.load(level.holderLookup(Registries.BLOCK), tag);
        } catch (Exception e) {
            source.sendFailure(Component.literal("Couldn't read it: " + e.getMessage()));
            return 0;
        }
        if (template.getSize().getX() <= 0) {
            source.sendFailure(Component.literal("The schematic \"" + schematicName + "\" is empty"));
            return 0;
        }

        // As Sable's /sable spawn schematic does it: a new sub-level there, with the schematic placed in its plot.
        ServerSubLevelContainer container;
        try {
            container = SableCommandHelper.requireSubLevelContainer(context);
        } catch (Exception e) {
            source.sendFailure(Component.literal("Ships can't be spawned here"));
            return 0;
        }
        Pose3d pose = new Pose3d();
        pose.position().set(position.x, position.y, position.z);
        SubLevel ship = container.allocateNewSubLevel(pose);
        LevelPlot plot = ship.getPlot();
        ChunkPos center = plot.getCenterChunk();
        BoundingBox box = template.getBoundingBox(BlockPos.ZERO, Rotation.NONE, BlockPos.ZERO, Mirror.NONE);
        for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++) {
            for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) {
                plot.newEmptyChunk(new ChunkPos(center.x + x, center.z + z));
            }
        }
        template.placeInWorld(plot.getEmbeddedLevelAccessor(), BlockPos.ZERO, BlockPos.ZERO, new StructurePlaceSettings(),
                RandomSource.create(), 3);
        ship.updateLastPose();
        ship.logicalPose().position().set(position.x, position.y, position.z);

        // Every AI Controller on it gets the graph and is switched on; creative ammo containers become endless ones.
        List<AiControllerBlockEntity> controllers = new ArrayList<>();
        List<BlockPos> ammo = new ArrayList<>();
        var bounds = plot.getBoundingBox();
        for (BlockPos pos : BlockPos.betweenClosed(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(),
                bounds.maxZ())) {
            var entity = level.getBlockEntity(pos);
            if (entity instanceof AiControllerBlockEntity controller) {
                controllers.add(controller);
            } else if (entity != null) {
                ammo.add(pos.immutable());
            }
        }
        for (BlockPos pos : ammo) {
            EndlessAmmo.replaceCreative(level, pos);
        }
        for (AiControllerBlockEntity controller : controllers) {
            controller.setGraph(graph);
            controller.brain().setEnabled(true);
            controller.setSpawned(true); // an enemy ship: its autocannons drop no spent casings
            controller.setChanged();
            controller.sendData(); // clients keep players off its controls while it's on
        }
        int count = controllers.size();
        // What a controller learned is saved with the ship only once it has finished testing its controls.
        boolean untested = controllers.stream().anyMatch(controller -> controller.vehicle().needsToLearn());
        source.sendSuccess(() -> Component.literal("Spawned \"" + schematicName + "\""
                + (count == 0 ? ", but it has no AI Controller to run \"" + graphName + "\""
                : " with \"" + graphName + "\" on " + count + " AI Controller" + (count == 1 ? "" : "s"))
                + (untested ? ". It hasn't learned its controls yet, so it tests them first: save the schematic after a"
                + " controller has finished testing and spawned ships skip it" : "")), true);
        return 1;
    }
}
