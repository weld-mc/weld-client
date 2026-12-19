package com.sjims.weldclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.sjims.weldclient.WeldClientHooks;
import net.minecraft.client.multiplayer.RegistryDataCollector;
import net.minecraft.core.RegistryAccess;
import org.spongepowered.asm.mixin.Mixin;

/**
 * The join's component update (format 3): a server's component that fails to apply would end in vanilla's
 * generic packet error. Instead Weld Client names the mod and item, leaves with that reason, and finishes the
 * update without the server's changes, so nothing is left half built.
 */
@Mixin(RegistryDataCollector.class)
abstract class RegistryDataCollectorMixin {
	@WrapMethod(method = "updateComponents")
	private static void weld$nameFailures(RegistryAccess.Frozen access, boolean local, Operation<Void> original) {
		try {
			original.call(access, local);
		} catch (RuntimeException e) {
			if (!WeldClientHooks.componentsFailed(e)) {
				throw e;
			}
			original.call(access, local);
		}
	}
}
