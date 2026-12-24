package com.sjims.weldclient.mixin;

import com.sjims.weldclient.WornThings;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Something worn in an extra slot lets its player glide, as an elytra does (WornThings). */
@Mixin(Player.class)
public abstract class PlayerGlideMixin {
	@Inject(method = "canGlide", at = @At("RETURN"), cancellable = true)
	private void weld$glide(CallbackInfoReturnable<Boolean> cir) {
		Player me = (Player) (Object) this;
		if (!cir.getReturnValue() && WornThings.glides(me) && !me.getAbilities().flying && !me.onGround() && !me.isPassenger()
			&& !me.hasEffect(MobEffects.LEVITATION)) {
			cir.setReturnValue(true);
		}
	}
}
