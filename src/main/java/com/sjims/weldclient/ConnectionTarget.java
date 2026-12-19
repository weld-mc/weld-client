package com.sjims.weldclient;

import java.util.Locale;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

/**
 * The server a connection really goes to (Weld design client.md 8f, r2 review): after a transfer the game keeps
 * the first server's {@code ServerData}, whose address names the wrong server, so {@code ConnectScreenMixin}
 * records the address it connects to, and the transfer's state for a reconnect.
 *
 * <p>Recorded at {@code ConnectScreen.connect} (for every join from the server list, direct connect, quick play
 * and transfers), taken over by the next configuration, dropped when the connection ends. A connection made any
 * other way (Realms) has none.
 */
final class ConnectionTarget {
	record Target(ServerAddress address, ServerData server, TransferState transfer) {
		/** The trust key: the host in lower case, ":", the port. */
		String key() {
			return keyOf(address);
		}
	}

	private static volatile Target pending;
	private static volatile Target current;

	private ConnectionTarget() {}

	static String keyOf(ServerAddress address) {
		return address.getHost().strip().toLowerCase(Locale.ROOT) + ":" + address.getPort();
	}

	/** From {@code ConnectScreenMixin}: a connection to this address is starting. */
	static void connecting(ServerAddress address, ServerData server, TransferState transfer) {
		pending = new Target(address, server, transfer);
	}

	/** The connection being configured or played on, if it was made through {@code ConnectScreen}. */
	static Target current() {
		return current;
	}

	static void register() {
		// A configuration takes over the address recorded for it; a later one (a server sending the player back
		// to configuration) keeps it.
		ClientConfigurationConnectionEvents.INIT.register((handler, client) -> {
			Target p = pending;
			if (p != null) {
				current = p;
				pending = null;
			}
		});
		ClientConfigurationConnectionEvents.DISCONNECT.register((handler, client) -> current = null);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> current = null);
	}
}
