package com.sjims.weldclient.mixin;

import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Sets an attribute's range, which a server's mods may have changed (format 14). */
@Mixin(RangedAttribute.class)
public interface RangedAttributeAccessor {
	@Mutable
	@Accessor("minValue")
	void weld$setMinValue(double value);

	@Mutable
	@Accessor("maxValue")
	void weld$setMaxValue(double value);
}
