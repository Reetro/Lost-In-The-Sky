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

    /** The keys bound on the typewriter there, in order; empty if there's none. */
    static List<Integer> keys(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof LinkedTypewriterBlockEntity typewriter) {
            return typewriter.getTypewriterEntries().getKeyMap().keySet().stream().sorted().toList();
        }
        return List.of();
    }

    /** A key bound there now. */
    static boolean hasKey(Level level, BlockPos pos, int key) {
        return level.getBlockEntity(pos) instanceof LinkedTypewriterBlockEntity typewriter
                && typewriter.getTypewriterEntries().getEntry(key) != null;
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
        return key > 32 && key < 127 ? "'" + (char) key + "'" : key == 32 ? "space" : "key " + key;
    }
}
