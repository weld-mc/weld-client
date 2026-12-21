package com.sjims.weldclient.mixin;

import com.sjims.weldclient.UsedBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A modded block with a right-click hook takes the click on the client (UsedBlocks), whatever is held, as the
 * server's `use_item_on` runs the hook for it. {@code CONSUME}: no swing here, as the server sends it.
 */
@Mixin(BlockBehaviour.class)
public abstract class UseItemOnMixin {
	@Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
	private void weld$takeTheClick(ItemStack item, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
			BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
		if (level.isClientSide() && (Object) this instanceof Block block && UsedBlocks.has(block)) {
			cir.setReturnValue(InteractionResult.CONSUME);
		}
	}
}
