package com.sjims.weldclient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.mojang.blaze3d.platform.InputConstants;
import io.netty.buffer.Unpooled;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Mods' keys (Weld's client.md 8d): registered at startup from the bundle, each in its mod's category, and
 * sent to the server as held states that changed ({@code weld:key}: the key's index, then 1 pressed or 0
 * released). The player's own bindings are kept in {@code keys.json} too (bug K4): vanilla's
 * {@code options.txt} drops the bindings of keys a start didn't register.
 */
final class Keys {
	static final CustomPacketPayload.Type<Handshake.Raw> KEY = Handshake.type("key");

	/** The registered keys, in the bundle's order (the payload's index). */
	private static final List<KeyMapping> mappings = new ArrayList<>();
	private static final List<ContentList.Key> keys = new ArrayList<>();
	/** Weld Client's own, for the extra slots' screen: not bound at first. Null where the server has none. */
	private static KeyMapping worn;
	static final String WORN_NAME = "key.weld_client.worn";
	private static final Held held = new Held(0);
	private static Path saved;
	/** The player the held states were sent for: a respawn or a dimension change makes a new one. */
	private static LocalPlayer sentFor;

	private Keys() {}

	/** Whether vanilla knows a key name ({@code key.keyboard.k}), as {@code options.txt} would read it. */
	static boolean knownKey(String name) {
		try {
			return InputConstants.getKey(name).getName().equals(name);
		} catch (RuntimeException e) {
			return false;
		}
	}

	static void registerPayload() {
		PayloadTypeRegistry.serverboundPlay().register(KEY, Handshake.codec(KEY));
	}

	/** At startup (before the options load): the bundle's keys, each mod's in its own category. */
	static void register(ContentList content, Path folder) {
		saved = folder.resolve("keys.json");
		if (content.worn() != null) {
			worn = KeyMappingHelper.registerKeyMapping(
				new KeyMapping(WORN_NAME, InputConstants.UNKNOWN.getType(), InputConstants.UNKNOWN.getValue(), KeyMapping.Category.INVENTORY));
			ClientTickEvents.END_CLIENT_TICK.register(mc -> {
				boolean pressed = false;
				while (worn.consumeClick()) {
					pressed = true;
				}
				if (pressed && mc.player != null) {
					WornThings.ask(mc);
				}
			});
		}
		if (content.keys() == null || content.keys().isEmpty()) {
			return;
		}
		Map<String, KeyMapping.Category> categories = new HashMap<>();
		for (ContentList.Key k : content.keys()) {
			Identifier id = Identifier.parse(k.id());
			// Namespaced under Weld Client: another client mod's own category for the mod can't clash (r3).
			KeyMapping.Category category = categories.computeIfAbsent(id.getNamespace(),
				mod -> KeyMapping.Category.register(Identifier.fromNamespaceAndPath("weld_client", mod)));
			InputConstants.Key key = InputConstants.getKey(k.defaultKey());
			mappings.add(KeyMappingHelper.registerKeyMapping(new KeyMapping(translationKey(id), key.getType(), key.getValue(), category)));
			keys.add(k);
		}
		held.resize(mappings.size());
		ClientTickEvents.END_CLIENT_TICK.register(Keys::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			held.forget();
			sentFor = null;
		});
		WeldClient.LOG.info("Registered {} key(s)", mappings.size());
	}

	/** Every key this start registered, by the name it's saved under. */
	private static Map<String, KeyMapping> named() {
		Map<String, KeyMapping> all = new LinkedHashMap<>();
		for (int i = 0; i < mappings.size(); i++) {
			all.put(keys.get(i).id(), mappings.get(i));
		}
		if (worn != null) {
			all.put("weld_client:worn", worn);
		}
		return all;
	}

	/** How many keys the bundle registered (a key's number is its index). */
	static int count() {
		return mappings.size();
	}

	/** Whether the bundle's key {@code index} is held now (client thread). */
	static boolean isDown(int index) {
		return mappings.get(index).isDown();
	}

	/** A key's translation key; the content pack names it ({@link ContentPack}). */
	static String translationKey(Identifier id) {
		return "key." + id.getNamespace() + "." + id.getPath();
	}

	/** A mod's category's translation key (vanilla's, for the id {@code weld_client:<mod>}). */
	static String categoryKey(String mod) {
		return "key.category.weld_client." + mod;
	}

	/**
	 * Once the options have loaded: the player's own bindings from {@code keys.json}, and a warning for a
	 * key on one of vanilla's (both fire).
	 */
	static void onGameLoaded(Minecraft mc) {
		Map<String, KeyMapping> all = named();
		if (all.isEmpty()) {
			return;
		}
		Map<String, String> bindings = readSaved();
		all.forEach((id, mapping) -> {
			String binding = bindings.get(id);
			if (binding != null && knownKey(binding)) {
				mapping.setKey(InputConstants.getKey(binding));
			}
		});
		KeyMapping.resetMapping();
		for (KeyMapping mine : mappings) {
			for (KeyMapping other : mc.options.keyMappings) {
				if (!mappings.contains(other) && !mine.isUnbound() && mine.same(other)) {
					WeldClient.LOG.warn("Key {} is on {}, as {} is: both will fire", mine.getName(), mine.saveString(), other.getName());
				}
			}
		}
	}

	/** After the options are saved (a binding may have changed): this bundle's bindings, kept with others'. */
	static void onOptionsSaved() {
		Map<String, KeyMapping> all = named();
		if (all.isEmpty() || saved == null) {
			return;
		}
		Map<String, String> bindings = readSaved();
		all.forEach((id, mapping) -> bindings.put(id, mapping.saveString()));
		try {
			Files.writeString(saved, new GsonBuilder().setPrettyPrinting().create().toJson(bindings), StandardCharsets.UTF_8);
		} catch (IOException e) {
			WeldClient.LOG.error("Can't save the keys to {}", saved, e);
		}
	}

	private static Map<String, String> readSaved() {
		if (saved == null || !Files.exists(saved)) {
			return new LinkedHashMap<>();
		}
		try {
			Map<String, String> read = new Gson().fromJson(Files.readString(saved, StandardCharsets.UTF_8), new TypeToken<LinkedHashMap<String, String>>() {}.getType());
			return read == null ? new LinkedHashMap<>() : read;
		} catch (IOException | JsonParseException e) {
			WeldClient.LOG.error("Can't read the keys in {}; using the options' bindings", saved, e);
			return new LinkedHashMap<>();
		}
	}

	/** Each client tick, on the server whose content this is: every key whose held state changed. */
	private static void tick(Minecraft mc) {
		if (mc.player == null || mc.getConnection() == null || !Handshake.patchesOn()) {
			return;
		}
		if (mc.player != sentFor) {
			// A respawn or a new dimension: release what was sent, so a key still held is sent again (K6, K7).
			sentFor = mc.player;
			for (int index : held.releaseAll()) {
				send(mc, index, false);
			}
		}
		boolean[] down = new boolean[mappings.size()];
		for (int i = 0; i < down.length; i++) {
			down[i] = mappings.get(i).isDown();
		}
		for (int index : held.changed(down)) {
			send(mc, index, down[index]);
		}
	}

	private static void send(Minecraft mc, int index, boolean pressed) {
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		buf.writeVarInt(index);
		buf.writeByte(pressed ? 1 : 0);
		byte[] bytes = new byte[buf.readableBytes()];
		buf.readBytes(bytes);
		mc.getConnection().send(ClientPlayNetworking.createServerboundPacket(new Handshake.Raw(KEY, bytes)));
	}

	/** The held states last sent: what changed is sent, and only that (bug K1). */
	static final class Held {
		private boolean[] sent;

		Held(int size) {
			sent = new boolean[size];
		}

		void resize(int size) {
			sent = new boolean[size];
		}

		/** The keys whose state differs from what was sent; they count as sent. */
		List<Integer> changed(boolean[] down) {
			List<Integer> out = new ArrayList<>();
			for (int i = 0; i < sent.length && i < down.length; i++) {
				if (down[i] != sent[i]) {
					sent[i] = down[i];
					out.add(i);
				}
			}
			return out;
		}

		/** The keys sent as held, now released. */
		List<Integer> releaseAll() {
			boolean[] none = new boolean[sent.length];
			return changed(none);
		}

		/** The connection ended: nothing was sent. */
		void forget() {
			sent = new boolean[sent.length];
		}
	}
}
