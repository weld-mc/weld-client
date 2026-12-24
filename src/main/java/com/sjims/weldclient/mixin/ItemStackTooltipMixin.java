package com.sjims.weldclient.mixin;

import java.util.function.Consumer;

import com.sjims.weldclient.WornThings;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TooltipDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** What an item does while it's worn, after what it does in a hand or as armour (WornThings). */
@Mixin(ItemStack.class)
public abstract class ItemStackTooltipMixin {
	@Inject(method = "addAttributeTooltips", at = @At("TAIL"))
	private void weld$whenWorn(Consumer<Component> out, TooltipDisplay display, Player player, CallbackInfo ci) {
		WornThings.tooltip((ItemStack) (Object) this, player, out);
	}
}
