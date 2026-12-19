package com.sjims.weldclient;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.netty.buffer.Unpooled;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.data.AtlasIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

/**
 * Mods' HUD elements (Weld's client.md 8d): the bundle's templates, drawn each frame with the values the
 * server sets ({@code weld:hud}: the template's index, then 0 hide, 1 a bar's value, 2 a text, 3 show).
 * Payloads arrive on the game's thread (Fabric's play receivers), where the HUD is drawn too (bug H2).
 */
final class HudOverlay {
	static final CustomPacketPayload.Type<Handshake.Raw> HUD = Handshake.type("hud");
	private static final int TEXT_COLOR = 0xFFFFFFFF;

	/** A visible element's value: a bar's fill (0 to 1), a text, or an icon shown. */
	sealed interface Value permits Bar, Text, Shown {}

	record Bar(float value) implements Value {}

	record Text(String text) implements Value {}

	record Shown() implements Value {}

	/** One payload: an element and its new value ({@code null}: hidden). */
	record Update(int index, Value value) {}

	private static List<ContentList.Hud> templates = List.of();
	/** The visible elements, by index. */
	private static final Map<Integer, Value> visible = new HashMap<>();

	private HudOverlay() {}

	static void registerPayload() {
		PayloadTypeRegistry.clientboundPlay().register(HUD, Handshake.codec(HUD));
	}

	/** At startup: the bundle's templates, and the receiver and the drawing for them. */
	static void register(ContentList content) {
		if (content.hud() == null || content.hud().isEmpty()) {
			return;
		}
		templates = List.copyOf(content.hud());
		ClientPlayNetworking.registerGlobalReceiver(HUD, (payload, ctx) -> {
			Update u = read(payload.bytes(), templates);
			if (u == null) {
				WeldClient.LOG.debug("Ignored a malformed weld:hud payload");
			} else if (u.value() == null) {
				visible.remove(u.index());
			} else {
				visible.put(u.index(), u.value());
			}
		});
		// Each server sends its own values: none are left from the last one (bug H5's other half).
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> visible.clear());
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("weld_client", "hud"), HudOverlay::draw);
		WeldClient.LOG.info("Registered {} HUD element(s)", templates.size());
	}

	/**
	 * Reads a payload strictly (bug H3): an index this bundle has, a value of the element's kind, text no
	 * longer than its template's, nothing after; {@code null} for anything else.
	 */
	static Update read(byte[] bytes, List<ContentList.Hud> templates) {
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
		try {
			int index = buf.readVarInt();
			if (index < 0 || index >= templates.size()) {
				return null;
			}
			ContentList.Hud t = templates.get(index);
			Value value = switch (buf.readByte()) {
				case 0 -> null;
				case 1 -> {
					float v = buf.readFloat();
					yield t.kind().equals("bar") && v >= 0 && v <= 1 ? new Bar(v) : invalid();
				}
				case 2 -> {
					int max = t.max_chars() == null ? 0 : t.max_chars();
					String text = buf.readUtf(max * 4);
					yield t.kind().equals("text") && text.codePointCount(0, text.length()) <= max ? new Text(text) : invalid();
				}
				case 3 -> t.kind().equals("icon") ? new Shown() : invalid();
				default -> invalid();
			};
			if (buf.isReadable()) {
				return null;
			}
			return new Update(index, value);
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static Value invalid() {
		throw new IllegalArgumentException("not this element's kind");
	}

	/** Where an element of this size goes: its anchor's point on the screen, less as much of its size, plus its offset. */
	static int[] place(String anchor, int x, int y, int width, int height, int screenWidth, int screenHeight) {
		int across = anchor.endsWith("_left") ? 0 : anchor.endsWith("_right") ? 2 : 1;
		int down = anchor.startsWith("top") ? 0 : anchor.startsWith("bottom") ? 2 : 1;
		return new int[] {(screenWidth - width) * across / 2 + x, (screenHeight - height) * down / 2 + y};
	}

	private static void draw(GuiGraphicsExtractor g, DeltaTracker delta) {
		if (visible.isEmpty()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		for (Map.Entry<Integer, Value> e : visible.entrySet()) {
			ContentList.Hud t = templates.get(e.getKey());
			switch (e.getValue()) {
				case Text(String text) -> {
					int[] at = place(t.anchor(), t.x(), t.y(), font.width(text), font.lineHeight, g.guiWidth(), g.guiHeight());
					g.text(font, text, at[0], at[1], TEXT_COLOR, true);
				}
				case Bar(float value) -> {
					Identifier sprite = Identifier.parse(t.sprite());
					SpriteContents size = size(mc, sprite);
					int w = size.width(), h = size.height();
					int[] at = place(t.anchor(), t.x(), t.y(), w, h, g.guiWidth(), g.guiHeight());
					int across = Mth.ceil(value * w);
					if (across > 0) {
						g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, w, h, 0, 0, at[0], at[1], across, h);
					}
				}
				case Shown() -> {
					Identifier sprite = Identifier.parse(t.sprite());
					SpriteContents size = size(mc, sprite);
					int[] at = place(t.anchor(), t.x(), t.y(), size.width(), size.height(), g.guiWidth(), g.guiHeight());
					g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, at[0], at[1], size.width(), size.height());
				}
			}
		}
	}

	/** A GUI sprite's size (a missing one is the missing-texture square's). */
	private static SpriteContents size(Minecraft mc, Identifier sprite) {
		return mc.getAtlasManager().getAtlasOrThrow(AtlasIds.GUI).getSprite(sprite).contents();
	}

	/** For tests: the payload bytes for a text. */
	static byte[] textPayload(int index, String text) {
		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		buf.writeVarInt(index);
		buf.writeByte(2);
		byte[] utf = text.getBytes(StandardCharsets.UTF_8);
		buf.writeVarInt(utf.length);
		buf.writeBytes(utf);
		byte[] out = new byte[buf.readableBytes()];
		buf.readBytes(out);
		return out;
	}
}
