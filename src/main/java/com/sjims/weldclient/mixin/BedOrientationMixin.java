package com.sjims.weldclient.mixin;

import com.sjims.weldclient.OwnBlock;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Who sleeps on a mod's block lies with their head to its front: the game only looks at its own beds. */
@Mixin(LivingEntity.class)
public abstract class BedOrientationMixin {
	@Inject(method = "getBedOrientation", at = @At("RETURN"), cancellable = true)
	private void weld$ownBed(CallbackInfoReturnable<Direction> cir) {
		if (cir.getReturnValue() == null) {
			LivingEntity self = (LivingEntity) (Object) this;
			self.getSleepingPos().map(pos -> OwnBlock.front(self.level().getBlockState(pos))).ifPresent(cir::setReturnValue);
		}
	}
}
