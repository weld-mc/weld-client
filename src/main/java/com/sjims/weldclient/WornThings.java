package com.sjims.weldclient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.ItemAttributeModifiers;

/**
 * Extra slots players wear things in (Weld's step9k.md, bundle format 18): what goes in which, so clicks and right-clicks are
 * predicted as the server decides them, the button and key that ask for their screen ({@code weld:worn}), and what an item's
 * tooltip says about wearing it.
 */
public final class WornThings {
	/** The server's screen for them, among the menus. */
	static final String MENU = "weld:worn";
	static final CustomPacketPayload.Type<Handshake.Raw> ASK = Handshake.type("worn");
	/** Files of Weld Client's own that the content pack serves, under {@code assets/weld_client/}. */
	static final List<String> FILES = List.of("head", "necklace", "back", "belt", "hands", "ring", "feet", "charm", "button", "button_highlighted")
		.stream().map(name -> "textures/gui/sprites/worn/" + name + ".png").toList();
	private static final WidgetSprites BUTTON = new WidgetSprites(own("worn/button"), own("worn/button_highlighted"));
	/** Where the button is in the inventory: the upper right corner of the player's picture. */
	private static final int BUTTON_X = 64, BUTTON_Y = 9, BUTTON_SIZE = 10;

	/** A slot, as the screen and the tooltip need it. */
	record Slot(ContentList.WornSlot def, TagKey<Item> tag, Map<Item, ContentList.WornItem> items) {
		boolean takes(ItemStack stack) {
			return items.containsKey(stack.getItem()) || stack.is(tag);
		}

		boolean onlyOne(ItemStack stack) {
			ContentList.WornItem item = items.get(stack.getItem());
			return item != null && item.only_one();
		}

		Component name() {
			return Component.translatableWithFallback("weld.worn." + def.name().replace(':', '.'), def.display());
		}
	}

	private static List<Slot> slots = List.of();
	/** Whether what the player wears lets them glide: the server says so. */
	private static volatile boolean glides;

	private WornThings() {}

	private static Identifier own(String path) {
		return Identifier.fromNamespaceAndPath("weld_client", path);
	}

	static void registerPayload() {
		PayloadTypeRegistry.serverboundPlay().register(ASK, Handshake.codec(ASK));
		PayloadTypeRegistry.clientboundPlay().register(ASK, Handshake.codec(ASK));
	}

	/** At startup, once the items are registered. */
	static void register(ContentList content) {
		if (content.worn() == null) {
			return;
		}
		ClientPlayNetworking.registerGlobalReceiver(ASK, (payload, ctx) -> glides = payload.bytes().length > 0 && payload.bytes()[0] == 1);
		ClientPlayConnectionEvents.DISCONNECT.register((listener, mc) -> glides = false);
		slots = content.worn().slots().stream().map(def -> {
			Map<Item, ContentList.WornItem> items = new HashMap<>();
			for (ContentList.WornItem i : content.worn().items()) {
				if (i.slot().equals(def.name())) {
					items.put(BuiltInRegistries.ITEM.getValue(Identifier.parse(i.item())), i);
				}
			}
			return new Slot(def, TagKey.create(Registries.ITEM, Identifier.parse(def.tag())), items);
		}).toList();
	}

	/** The slot each place of the screen belongs to, in the server's order. */
	static List<Slot> places() {
		return slots.stream().flatMap(s -> java.util.stream.IntStream.range(0, s.def().count()).mapToObj(i -> s)).toList();
	}

	/** Whether this server has slots to wear things in. */
	private static boolean here() {
		return !slots.isEmpty() && Handshake.patchesOn();
	}

	/** Asks the server for the screen. */
	static void ask(Minecraft mc) {
		if (here() && mc.getConnection() != null) {
			mc.getConnection().send(ClientPlayNetworking.createServerboundPacket(new Handshake.Raw(ASK, new byte[0])));
		}
	}

	/** The inventory's button, or null where there's nothing to open. */
	public static Button button(int left, int top) {
		if (!here()) {
			return null;
		}
		Component name = Component.translatableWithFallback("weld.worn", "Extra slots");
		Button b = new ImageButton(left + BUTTON_X, top + BUTTON_Y, BUTTON_SIZE, BUTTON_SIZE, BUTTON, press -> {
			Minecraft mc = Minecraft.getInstance();
			// Closed as with its key, so what's on the cursor goes back first (bug K2).
			mc.player.closeContainer();
			ask(mc);
		}, name);
		b.setTooltip(Tooltip.create(name));
		return b;
	}

	/** The recipe book moves the inventory. */
	public static void follow(Button button, int left) {
		button.setX(left + BUTTON_X);
	}

	/**
	 * Whether a right-click with this item puts it on: the server does it, and the off hand isn't used too. Only for items made to be
	 * worn: one that only a tag lets in goes on from the screen.
	 */
	public static boolean putsOn(ItemStack stack) {
		return here() && slots.stream().anyMatch(s -> s.items().containsKey(stack.getItem()));
	}

	/** Whether this game's player can glide with what they wear. */
	public static boolean glides(Player player) {
		return glides && here() && player == Minecraft.getInstance().player;
	}

	/** Under an item's own lines: where it's worn, and what it does there, in the game's words. */
	public static void tooltip(ItemStack stack, Player player, Consumer<Component> out) {
		if (!here()) {
			return;
		}
		for (Slot s : slots) {
			if (!s.takes(stack)) {
				continue;
			}
			ContentList.WornItem item = s.items().get(stack.getItem());
			boolean does = item != null && (item.glides() || !(item.modifiers().isEmpty() && item.effects().isEmpty()));
			out.accept(CommonComponents.EMPTY);
			out.accept((does
				? Component.translatableWithFallback("weld.worn.when", "When worn (%s):", s.name())
				: Component.translatableWithFallback("weld.worn.can", "Can be worn (%s)", s.name())).withStyle(ChatFormatting.GRAY));
			if (!does) {
				continue;
			}
			if (item.glides()) {
				out.accept(Component.translatableWithFallback("weld.worn.glides", "Lets you glide").withStyle(ChatFormatting.BLUE));
			}
			for (ContentList.WornModifier m : item.modifiers()) {
				Holder<Attribute> attribute = BuiltInRegistries.ATTRIBUTE.get(Identifier.parse(m.attribute())).orElse(null);
				if (attribute != null) {
					AttributeModifier change = new AttributeModifier(own("worn"), m.amount(), m.operation());
					ItemAttributeModifiers.Display.attributeModifiers().apply(out, player, attribute, change);
				}
			}
			for (ContentList.WornEffect e : item.effects()) {
				Holder<MobEffect> effect = BuiltInRegistries.MOB_EFFECT.get(Identifier.parse(e.effect())).orElse(null);
				if (effect != null) {
					out.accept(PotionContents.getPotionDescription(effect, e.level() - 1).withStyle(effect.value().getCategory().getTooltipFormatting()));
				}
			}
		}
	}

	/** An empty slot's picture: a sprite of Weld Client's own, or the mod's texture. */
	static void icon(net.minecraft.client.gui.GuiGraphicsExtractor g, Slot slot, int x, int y) {
		var pipeline = net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED;
		if (slot.def().icon() != null) {
			Identifier i = Identifier.parse(slot.def().icon());
			g.blit(pipeline, Identifier.fromNamespaceAndPath(i.getNamespace(), "textures/" + i.getPath() + ".png"), x, y, 0f, 0f, 16, 16, 16, 16);
		} else if (!slot.def().name().contains(":")) {
			g.blitSprite(pipeline, own("worn/" + slot.def().name()), x, y, 16, 16);
		}
	}
}
