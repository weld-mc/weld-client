package com.sjims.weldclient.mixin;

import com.sjims.weldclient.WeldClientHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records the address each connection really goes to, transfers included (Weld Client's {@code ConnectionTarget}). */
@Mixin(ConnectScreen.class)
abstract class ConnectScreenMixin {
	@Inject(method = "connect", at = @At("HEAD"))
	private void weld$recordTarget(Minecraft minecraft, ServerAddress address, ServerData server, TransferState transfer, CallbackInfo ci) {
		WeldClientHooks.connecting(address, server, transfer);
	}
}
