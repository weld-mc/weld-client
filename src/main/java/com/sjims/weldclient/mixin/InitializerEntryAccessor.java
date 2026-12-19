package com.sjims.weldclient.mixin;

import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.resources.ResourceKey;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** One entry of the initializer list (a package-private record): whose it is, and what it runs. */
@Mixin(targets = "net.minecraft.core.component.DataComponentInitializers$InitializerEntry")
public interface InitializerEntryAccessor {
	@Accessor("key")
	ResourceKey<?> weld$key();

	@Accessor("initializer")
	DataComponentInitializers.Initializer<?> weld$initializer();
}
