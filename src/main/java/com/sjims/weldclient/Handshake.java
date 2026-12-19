package com.sjims.weldclient;

import java.io.ByteArrayOutputStream;
import java.util.HexFormat;
import java.util.List;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import com.sjims.weldclient.mixin.ListenerAccessor;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The client side of Weld's handshake (Weld design, phase2 §3, "Weld Client v1"):
 *
 * <pre>
 * server: weld:hello {protocol, bundle format, sha256, size, minecraft}, then a ping
 * here:   weld:hello_reply {protocol, version, status}, sent inside the receiver, so before the pong
 *         Ready: this game started with that bundle; Cached: it's here, restart to use it;
 *         Need: send it; Mismatch: why it can't be used
 * server: weld:bundle {offset, bytes}..., weld:bundle_end   (after Need)
 * </pre>
 *
 * Payloads are read as raw bytes and parsed here, so a newer server's extra fields give "update Weld
 * Client" rather than a protocol error. Receivers run on the network thread.
 */
final class Handshake {
	static final int PROTOCOL = 1;
	static final int READY = 0, CACHED = 1, NEED = 2, MISMATCH = 3;

	/** A payload kept as its bytes. */
	record Raw(Type<Raw> type, byte[] bytes) implements CustomPacketPayload {}

	static final CustomPacketPayload.Type<Raw> HELLO = type("hello");
	static final CustomPacketPayload.Type<Raw> HELLO_REPLY = type("hello_reply");
	static final CustomPacketPayload.Type<Raw> BUNDLE = type("bundle");
	static final CustomPacketPayload.Type<Raw> BUNDLE_END = type("bundle_end");

	/** The download under way, if any (one connection at a time). */
	private static Download download;
	/**
	 * Set while joining the Weld server whose content this game started with (it said Ready): only then do
	 * the server's component changes apply ({@link ComponentCopy}). The connection, to leave on a failure.
	 */
	private static volatile PacketSender joining;

	private record Download(String hash, int size, ByteArrayOutputStream data) {}

	private Handshake() {}

	private static CustomPacketPayload.Type<Raw> type(String name) {
		return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("weld", name));
	}

	private static StreamCodec<FriendlyByteBuf, Raw> codec(CustomPacketPayload.Type<Raw> type) {
		return StreamCodec.of(
			(buf, raw) -> buf.writeBytes(raw.bytes()),
			buf -> {
				byte[] bytes = new byte[buf.readableBytes()];
				buf.readBytes(bytes);
				return new Raw(type, bytes);
			});
	}

	/** Whether the components being built are for the Weld server whose content this is. */
	static boolean patchesOn() {
		return joining != null;
	}

	/**
	 * A server's component failed to apply at join (format 3): the content doesn't fit this Weld Client. Sets
	 * the bundle aside, turns the changes off so the join can finish its work, and leaves with the reason.
	 */
	static void patchFailed(ComponentCopy.PatchFailure failure) {
		PacketSender sender = joining;
		joining = null;
		WeldClient.LOG.error("This server's content doesn't fit this Weld Client: {}", failure.getMessage(), failure);
		WeldClient.Started started = WeldClient.started();
		if (started != null && WeldClient.store() != null) {
			try {
				WeldClient.store().setAside(started.hash());
			} catch (java.io.IOException e) {
				WeldClient.LOG.error("Can't set bundle {} aside", started.hash(), e);
			}
		}
		if (sender != null) {
			sender.disconnect(Component.literal("This server's content doesn't fit this Weld Client (" + failure.getMessage()
				+ "). Update Weld Client; the content is set aside until then."));
		}
	}

	static void register() {
		// Every join starts without the server's changes, until its handshake says Ready.
		ClientConfigurationConnectionEvents.INIT.register((handler, client) -> joining = null);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> joining = null);
		for (var t : List.of(HELLO, BUNDLE, BUNDLE_END)) {
			PayloadTypeRegistry.clientboundConfiguration().register(t, codec(t));
		}
		PayloadTypeRegistry.serverboundConfiguration().register(HELLO_REPLY, codec(HELLO_REPLY));
		ClientConfigurationNetworking.registerGlobalReceiver(HELLO, (p, ctx) -> guarded(ctx.responseSender(), () -> onHello(p.bytes(), ctx.responseSender(), ((ListenerAccessor) ctx.packetListener()).weld$serverData())));
		ClientConfigurationNetworking.registerGlobalReceiver(BUNDLE, (p, ctx) -> guarded(ctx.responseSender(), () -> onChunk(p.bytes())));
		ClientConfigurationNetworking.registerGlobalReceiver(BUNDLE_END, (p, ctx) -> guarded(ctx.responseSender(), () -> onEnd(ctx.responseSender())));
	}

	/** A receiver that throws would drop the connection with a generic error: say what happened instead. */
	private static void guarded(PacketSender sender, Runnable body) {
		try {
			body.run();
		} catch (RuntimeException e) {
			WeldClient.LOG.error("Weld handshake failed", e);
			download = null;
			sender.disconnect(Component.literal("Weld Client: " + e.getMessage()));
		}
	}

	private static void onHello(byte[] bytes, PacketSender sender, ServerData server) {
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
		int protocol = buf.readVarInt();
		download = null;
		if (protocol != PROTOCOL) {
			// The server tells the player which side to update.
			reply(sender, MISMATCH, "Weld Client speaks handshake " + PROTOCOL + ", this server " + protocol);
			return;
		}
		int format = buf.readVarInt();
		byte[] sha = new byte[32];
		buf.readBytes(sha);
		int size = buf.readVarInt();
		String minecraft = buf.readUtf(64);
		String hash = HexFormat.of().formatHex(sha);
		WeldClient.LOG.info("The server's content: bundle {} ({} bytes, format {}, Minecraft {})", hash, size, format, minecraft);
		rememberServer(server, hash);

		if (format > ContentList.BUNDLE_FORMAT) {
			reply(sender, MISMATCH, "this server's content is in a newer format: update Weld Client");
		} else if (format < ContentList.MIN_BUNDLE_FORMAT) {
			reply(sender, MISMATCH, "this server's content is in a format this Weld Client no longer reads: the server needs a newer Weld");
		} else if (!minecraft.equals(ContentList.gameVersion())) {
			reply(sender, MISMATCH, "this server is Minecraft " + minecraft + ", your game is " + ContentList.gameVersion());
		} else if (WeldClient.store() == null) {
			reply(sender, MISMATCH, "Weld Client couldn't open its folder; see the log");
		} else if (WeldClient.store().isSetAside(hash)) {
			reply(sender, MISMATCH, "this server's content failed to start on your game; see the log");
		} else if (WeldClient.started() != null && WeldClient.started().hash().equals(hash)) {
			String problem = WeldClient.problem();
			if (problem == null) {
				joining = sender;
				reply(sender, READY, null);
			} else {
				reply(sender, MISMATCH, problem);
			}
		} else if (WeldClient.store().has(hash)) {
			try {
				WeldClient.store().makePending(hash);
			} catch (java.io.IOException e) {
				throw new IllegalStateException("can't switch to this server's content: " + e.getMessage(), e);
			}
			replyThenLeave(sender, CACHED, "Switched to this server's content. Restart Minecraft to join.");
		} else if (size <= 0 || size > BundleStore.MAX_BUNDLE) {
			reply(sender, MISMATCH, "this server's content is " + size + " bytes, more than Weld Client accepts");
		} else {
			download = new Download(hash, size, new ByteArrayOutputStream(size));
			reply(sender, NEED, null);
		}
	}

	/** Notes this bundle as the current server's latest, so the one it had before can go. */
	private static void rememberServer(ServerData server, String hash) {
		if (server == null || server.ip == null || WeldClient.store() == null) {
			return;
		}
		try {
			WeldClient.store().offeredBy(server.ip.strip().toLowerCase(java.util.Locale.ROOT), hash);
		} catch (java.io.IOException e) {
			WeldClient.LOG.warn("Can't note the server's bundle", e);
		}
	}

	private static void onChunk(byte[] bytes) {
		Download d = download;
		if (d == null) {
			throw new IllegalStateException("content arrived without a hello");
		}
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
		int offset = buf.readVarInt();
		if (offset != d.data().size()) {
			throw new IllegalStateException("content arrived out of order");
		}
		if (d.data().size() + buf.readableBytes() > d.size()) {
			throw new IllegalStateException("more content than announced");
		}
		byte[] part = new byte[buf.readableBytes()];
		buf.readBytes(part);
		d.data().writeBytes(part);
	}

	private static void onEnd(PacketSender sender) {
		Download d = download;
		download = null;
		if (d == null || d.data().size() != d.size()) {
			throw new IllegalStateException("the content download was cut short");
		}
		byte[] bytes = d.data().toByteArray();
		// Hashing and writing off the network thread; then leave with the outcome.
		Thread.ofVirtual().name("weld-client-store").start(() -> {
			Component message;
			try {
				List<String> problems = WeldClient.store().store(d.hash(), bytes, WeldClient.vanilla().blocks(), WeldClient.vanilla().states(), WeldClient.vanilla().items());
				if (problems.isEmpty()) {
					WeldClient.LOG.info("Stored bundle {}; it's used from the next start", d.hash());
					message = Component.literal("Installed this server's content. Restart Minecraft to join.");
				} else {
					WeldClient.LOG.error("Refused the server's content: {}", problems);
					message = Component.literal("Weld Client can't use this server's content: " + String.join("; ", problems));
				}
			} catch (java.io.IOException | RuntimeException e) {
				WeldClient.LOG.error("Can't store the server's content", e);
				message = Component.literal("Weld Client couldn't store this server's content: " + e.getMessage());
			}
			sender.disconnect(message);
		});
	}

	private static void reply(PacketSender sender, int status, String reason) {
		sender.sendPacket(new Raw(HELLO_REPLY, replyBytes(status, reason)));
	}

	private static void replyThenLeave(PacketSender sender, int status, String message) {
		sender.sendPacket(new Raw(HELLO_REPLY, replyBytes(status, null)), future -> sender.disconnect(Component.literal(message)));
	}

	static byte[] replyBytes(int status, String reason) {
		ByteBuf raw = Unpooled.buffer();
		FriendlyByteBuf buf = new FriendlyByteBuf(raw);
		buf.writeVarInt(PROTOCOL);
		buf.writeUtf(WeldClient.VERSION);
		buf.writeVarInt(status);
		if (status == MISMATCH) {
			buf.writeUtf(reason.length() > 1000 ? reason.substring(0, 1000) : reason);
		}
		byte[] out = new byte[raw.readableBytes()];
		raw.readBytes(out);
		return out;
	}
}
