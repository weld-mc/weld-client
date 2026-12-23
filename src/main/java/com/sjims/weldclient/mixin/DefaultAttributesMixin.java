package com.sjims.weldclient.mixin;

import com.sjims.weldclient.WeldMobs;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Vanilla's list of what each kind of mob starts with is fixed; mods' mobs have their own ({@link WeldMobs}). */
@Mixin(DefaultAttributes.class)
abstract class DefaultAttributesMixin {
	@Inject(method = "getSupplier", at = @At("HEAD"), cancellable = true)
	private static void weld$getSupplier(EntityType<? extends LivingEntity> type, CallbackInfoReturnable<AttributeSupplier> result) {
		AttributeSupplier own = WeldMobs.attributes(type);
		if (own != null) {
			result.setReturnValue(own);
		}
	}

	@Inject(method = "hasSupplier", at = @At("HEAD"), cancellable = true)
	private static void weld$hasSupplier(EntityType<?> type, CallbackInfoReturnable<Boolean> result) {
		if (WeldMobs.attributes(type) != null) {
			result.setReturnValue(true);
		}
	}
}
