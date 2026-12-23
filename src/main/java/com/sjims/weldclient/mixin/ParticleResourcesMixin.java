package com.sjims.weldclient.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.sjims.weldclient.WeldParticles;

import net.minecraft.client.particle.ParticleResources;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;

@Mixin(ParticleResources.class)
abstract class ParticleResourcesMixin {
	@Shadow
	private <T extends ParticleOptions> void register(ParticleType<T> type, ParticleResources.SpriteParticleRegistration<T> registration) {
		throw new AssertionError();
	}

	/** The game listed how vanilla's particles are drawn: the mods' too (format 13). */
	@Inject(method = "registerProviders", at = @At("TAIL"))
	private void weldClient$addParticles(CallbackInfo ci) {
		for (WeldParticles.Kind kind : WeldParticles.kinds()) {
			register(kind.type(), sprites -> (options, level, x, y, z, xd, yd, zd, random) ->
				WeldParticles.draw(level, x, y, z, xd, yd, zd, sprites, kind.settings()));
		}
	}
}
