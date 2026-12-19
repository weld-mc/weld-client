package com.sjims.weldclient;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

/** What Weld Client's mixins call (they live in another package). */
public final class WeldClientHooks {
	private WeldClientHooks() {}

	/** {@code ConnectScreenMixin}: a connection to this address is starting ({@link ConnectionTarget}). */
	public static void connecting(ServerAddress address, ServerData server, TransferState transfer) {
		ConnectionTarget.connecting(address, server, transfer);
	}

	/** {@code DisconnectScreenMixin}: Weld Client's own screen for a disconnect it made, or null for vanilla's. */
	public static Screen disconnectScreen(Screen parent) {
		return Handshake.takeLeaveScreen(parent);
	}

	/**
	 * A failure in the join's component update: if it's a server's component, handles it (see
	 * {@link Handshake#patchFailed}) and returns true, so the update runs again without the changes.
	 */
	public static boolean componentsFailed(RuntimeException e) {
		ComponentCopy.PatchFailure failure = ComponentCopy.PatchFailure.in(e);
		if (failure == null) {
			return false;
		}
		Handshake.patchFailed(failure);
		return true;
	}
}
