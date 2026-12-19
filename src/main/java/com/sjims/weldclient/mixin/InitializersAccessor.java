package com.sjims.weldclient.mixin;

import java.util.List;
import net.minecraft.core.component.DataComponentInitializers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The game's list of component initializers, so a modded item can replay its copy's (see ComponentCopy). */
@Mixin(DataComponentInitializers.class)
public interface InitializersAccessor {
	@Accessor("initializers")
	List<Object> weld$initializers();
}
