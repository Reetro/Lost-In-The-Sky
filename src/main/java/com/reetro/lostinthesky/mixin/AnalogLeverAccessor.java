package com.reetro.lostinthesky.mixin;

import com.simibubi.create.content.redstone.analogLever.AnalogLeverBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Lets the AI set Create's Adjustable (Analog) Lever straight to a level ({@code ai/CreateControls}). Its own way is a
 * notch at a time, each one putting off the signal by 15 ticks, so a lever set every few ticks would never send any.
 */
@Mixin(AnalogLeverBlockEntity.class)
public interface AnalogLeverAccessor {
    @Accessor("state")
    void lostinthesky$setState(int state);

    /** Ticks until it tells its neighbours; at 1, it does next tick. */
    @Accessor("lastChange")
    void lostinthesky$setLastChange(int ticks);
}
