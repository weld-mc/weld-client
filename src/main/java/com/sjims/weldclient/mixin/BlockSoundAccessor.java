package com.sjims.weldclient.mixin;

import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Sets a finished block's sounds: a door's constructor takes its set's sounds over the ones it was given (format 19). */
@Mixin(BlockBehaviour.class)
public interface BlockSoundAccessor {
	@Mutable
	@Accessor("soundType")
	void weld$setSoundType(SoundType sounds);
}
