package com.reetro.lostinthesky.ai;

import com.reetro.lostinthesky.LostInTheSky;
import com.reetro.lostinthesky.client.AiLinkClient;
import com.reetro.lostinthesky.client.AiPathClient;
import com.reetro.lostinthesky.network.AiLinkModePayload;
import com.reetro.lostinthesky.network.SaveGraphPayload;
import com.reetro.lostinthesky.network.AiPathPayload;
import com.reetro.lostinthesky.network.CollisionShapePayload;
import com.reetro.lostinthesky.network.LiveGraphPayload;
import com.simibubi.create.api.stress.BlockStressValues;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Registrations for AI airships: the AI controller block, its block entity, menu, creative tab and link packets. */
public final class AiBlocks {
    /** Any wrench (Create's is in this tag). */
    public static final TagKey<net.minecraft.world.item.Item> WRENCHES =
            ItemTags.create(ResourceLocation.fromNamespaceAndPath("c", "tools/wrench"));
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(LostInTheSky.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(LostInTheSky.MODID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, LostInTheSky.MODID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, LostInTheSky.MODID);
    private static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, LostInTheSky.MODID);

    public static final DeferredBlock<AiControllerBlock> AI_CONTROLLER = BLOCKS.register("ai_controller",
            () -> new AiControllerBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_PINK)
                    .strength(3.0F, 6.0F)
                    .sound(SoundType.METAL)
                    .requiresCorrectToolForDrops()));

    public static final DeferredItem<BlockItem> AI_CONTROLLER_ITEM = ITEMS.registerSimpleBlockItem(AI_CONTROLLER, new Item.Properties());

    public static final DeferredBlock<AiSpeedControllerBlock> AI_SPEED_CONTROLLER = BLOCKS.register("ai_speed_controller",
            () -> new AiSpeedControllerBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.TERRACOTTA_YELLOW)
                    .strength(3.0F, 6.0F)
                    .sound(SoundType.METAL)
                    .requiresCorrectToolForDrops()));

    public static final DeferredItem<BlockItem> AI_SPEED_CONTROLLER_ITEM =
            ITEMS.registerSimpleBlockItem(AI_SPEED_CONTROLLER, new Item.Properties());

    public static final DeferredBlock<AiRedstoneEmitterBlock> AI_REDSTONE_EMITTER = BLOCKS.register("ai_redstone_emitter",
            () -> new AiRedstoneEmitterBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_RED)
                    .strength(3.0F, 6.0F)
                    .sound(SoundType.METAL)
                    .requiresCorrectToolForDrops()));

    public static final DeferredItem<BlockItem> AI_REDSTONE_EMITTER_ITEM =
            ITEMS.registerSimpleBlockItem(AI_REDSTONE_EMITTER, new Item.Properties());

    private static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, LostInTheSky.MODID);

    /** The AI controller an AI Remote is linked to: its dimension and (plot) position. */
    public static final DeferredHolder<net.minecraft.core.component.DataComponentType<?>,
            net.minecraft.core.component.DataComponentType<net.minecraft.core.GlobalPos>> REMOTE_LINK =
            COMPONENTS.registerComponentType("remote_link", builder -> builder
                    .persistent(net.minecraft.core.GlobalPos.CODEC)
                    .networkSynchronized(net.minecraft.core.GlobalPos.STREAM_CODEC));

    public static final DeferredItem<AiRemoteItem> AI_REMOTE = ITEMS.register("ai_remote",
            () -> new AiRemoteItem(new Item.Properties().stacksTo(1)));

    // The type is only read once it's registered, long after these suppliers run.
    @SuppressWarnings("DataFlowIssue") // the data fixer type is unused for mod block entities
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AiControllerBlockEntity>> AI_CONTROLLER_BE =
            BLOCK_ENTITIES.register("ai_controller", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new AiControllerBlockEntity(AiBlocks.AI_CONTROLLER_BE.get(), pos, state), AI_CONTROLLER.get()).build(null));

    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AiSpeedControllerBlockEntity>> AI_SPEED_CONTROLLER_BE =
            BLOCK_ENTITIES.register("ai_speed_controller", () -> BlockEntityType.Builder.of(
                    (pos, state) -> new AiSpeedControllerBlockEntity(AiBlocks.AI_SPEED_CONTROLLER_BE.get(), pos, state),
                    AI_SPEED_CONTROLLER.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<AiControllerMenu>> AI_CONTROLLER_MENU =
            MENUS.register("ai_controller", () -> IMenuTypeExtension.create(AiControllerMenu::new));

    /** The mod's creative tab. Add new items to {@code displayItems}. */
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.lost_in_the_sky"))
                    .icon(() -> AI_CONTROLLER_ITEM.get().getDefaultInstance())
                    .displayItems((parameters, output) -> {
                        output.accept(AI_CONTROLLER_ITEM.get());
                        output.accept(AI_SPEED_CONTROLLER_ITEM.get());
                        output.accept(AI_REDSTONE_EMITTER_ITEM.get());
                        output.accept(AI_REMOTE.get());
                    })
                    .build());

    private AiBlocks() {
    }

    /** Stress the controller puts on its shaft, per RPM. */
    private static final double CONTROLLER_STRESS = 4.0;

    public static void register(IEventBus modEventBus) {
        NodeScanner.register(modEventBus);
        // Worlds from before the rename.
        ResourceLocation oldId = ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "ship_brain");
        ResourceLocation newId = ResourceLocation.fromNamespaceAndPath(LostInTheSky.MODID, "ai_controller");
        BLOCKS.addAlias(oldId, newId);
        ITEMS.addAlias(oldId, newId);
        BLOCK_ENTITIES.addAlias(oldId, newId);
        modEventBus.addListener((FMLCommonSetupEvent event) -> event.enqueueWork(
                () -> BlockStressValues.IMPACTS.register(AI_CONTROLLER.get(), () -> CONTROLLER_STRESS)));
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        COMPONENTS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
        MENUS.register(modEventBus);
        TABS.register(modEventBus);
        modEventBus.addListener(AiBlocks::onRegisterPayloads);
    }

    public static boolean isWrench(ItemStack stack) {
        return stack.is(WRENCHES);
    }

    private static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(AiPathPayload.TYPE, AiPathPayload.STREAM_CODEC,
                (payload, context) -> AiPathClient.handle(payload));
        registrar.playToClient(CollisionShapePayload.TYPE, CollisionShapePayload.STREAM_CODEC,
                (payload, context) -> com.reetro.lostinthesky.client.CollisionShapeClient.handle(payload));
        registrar.playToClient(LiveGraphPayload.TYPE, LiveGraphPayload.STREAM_CODEC,
                (payload, context) -> com.reetro.lostinthesky.client.graph.GraphScreen.live(payload));
        registrar.playToServer(SaveGraphPayload.TYPE, SaveGraphPayload.STREAM_CODEC, GraphSaving::handle);
        registrar.playToClient(AiLinkModePayload.TYPE, AiLinkModePayload.STREAM_CODEC,
                // Only ever runs on the client; the class reference is resolved lazily.
                (payload, context) -> AiLinkClient.handle(payload));
    }
}
