package com.sjims.weldclient.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.sjims.weldclient.WeldClient;

import net.minecraft.client.Options;

@Mixin(Options.class)
abstract class OptionsMixin {
	/** The options were saved (a key binding may have changed): Weld Client keeps the mods' keys too (bug K4). */
	@Inject(method = "save", at = @At("TAIL"))
	private void weldClient$saved(CallbackInfo ci) {
		WeldClient.onOptionsSaved();
	}
}
