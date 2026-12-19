package com.sjims.weldclient;

import com.sjims.weldclient.mixin.InitializerEntryAccessor;
import com.sjims.weldclient.mixin.InitializersAccessor;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;

/**
 * Gives a modded item its copy's components, as the server does (Weld API's `copy_components`), and then
 * the server's own changes (format 3: stack size, food, ...).
 *
 * <p>Since 26.x an item's components aren't set when it's built: initializers registered with the game
 * build them each time registries load (at every join, and when a singleplayer world loads data). Each
 * initializer only sees its own item's builder, so a copy can't read another item's components; instead
 * the copy's initializers are replayed for the modded item, after the item's own. The copy's last one
 * sets the copy's name and model, so the item's own are set again afterwards.
 *
 * <p>The server's changes are applied only while joining the Weld server whose content this is
 * ({@link Handshake#patchesOn}): a singleplayer world or another server knows nothing of them, and its
 * data load passes no {@link RegistryAccess} to decode them with.
 */
final class ComponentCopy {
	private ComponentCopy() {}

	/** A server's component that failed to apply at join: which mod, item and component. */
	static final class PatchFailure extends RuntimeException {
		PatchFailure(String message, Throwable cause) {
			super(message, cause);
		}

		/** The failure behind {@code e}, if it is one. */
		static PatchFailure in(Throwable e) {
			for (Throwable t = e; t != null; t = t.getCause()) {
				if (t instanceof PatchFailure f) {
					return f;
				}
			}
			return null;
		}
	}

	/**
	 * Call right after registering {@code item}; vanilla's initializers are all registered by then.
	 *
	 * @param components the server's changes, as checked by {@link ContentList#problems} (may be null)
	 */
	@SuppressWarnings("unchecked")
	static void copy(ResourceKey<Item> key, Item item, ResourceKey<Item> source, Map<String, String> components) {
		List<DataComponentInitializers.Initializer<Item>> replay = new ArrayList<>();
		for (Object entry : ((InitializersAccessor) BuiltInRegistries.DATA_COMPONENT_INITIALIZERS).weld$initializers()) {
			InitializerEntryAccessor e = (InitializerEntryAccessor) entry;
			if (e.weld$key().equals(source)) {
				replay.add((DataComponentInitializers.Initializer<Item>) e.weld$initializer());
			}
		}
		if (replay.isEmpty()) {
			WeldClient.LOG.warn("{} copies {}, which has no components to copy", key.identifier(), source.identifier());
		}
		Map<DataComponentType<?>, byte[]> patch = new LinkedHashMap<>();
		if (components != null) {
			components.forEach((id, value) -> patch.put(BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(Identifier.parse(id)), Settings.decode(value)));
		}
		Component name = Component.translatable(item.getDescriptionId());
		BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.add(key, (builder, provider, k) -> {
			for (DataComponentInitializers.Initializer<Item> i : replay) {
				i.run(builder, provider, source);
			}
			builder.set(DataComponents.ITEM_NAME, name);
			builder.set(DataComponents.ITEM_MODEL, key.identifier());
			if (!patch.isEmpty() && Handshake.patchesOn() && provider instanceof RegistryAccess access) {
				patch.forEach((type, bytes) -> apply(builder, type, bytes, access, key));
			}
		});
	}

	private static <T> void apply(DataComponentMap.Builder builder, DataComponentType<T> type, byte[] bytes, RegistryAccess access, ResourceKey<Item> key) {
		if (bytes == null) {
			builder.set(type, null);
			return;
		}
		try {
			RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(bytes), access);
			T value = type.streamCodec().decode(buf);
			if (buf.isReadable()) {
				throw new IllegalArgumentException(buf.readableBytes() + " byte(s) left over");
			}
			builder.set(type, value);
		} catch (RuntimeException e) {
			Identifier id = key.identifier();
			throw new PatchFailure("mod " + id.getNamespace() + ", item " + id + ", component " + BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type) + ": " + e.getMessage(), e);
		}
	}
}
