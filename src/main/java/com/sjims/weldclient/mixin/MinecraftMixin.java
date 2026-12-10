package com.sjims.weldclient.mixin;

import java.util.Arrays;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.sjims.weldclient.WeldClient;
import com.sjims.weldclient.WeldClientPacks;

import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.RepositorySource;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	/** The client's resource packs get one more source: the server content (Weld Client v1). */
	@ModifyArg(
		method = "<init>",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/repository/PackRepository;<init>([Lnet/minecraft/server/packs/repository/RepositorySource;)V"))
	private RepositorySource[] weldClient$addContentPack(RepositorySource[] sources) {
		RepositorySource[] more = Arrays.copyOf(sources, sources.length + 1);
		more[sources.length] = WeldClientPacks.source();
		return more;
	}

	/** Where vanilla marks its own clean start: the first resource reload succeeded. */
	@Inject(method = "onGameLoadFinished", at = @At("TAIL"))
	private void weldClient$gameLoaded(CallbackInfo ci) {
		WeldClient.onGameLoaded();
	}
}
