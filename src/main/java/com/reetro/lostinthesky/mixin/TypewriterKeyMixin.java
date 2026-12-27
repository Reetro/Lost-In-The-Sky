package com.reetro.lostinthesky.mixin;

import com.reetro.lostinthesky.ai.ControlGuard;
import dev.simulated_team.simulated.content.blocks.redstone.linked_typewriter.LinkedTypewriterBlockEntity;
import dev.simulated_team.simulated.content.blocks.redstone.linked_typewriter.LinkedTypewriterEntries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * A player's key presses on a Linked Typewriter that a switched-on AI controller has linked are dropped
 * ({@link ControlGuard}): the AI presses its keys itself, through the typewriter's entries, not through here. Catches a
 * player who was already typing when the AI was switched on.
 */
@Mixin(value = LinkedTypewriterBlockEntity.class, remap = false)
public abstract class TypewriterKeyMixin {
    @Inject(method = "onKeyInteraction", at = @At("HEAD"), cancellable = true)
    private void lostinthesky$aiHasIt(UUID player, LinkedTypewriterEntries.KeyboardEntry entry, int key, boolean pressed,
                                      CallbackInfo ci) {
        LinkedTypewriterBlockEntity self = (LinkedTypewriterBlockEntity) (Object) this;
        if (ControlGuard.guarded(self.getLevel(), self.getBlockPos())) {
            ci.cancel();
        }
    }
}
