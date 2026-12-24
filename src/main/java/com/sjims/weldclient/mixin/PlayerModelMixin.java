package com.sjims.weldclient.mixin;

import com.sjims.weldclient.Seen;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Who carries a block or a creature has both arms around it (Seen). */
@Mixin(PlayerModel.class)
public abstract class PlayerModelMixin {
	@Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("TAIL"))
	private void weld$carry(AvatarRenderState state, CallbackInfo ci) {
		if (Seen.armsFull(state)) {
			PlayerModel me = (PlayerModel) (Object) this;
			me.rightArm.xRot = -0.9F;
			me.rightArm.yRot = -0.1F;
			me.rightArm.zRot = 0F;
			me.leftArm.xRot = -0.9F;
			me.leftArm.yRot = 0.1F;
			me.leftArm.zRot = 0F;
		}
	}
}
