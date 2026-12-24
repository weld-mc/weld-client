package com.sjims.weldclient.mixin;

import com.sjims.weldclient.ThrownItems;
import com.sjims.weldclient.WornThings;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A right-click with something to wear or to throw, that does nothing else, is done with: the server does it (WornThings, ThrownItems). */
@Mixin(Item.class)
public abstract class ItemWornMixin {
	@Inject(method = "use", at = @At("RETURN"), cancellable = true)
	private void weld$putOn(Level level, Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
		if (level.isClientSide() && cir.getReturnValue() == InteractionResult.PASS && !player.isSpectator()
			&& (WornThings.putsOn(player.getItemInHand(hand)) || ThrownItems.has(player.getItemInHand(hand)))) {
			cir.setReturnValue(InteractionResult.CONSUME);
		}
	}
}
