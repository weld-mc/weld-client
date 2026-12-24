package com.sjims.weldclient.mixin;

import com.sjims.weldclient.UsedBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The client works out itself what a piston moves. A vanilla block a mod keeps something in stays where it is on the server,
 * so it does here too: moved, it would be drawn where it isn't.
 */
@Mixin(PistonBaseBlock.class)
public abstract class PistonMixin {
	@Inject(method = "isPushable", at = @At("HEAD"), cancellable = true)
	private static void weld$leaveKept(BlockState state, Level level, BlockPos pos, Direction direction, boolean destroy, Direction piston,
			CallbackInfoReturnable<Boolean> cir) {
		if (UsedBlocks.keeps(state.getBlock())) {
			cir.setReturnValue(false);
		}
	}
}
