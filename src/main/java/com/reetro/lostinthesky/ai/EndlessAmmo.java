package com.reetro.lostinthesky.ai;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import rbasamoyai.createbigcannons.index.CBCBlocks;
import rbasamoyai.createbigcannons.index.CBCDataComponents;
import rbasamoyai.createbigcannons.munitions.autocannon.ammo_container.AutocannonAmmoContainerBlock;
import rbasamoyai.createbigcannons.munitions.autocannon.ammo_container.AutocannonAmmoContainerBlockEntity;
import rbasamoyai.createbigcannons.munitions.autocannon.ammo_container.AutocannonAmmoContainerItem;

/**
 * The Endless Ammo Container (2026-12-23, Justin): a Create Big Cannons autocannon ammo container that never runs out,
 * like CBC's creative one, but looking and named like CBC's normal one (its models, its name key, so Jade and other
 * tooltip mods say "Autocannon Ammo Container"), for AI ships (spawned ships' autocannons need one now, they no longer fire free rounds). CBC
 * asks the container item in a breech whether it's creative before taking a round ({@code pollItemFromContainer}), so
 * {@link EndlessItem} just says yes.
 * <p>
 * It never reaches a survival or adventure player as itself: broken as a block, dropped as an item (a broken breech
 * drops the container in it, so does a broken cannon) or found in such a player's inventory, it becomes a normal CBC
 * container holding a random amount, from one round up to full, of the ammo it was firing (and some of its tracers).
 */
@EventBusSubscriber(modid = "lost_in_the_sky")
public final class EndlessAmmo {
    private EndlessAmmo() {
    }

    /** CBC's container block with this mod's block entity type (CBC's own only takes CBC's blocks). */
    public static final class EndlessBlock extends AutocannonAmmoContainerBlock {
        public EndlessBlock(Properties properties) {
            super(properties);
        }

        /** Named as CBC's normal container (Jade and other tooltip mods, its screen), in every language. */
        @Override
        public String getDescriptionId() {
            return CBCBlocks.AUTOCANNON_AMMO_CONTAINER.get().getDescriptionId();
        }

        @Override
        public BlockEntityType<? extends AutocannonAmmoContainerBlockEntity> getBlockEntityType() {
            return AiBlocks.ENDLESS_AMMO_BE.get();
        }

        /**
         * A creative player breaking it filled gets it as an item, from CBC, still endless (2026-12-23, Justin fills
         * the block and breaks it to get the item): the drop happens inside, so it's let through.
         */
        @Override
        public BlockState playerWillDestroy(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos,
                BlockState state, net.minecraft.world.entity.player.Player player) {
            boolean before = CREATIVE_BREAK.get();
            CREATIVE_BREAK.set(player.isCreative());
            try {
                return super.playerWillDestroy(level, pos, state, player);
            } finally {
                CREATIVE_BREAK.set(before);
            }
        }

        /** Broken without creative: a normal container with some of its ammo. */
        @Override
        protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
            ItemStack stack = new ItemStack(this);
            BlockEntity entity = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
            if (entity != null) {
                stack.applyComponents(entity.collectComponents());
            }
            return List.of(toNormal(stack, params.getLevel().getRandom()));
        }
    }

    /** CBC's container item that's creative: rounds are copied out of it, never taken. */
    public static final class EndlessItem extends AutocannonAmmoContainerItem {
        public EndlessItem(EndlessBlock block, Item.Properties properties) {
            super(block, properties);
        }

        @Override
        public boolean isCreative() {
            return true;
        }

        /** Named as CBC's normal container, like the block. */
        @Override
        public String getDescriptionId() {
            return CBCBlocks.AUTOCANNON_AMMO_CONTAINER.get().getDescriptionId();
        }
    }

    /**
     * For {@code /spawnship}: a CBC creative ammo container there, as a block or in an autocannon breech, becomes an
     * endless one with the same ammo, tracers and tracer spacing (2026-12-23, Justin: ships are built with creative
     * containers, which a survival player could take; the endless one never reaches them as itself). True if it did.
     */
    static boolean replaceCreative(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        BlockEntity entity = level.getBlockEntity(pos);
        if (entity instanceof rbasamoyai.createbigcannons.cannons.autocannon.breech.AbstractAutocannonBreechBlockEntity breech) {
            ItemStack magazine = breech.getMagazine();
            if (magazine.getItem() instanceof AutocannonAmmoContainerItem item && item.isCreative() && !isEndless(magazine)) {
                breech.setMagazine(magazine.transmuteCopy(AiBlocks.ENDLESS_AMMO_ITEM.get(), 1));
                breech.setChanged();
                return true;
            }
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (!CBCBlocks.CREATIVE_AUTOCANNON_AMMO_CONTAINER.has(state) || !(entity instanceof AutocannonAmmoContainerBlockEntity creative)) {
            return false;
        }
        ItemStack ammo = creative.getMainAmmoStack().copy();
        ItemStack tracers = creative.getTracerStack().copy();
        int spacing = creative.getSpacing();
        BlockState endless = AiBlocks.ENDLESS_AMMO.get().defaultBlockState();
        for (var property : state.getProperties()) {
            endless = copy(state, endless, property);
        }
        level.setBlock(pos, endless, 3);
        if (level.getBlockEntity(pos) instanceof AutocannonAmmoContainerBlockEntity container) {
            container.setMainAmmoDirect(ammo);
            container.setTracersDirect(tracers);
            container.setSpacing(spacing);
            container.setChanged();
        }
        return true;
    }

    private static <T extends Comparable<T>> BlockState copy(BlockState from, BlockState to,
            net.minecraft.world.level.block.state.properties.Property<T> property) {
        return to.hasProperty(property) ? to.setValue(property, from.getValue(property)) : to;
    }

    /** A creative player is breaking an endless container right now: what it drops stays endless. */
    private static final ThreadLocal<Boolean> CREATIVE_BREAK = ThreadLocal.withInitial(() -> false);

    static boolean isEndless(ItemStack stack) {
        return stack.getItem() instanceof EndlessItem;
    }

    /**
     * A normal CBC autocannon ammo container with a random amount of what this endless one holds: 1 round to as many as
     * a normal one holds of it, and as many tracers again at most, never more than it holds in all. Its name is kept.
     */
    static ItemStack toNormal(ItemStack endless, RandomSource random) {
        ItemStack normal = CBCBlocks.AUTOCANNON_AMMO_CONTAINER.asStack();
        ItemStack ammo = AutocannonAmmoContainerItem.getMainAmmoStack(endless);
        ItemStack tracers = AutocannonAmmoContainerItem.getTracerAmmoStack(endless);
        int capacity = AutocannonAmmoContainerItem.getTypeOfContainer(endless).getCapacity();
        int main = 0;
        if (!ammo.isEmpty() && capacity > 0) {
            main = 1 + random.nextInt(Math.min(capacity, ammo.getMaxStackSize()));
            normal.set(CBCDataComponents.AMMO, ItemContainerContents.fromItems(List.of(ammo.copyWithCount(main))));
        }
        int room = Math.min(capacity - main, tracers.getMaxStackSize());
        if (!tracers.isEmpty() && room > 0) {
            int count = random.nextInt(room + 1);
            if (count > 0) {
                normal.set(CBCDataComponents.TRACERS, ItemContainerContents.fromItems(List.of(tracers.copyWithCount(count))));
            }
        }
        if (endless.has(CBCDataComponents.TRACER_SPACING)) {
            normal.set(CBCDataComponents.TRACER_SPACING, endless.get(CBCDataComponents.TRACER_SPACING));
        }
        if (endless.has(DataComponents.CUSTOM_NAME)) {
            normal.set(DataComponents.CUSTOM_NAME, endless.get(DataComponents.CUSTOM_NAME));
        }
        return normal;
    }

    /**
     * Dropped on the ground (a broken breech or cannon, a survival player throwing it): a normal one instead. Not when a
     * creative player broke it or threw it.
     */
    @SubscribeEvent
    public static void onItemDropped(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof ItemEntity item && isEndless(item.getItem())
                && !CREATIVE_BREAK.get() && !(item.getOwner() instanceof net.minecraft.world.entity.player.Player thrower && thrower.isCreative())) {
            item.setItem(toNormal(item.getItem(), event.getLevel().getRandom()));
        }
    }

    /** In a survival or adventure player's inventory (taken out of a breech by hand): a normal one, once a second. */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isCreative() || player.isSpectator()
                || player.tickCount % 20 != 0) {
            return;
        }
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (isEndless(stack)) {
                inventory.setItem(slot, toNormal(stack, player.getRandom()));
            }
        }
        if (isEndless(player.containerMenu.getCarried())) {
            player.containerMenu.setCarried(toNormal(player.containerMenu.getCarried(), player.getRandom()));
        }
    }
}
