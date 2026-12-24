package com.sjims.weldclient.mixin;

import com.sjims.weldclient.BlockCopies;
import net.minecraft.client.color.block.BlockColors;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The game colours grass and leaves by a list of blocks: a mod's copy is coloured as what it copies (format 19). */
@Mixin(BlockColors.class)
abstract class BlockColorsMixin {
	@Inject(method = "createDefault", at = @At("RETURN"))
	private static void weldClient$colourCopies(CallbackInfoReturnable<BlockColors> cir) {
		BlockColors colors = cir.getReturnValue();
		BlockCopies.made().forEach((copy, source) -> {
			var sources = colors.getTintSources(source.defaultBlockState());
			if (!sources.isEmpty()) {
				colors.register(sources, copy);
			}
		});
	}
}
