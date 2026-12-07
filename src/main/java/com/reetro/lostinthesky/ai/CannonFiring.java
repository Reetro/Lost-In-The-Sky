package com.reetro.lostinthesky.ai;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlock;
import rbasamoyai.createbigcannons.cannon_control.fixed_cannon_mount.FixedCannonMountBlock;

/**
 * Fires Create Big Cannons cannons as redstone on the mount's fire face would: while a mount is firing here, the mixins
 * ({@code CannonMountFireMixin}, {@code FixedCannonMountFireMixin}) make its fire face read as fully powered, and the
 * mount is told to look at its redstone again, so it does whatever it does for real redstone: a big cannon fires once
 * each time it comes on, an autocannon keeps firing while it's on. A linked mount's assembly face reads as powered too
 * ({@link #hold}), so its cannon stays assembled: the cannon is only assembled while that face is powered, and only an
 * assembled cannon fires.
 */
public final class CannonFiring {
    /** Mounts firing now, per level. */
    private static final Map<Level, Set<BlockPos>> FIRING = Collections.synchronizedMap(new WeakHashMap<>());
    /**
     * Mounts linked to an AI Controller, per level: their assembly face reads as powered, so their cannon stays assembled
     * (a mount only keeps its cannon assembled while that face is powered).
     */
    private static final Map<Level, Set<BlockPos>> HELD = Collections.synchronizedMap(new WeakHashMap<>());
    /** Mounts on ships spawned by {@code /spawnship}, per level: their autocannons drop no spent casings. */
    private static final Map<Level, Set<BlockPos>> NO_CASINGS = Collections.synchronizedMap(new WeakHashMap<>());

    private CannonFiring() {
    }

    static boolean isMount(BlockState state) {
        return state.getBlock() instanceof CannonMountBlock || state.getBlock() instanceof FixedCannonMountBlock;
    }

    /** For the mixins: an AI Controller keeps the mount there assembled. */
    public static boolean isHeld(Level level, BlockPos pos) {
        Set<BlockPos> held = HELD.get(level);
        return held != null && held.contains(pos);
    }

    /**
     * Keeps a linked mount's cannon assembled (or lets it go: it disassembles, as when a lever on its assembly face goes
     * off), then has the mount look at its redstone again.
     */
    static void hold(Level level, BlockPos pos, boolean held) {
        if (level.isClientSide()) {
            return;
        }
        Set<BlockPos> set = HELD.computeIfAbsent(level, l -> new java.util.HashSet<>());
        boolean changed = held ? set.add(pos.immutable()) : set.remove(pos);
        BlockState state = level.getBlockState(pos);
        // A mount only notices when its block ticks, so it's asked to look again (once a second, from the controller) for
        // as long as what its blockstate remembers isn't what we want: a tick asked for once can be lost (a spawned
        // ship's chunks may not tick yet), and a mount assembled before a restart with the controller off was never held.
        if (isMount(state) && (changed || assemblyPowered(state) != held)) {
            level.scheduleTick(pos, state.getBlock(), 1);
        }
    }

    /** The mount's blockstate says its assembly face is powered. */
    private static boolean assemblyPowered(BlockState state) {
        for (var property : state.getProperties()) {
            if (property.getName().equals("assembly_powered") && property.getValueClass() == Boolean.class) {
                return (Boolean) state.getValue(property);
            }
        }
        return false;
    }

    /**
     * {@link #hold} without touching the block: for while chunks are loading, where looking at a block in another chunk
     * could load it there and then. The mount sees its assembly face powered whenever it next looks.
     */
    static void holdQuietly(Level level, BlockPos pos) {
        if (!level.isClientSide()) {
            HELD.computeIfAbsent(level, l -> new java.util.HashSet<>()).add(pos.immutable());
        }
    }

    /**
     * Whether the autocannon on this mount drops spent casings: not on ships spawned by {@code /spawnship} (enemy
     * ships would litter the ground), as on players' own ships. Kept by the controller once a second and after loading.
     */
    static void dropCasings(Level level, BlockPos pos, boolean drop) {
        if (level.isClientSide()) {
            return;
        }
        Set<BlockPos> set = NO_CASINGS.computeIfAbsent(level, l -> new java.util.HashSet<>());
        if (drop) {
            set.remove(pos);
        } else {
            set.add(pos.immutable());
        }
    }

    /** The round spawned ships' autocannons fire, made once. */
    private static net.minecraft.world.item.ItemStack freeRound;

    /**
     * For the mixin: the round a spawned ship's autocannon fires instead of taking one from an ammo box, so it needs
     * none, and any it has is never used: an armour-piercing autocannon cartridge. Null for any other cannon, which uses
     * its ammo as usual.
     */
    @org.jetbrains.annotations.Nullable
    public static net.minecraft.world.item.ItemStack freeRound(Level level, BlockPos pos) {
        if (!noCasings(level, pos)) {
            return null;
        }
        if (freeRound == null) {
            freeRound = defaultRound();
        }
        return freeRound.isEmpty() ? null : freeRound.copy();
    }

    /** An armour-piercing autocannon cartridge, or empty if CBC hasn't got those items. */
    private static net.minecraft.world.item.ItemStack defaultRound() {
        var items = net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var cartridge = items.getOptional(net.minecraft.resources.ResourceLocation.parse("createbigcannons:autocannon_cartridge"));
        var shell = items.getOptional(net.minecraft.resources.ResourceLocation.parse("createbigcannons:ap_autocannon_round"));
        if (cartridge.isEmpty() || shell.isEmpty()) {
            return net.minecraft.world.item.ItemStack.EMPTY;
        }
        net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(cartridge.get());
        rbasamoyai.createbigcannons.munitions.autocannon.AutocannonCartridgeItem.writeProjectile(
                new net.minecraft.world.item.ItemStack(shell.get()), stack);
        return stack;
    }

    /** For the mixin: the cannon on this mount drops no spent casings. */
    public static boolean noCasings(Level level, BlockPos pos) {
        Set<BlockPos> set = NO_CASINGS.get(level);
        return set != null && set.contains(pos);
    }

    /** For the mixins: the AI is firing the mount there. */
    public static boolean isFiring(Level level, BlockPos pos) {
        Set<BlockPos> firing = FIRING.get(level);
        return firing != null && firing.contains(pos);
    }

    /** A cannon is assembled on the mount there (a fixed mount, which isn't checked, counts as yes). */
    static boolean hasCannon(Level level, BlockPos pos) {
        return !(level.getBlockEntity(pos) instanceof rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlockEntity mount)
                || mount.isRunning();
    }

    /** What a linked cannon's block is doing, for {@code /shipai}. */
    static String describe(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return "not loaded";
        }
        BlockState state = level.getBlockState(pos);
        String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        StringBuilder text = new StringBuilder(name);
        if (state.getBlock() instanceof CannonMountBlock) {
            text.append(", fire face ").append(state.getValue(CannonMountBlock.FIRE_POWERED) ? "on" : "off")
                    .append(", assembly face ").append(state.getValue(CannonMountBlock.ASSEMBLY_POWERED) ? "on" : "off");
            if (level.getBlockEntity(pos) instanceof rbasamoyai.createbigcannons.cannon_control.cannon_mount.CannonMountBlockEntity mount) {
                text.append(", cannon assembled ").append(mount.isRunning());
            }
        } else if (state.getBlock() instanceof FixedCannonMountBlock) {
            text.append(", fire face ").append(state.getValue(FixedCannonMountBlock.FIRE_POWERED) ? "on" : "off")
                    .append(", assembly face ").append(state.getValue(FixedCannonMountBlock.ASSEMBLY_POWERED) ? "on" : "off");
        }
        text.append(", AI holding ").append(isHeld(level, pos)).append(", AI firing ").append(isFiring(level, pos));
        return text.toString();
    }

    /** Fire face on (it fires) or off, then has the mount look at its redstone again on its next tick. */
    static void fire(Level level, BlockPos pos, boolean on) {
        if (level.isClientSide()) {
            return;
        }
        Set<BlockPos> firing = FIRING.computeIfAbsent(level, l -> new java.util.HashSet<>());
        boolean changed = on ? firing.add(pos.immutable()) : firing.remove(pos);
        BlockState state = level.getBlockState(pos);
        if (changed && isMount(state)) {
            // What a neighbour's redstone changing does: the mount reads its faces on its next block tick.
            level.scheduleTick(pos, state.getBlock(), 1);
        }
    }
}
