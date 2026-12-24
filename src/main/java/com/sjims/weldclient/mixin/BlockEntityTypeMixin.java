package com.sjims.weldclient.mixin;

import com.sjims.weldclient.Signs;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A mod's sign holds its text as vanilla's do (Signs). */
@Mixin(BlockEntityType.class)
public abstract class BlockEntityTypeMixin {
	@Inject(method = "isValid", at = @At("RETURN"), cancellable = true)
	private void weld$sign(BlockState state, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValue() && Signs.accepts((BlockEntityType<?>) (Object) this, state.getBlock())) {
			cir.setReturnValue(true);
		}
	}
}
