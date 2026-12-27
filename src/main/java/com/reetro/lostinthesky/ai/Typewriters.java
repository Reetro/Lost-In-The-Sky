package com.reetro.lostinthesky.ai;

import dev.simulated_team.simulated.content.blocks.redstone.linked_typewriter.LinkedTypewriterBlock;
import dev.simulated_team.simulated.content.blocks.redstone.linked_typewriter.LinkedTypewriterBlockEntity;
import dev.simulated_team.simulated.content.blocks.redstone.linked_typewriter.LinkedTypewriterEntries;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Simulated's Linked Typewriter as AI controls: each key bound on it sends a Create redstone link signal while it's held,
 * so each bound key is one on/off control. The AI holds a key down by activating its entry, as a player's key press
 * does; the typewriter's own tick sends it into the link network.
 */
final class Typewriters {
    private Typewriters() {
    }

    static boolean isTypewriter(BlockState state) {
        return state.getBlock() instanceof LinkedTypewriterBlock;
    }

    /**
     * The keys bound on the typewriter there, in order; empty if there's none. Keys bound to the same link frequency
     * send the same signal (a player's second key for the same thing), so only the first of them is a control.
     */
    static List<Integer> keys(Level level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof LinkedTypewriterBlockEntity typewriter)) {
            return List.of();
        }
        java.util.Map<Integer, LinkedTypewriterEntries.KeyboardEntry> map = typewriter.getTypewriterEntries().getKeyMap();
        java.util.Set<Object> seen = new java.util.HashSet<>();
        java.util.List<Integer> out = new java.util.ArrayList<>();
        for (int key : map.keySet().stream().sorted().toList()) {
            LinkedTypewriterEntries.KeyboardEntry entry = map.get(key);
            Object frequency = entry == null ? null : frequency(entry);
            if (frequency == null || seen.add(frequency)) {
                out.add(key);
            }
        }
        return out;
    }

    /** Which link frequency a key sends on, by its two items (an item and its components each). */
    private static String frequency(LinkedTypewriterEntries.KeyboardEntry entry) {
        return item(entry.getFirstAsItemStack()) + "|" + item(entry.getSecondAsItemStack());
    }

    private static String item(net.minecraft.world.item.ItemStack stack) {
        return stack.isEmpty() ? "-" : net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())
                + stack.getComponentsPatch().toString();
    }

    /** A key bound there now that's a control of its own (see {@link #keys}: not a second key for the same signal). */
    static boolean hasKey(Level level, BlockPos pos, int key) {
        return keys(level, pos).contains(key);
    }

    /** Holds the key down or lets it go. Returns whether it's down. */
    static boolean set(Level level, BlockPos pos, int key, boolean down) {
        if (!(level.getBlockEntity(pos) instanceof LinkedTypewriterBlockEntity typewriter)) {
            return false;
        }
        LinkedTypewriterEntries entries = typewriter.getTypewriterEntries();
        LinkedTypewriterEntries.KeyboardEntry entry = entries.getEntry(key);
        if (entry == null) {
            return false;
        }
        if (entry.isAlive() != down) {
            if (down) {
                entries.activateKey(key, typewriter);
            } else {
                entries.deactivateKey(key);
            }
        }
        return down;
    }

    /** The key is held down now (by the AI or a player), so its link is sending. */
    static boolean isDown(Level level, BlockPos pos, int key) {
        if (level.getBlockEntity(pos) instanceof LinkedTypewriterBlockEntity typewriter) {
            LinkedTypewriterEntries.KeyboardEntry entry = typewriter.getTypewriterEntries().getEntry(key);
            return entry != null && entry.isAlive();
        }
        return false;
    }

    /** A key's name for {@code /shipai}: its letter or digit, else its key code. */
    static String name(int key) {
        if (key > 32 && key < 127) {
            return "'" + (char) key + "'";
        }
        // Keys are GLFW key codes (what the typewriter records from the player's keyboard).
        return switch (key) {
            case 32 -> "space";
            case 256 -> "escape";
            case 257 -> "enter";
            case 258 -> "tab";
            case 259 -> "backspace";
            case 260 -> "insert";
            case 261 -> "delete";
            case 262 -> "right arrow";
            case 263 -> "left arrow";
            case 264 -> "down arrow";
            case 265 -> "up arrow";
            case 266 -> "page up";
            case 267 -> "page down";
            case 268 -> "home";
            case 269 -> "end";
            case 280 -> "caps lock";
            case 340 -> "left shift";
            case 341 -> "left ctrl";
            case 342 -> "left alt";
            case 344 -> "right shift";
            case 345 -> "right ctrl";
            case 346 -> "right alt";
            default -> key >= 290 && key <= 314 ? "F" + (key - 289)
                    : key >= 320 && key <= 329 ? "keypad " + (key - 320) : "key code " + key;
        };
    }
}
