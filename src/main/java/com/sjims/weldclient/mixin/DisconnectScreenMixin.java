package com.sjims.weldclient.mixin;

import com.sjims.weldclient.WeldClientHooks;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * When Weld Client left on purpose (to ask about a server's mod code, or to install its content), its own screen
 * replaces the disconnect screen. Runs for configuration and play, both of which call this from {@code onDisconnect}.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
abstract class DisconnectScreenMixin {
	@Shadow
	@Final
	protected Screen postDisconnectScreen;

	@Inject(method = "createDisconnectScreen", at = @At("HEAD"), cancellable = true)
	private void weld$ownScreen(DisconnectionDetails details, CallbackInfoReturnable<Screen> cir) {
		Screen parent = postDisconnectScreen != null ? postDisconnectScreen : new JoinMultiplayerScreen(new TitleScreen());
		Screen own = WeldClientHooks.disconnectScreen(parent);
		if (own != null) {
			cir.setReturnValue(own);
		}
	}
}
