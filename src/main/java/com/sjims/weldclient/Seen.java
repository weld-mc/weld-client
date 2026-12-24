package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.netty.buffer.Unpooled;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.object.equipment.ElytraModel;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.EquipmentClientInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What's drawn on players beyond vanilla (Weld's step9m.md §2): things worn in extra slots, as an item on a part of the body or as wings, and
 * what they carry, held before them. The server says who wears what ({@code weld:worn_by}); the bundle says how it's drawn.
 */
public final class Seen {
	static final CustomPacketPayload.Type<Handshake.Raw> WORN_BY = Handshake.type("worn_by");
	/** More on one player than any server has slots for: a cap against a hostile one. */
	private static final int MAX_THINGS = 64;
	/** What's carried is shrunk to this many blocks across. */
	private static final float CARRIED = 0.75F;

	/** One thing worn, by the number of its place. */
	private record Thing(int place, ItemStack stack) {}

	/** What a player wears and carries; {@code entity} is made for its looks only, and never in the world. */
	private static final class Body {
		private final List<Thing> things = new ArrayList<>();
		private ItemStack block = ItemStack.EMPTY;
		private EntityType<?> kind;
		private Entity entity;

		private boolean carries() {
			return !block.isEmpty() || kind != null;
		}
	}

	/** An item to draw, and where. */
	private record One(ItemStackRenderState item, ContentList.Drawn at) {}

	private record Wings(ItemStack stack, ResourceKey<EquipmentAsset> asset) {}

	/** What goes along with the player's render state. */
	private static final class Look {
		private final List<One> items = new ArrayList<>();
		private Wings wings;
		private ItemStackRenderState block;
		private EntityRenderState entity;
		private float shrink = 1F;
	}

	private static final RenderStateDataKey<Look> LOOK = RenderStateDataKey.create(() -> "weld_client:look");
	/** By entity number; the numbers are the server's, so it's all forgotten on leaving. */
	private static final Map<Integer, Body> BODIES = new HashMap<>();

	private Seen() {}

	static void registerPayload() {
		PayloadTypeRegistry.clientboundPlay().register(WORN_BY, Handshake.codec(WORN_BY));
	}

	/** At startup, before the game makes its renderers. */
	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(WORN_BY, (payload, ctx) -> received(payload.bytes()));
		ClientPlayConnectionEvents.DISCONNECT.register((listener, mc) -> mc.execute(BODIES::clear));
		LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
			if (renderer instanceof AvatarRenderer<?> avatar) {
				helper.register(new Layer(avatar, context));
			}
		});
	}

	private static void received(byte[] bytes) {
		try {
			FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
			int player = buf.readVarInt();
			Body body = new Body();
			int count = buf.readVarInt();
			if (count < 0 || count > MAX_THINGS) {
				throw new IllegalArgumentException("too many things");
			}
			for (int i = 0; i < count; i++) {
				int place = buf.readVarInt();
				Item item = BuiltInRegistries.ITEM.byId(buf.readVarInt());
				ItemStack stack = new ItemStack(item);
				if (buf.readBoolean()) {
					stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
				}
				body.things.add(new Thing(place, stack));
			}
			switch (buf.readByte()) {
				case 1 -> {
					BlockState state = Block.stateById(buf.readVarInt());
					body.block = new ItemStack(state.getBlock());
				}
				case 2 -> body.kind = BuiltInRegistries.ENTITY_TYPE.byId(buf.readVarInt());
				default -> { }
			}
			if (body.things.isEmpty() && !body.carries()) {
				BODIES.remove(player);
			} else {
				BODIES.put(player, body);
			}
		} catch (RuntimeException e) {
			WeldClient.LOG.debug("Ignored a malformed weld:worn_by payload");
		}
	}

	/** Whether this player's arms are around something: they're then drawn stretched forward. */
	public static boolean armsFull(AvatarRenderState state) {
		Look look = state.getData(LOOK);
		return look != null && (look.block != null || look.entity != null);
	}

	/** What the player looks like now, for the render thread (AvatarRendererMixin). */
	public static void extract(LivingEntity player, AvatarRenderState state, float partialTicks) {
		Body body = BODIES.get(player.getId());
		if (body == null || !Handshake.patchesOn()) {
			state.setData(LOOK, null);
			return;
		}
		Look look = new Look();
		var models = Minecraft.getInstance().getItemModelResolver();
		List<WornThings.Slot> places = WornThings.places();
		for (Thing t : body.things) {
			ContentList.WornItem how = t.place() < places.size() && t.place() >= 0 ? places.get(t.place()).items().get(t.stack().getItem()) : null;
			if (how == null) {
				continue;
			}
			if (how.wings() != null) {
				// A cape would stick through them.
				state.showCape = false;
				look.wings = new Wings(t.stack(), ResourceKey.create(EquipmentAssets.ROOT_ID, Identifier.parse(how.wings())));
			}
			for (ContentList.Drawn at : how.drawn() == null ? List.<ContentList.Drawn>of() : how.drawn()) {
				ItemStackRenderState item = new ItemStackRenderState();
				models.updateForLiving(item, t.stack(), ItemDisplayContext.FIXED, player);
				look.items.add(new One(item, at));
			}
		}
		if (!body.block.isEmpty()) {
			look.block = new ItemStackRenderState();
			models.updateForLiving(look.block, body.block, ItemDisplayContext.NONE, player);
		} else if (body.kind != null) {
			try {
				carriedEntity(body, look, player, partialTicks);
			} catch (RuntimeException e) {
				// One that only draws in a world: left out, rather than ending the game of everyone near.
				WeldClient.LOG.warn("Can't draw a carried {}", BuiltInRegistries.ENTITY_TYPE.getKey(body.kind), e);
				body.kind = null;
				look.entity = null;
			}
		}
		state.setData(LOOK, look);
	}

	private static void carriedEntity(Body body, Look look, LivingEntity player, float partialTicks) {
		if (body.entity == null || body.entity.level() != player.level()) {
			body.entity = body.kind.create(player.level(), EntitySpawnReason.LOAD);
		}
		if (body.entity == null) {
			return;
		}
		// What it holds is drawn by its number, which only the world gives; below zero none of the server's.
		body.entity.setId(-1 - player.getId());
		body.entity.setPos(player.position());
		look.entity = Minecraft.getInstance().getEntityRenderDispatcher().extractEntity(body.entity, partialTicks);
		look.entity.shadowPieces.clear();
		look.entity.nameTag = null;
		look.shrink = Math.min(1F, CARRIED / Math.max(body.entity.getBbWidth(), body.entity.getBbHeight() / 1.5F));
	}

	/** Draws it, after the player's skin and armour. */
	private static final class Layer extends RenderLayer<AvatarRenderState, PlayerModel> {
		private final ElytraModel wings;
		private final EquipmentLayerRenderer equipment;

		Layer(RenderLayerParent<AvatarRenderState, PlayerModel> parent, EntityRendererProvider.Context context) {
			super(parent);
			wings = new ElytraModel(context.bakeLayer(ModelLayers.ELYTRA));
			equipment = context.getEquipmentRenderer();
		}

		@Override
		public void submit(PoseStack pose, SubmitNodeCollector collector, int light, AvatarRenderState state, float yRot, float xRot) {
			Look look = state.getData(LOOK);
			if (look == null) {
				return;
			}
			for (One one : look.items) {
				ContentList.Drawn at = one.at();
				pose.pushPose();
				part(at.part()).translateAndRotate(pose);
				// The model's x is to the player's left, its y down and its z to the back.
				pose.translate(-at.x(), -at.y(), -at.z());
				pose.scale(at.size(), -at.size(), -at.size());
				pose.rotateDegrees(Axis.YP, at.turned()[1]);
				pose.rotateDegrees(Axis.XP, at.turned()[0]);
				pose.rotateDegrees(Axis.ZP, at.turned()[2]);
				one.item().submit(pose, collector, light, OverlayTexture.NO_OVERLAY, state.outlineColor);
				pose.popPose();
			}
			if (look.wings != null) {
				pose.pushPose();
				pose.translate(0F, 0F, 0.125F);
				equipment.renderLayers(EquipmentClientInfo.LayerType.WINGS, look.wings.asset(), wings, state, look.wings.stack(), pose, collector, light,
					state.outlineColor);
				pose.popPose();
			}
			if (look.block != null) {
				pose.pushPose();
				getParentModel().body.translateAndRotate(pose);
				// Its middle before the chest, the size of a block that's held.
				pose.translate(0F, 0.55F, -0.6F);
				pose.scale(CARRIED, -CARRIED, -CARRIED);
				look.block.submit(pose, collector, light, OverlayTexture.NO_OVERLAY, state.outlineColor);
				pose.popPose();
			} else if (look.entity != null) {
				pose.pushPose();
				getParentModel().body.translateAndRotate(pose);
				pose.translate(0F, 0.95F, -0.6F);
				pose.scale(look.shrink, -look.shrink, -look.shrink);
				// Across the arms, looking to a side.
				pose.rotateDegrees(Axis.YP, 90F);
				look.entity.lightCoords = light;
				var minecraft = Minecraft.getInstance();
				minecraft.getEntityRenderDispatcher().submit(look.entity, minecraft.gameRenderer.gameRenderState().levelRenderState.cameraRenderState, 0, 0, 0, pose, collector);
				pose.popPose();
			}
		}

		private ModelPart part(String name) {
			PlayerModel m = getParentModel();
			return switch (name) {
				case "head" -> m.head;
				case "right_arm" -> m.rightArm;
				case "left_arm" -> m.leftArm;
				case "right_leg" -> m.rightLeg;
				case "left_leg" -> m.leftLeg;
				default -> m.body;
			};
		}
	}
}
