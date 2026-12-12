package com.sjims.weldclient.mixin;

import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Sets whether a block needs the right tool, both ways: Minecraft's own setter only turns it on, and a
 * modded block copies its settings from a vanilla block that may need one when the modded block doesn't.
 */
@Mixin(BlockBehaviour.Properties.class)
public interface PropertiesAccessor {
	@Accessor("requiresCorrectToolForDrops")
	void weld$setRequiresCorrectToolForDrops(boolean value);
}
