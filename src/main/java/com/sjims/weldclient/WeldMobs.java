package com.sjims.weldclient;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.AnimationState;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * Mods' mobs (format 17): an entity type each, by number after vanilla's, with the server's size and attributes. What a
 * mob does runs on the server; this game only moves and draws it.
 */
public final class WeldMobs {
	private static final Map<EntityType<?>, AttributeSupplier> ATTRIBUTES = new HashMap<>();
	private static final Map<EntityType<?>, List<ContentList.MobAnimation>> ANIMATIONS = new HashMap<>();
	private static final Set<EntityType<?>> USED = new HashSet<>();
	private static final CustomPacketPayload.Type<Handshake.Raw> PLAY = Handshake.type("play");

	private WeldMobs() {}

	/** A mod's mob. Its goals are the server's, so it has none here. */
	static class WeldMob extends PathfinderMob {
		private final List<ContentList.MobAnimation> animations;
		/** Whether, and since when, each of its animations runs. */
		final AnimationState[] playing;
		private boolean swung;

		WeldMob(EntityType<? extends WeldMob> type, Level level) {
			super(type, level);
			animations = ANIMATIONS.getOrDefault(type, List.of());
			playing = new AnimationState[animations.size()];
			Arrays.setAll(playing, i -> new AnimationState());
		}

		@Override
		public void tick() {
			super.tick();
			if (!level().isClientSide()) {
				return;
			}
			boolean swings = isSwinging();
			for (int i = 0; i < playing.length; i++) {
				ContentList.MobAnimation a = animations.get(i);
				switch (a.name()) {
					case "idle" -> playing[i].startIfStopped(tickCount);
					case "walk" -> {} // goes with its steps, WeldMobRenderer
					case "death" -> playing[i].animateWhen(isDeadOrDying(), tickCount);
					default -> {
						if (a.name().equals("attack") && swings && !swung) {
							playing[i].start(tickCount);
						} else if (!a.loops() && !a.holds() && playing[i].isStarted() && playing[i].getTimeInMillis(tickCount) > a.seconds() * 1000) {
							playing[i].stop();
						}
					}
				}
			}
			swung = swings;
		}

		/** As a used block: taken, so nothing in the hand is used too; the server sends the arm's swing if the mod did something. */
		@Override
		protected InteractionResult mobInteract(Player player, InteractionHand hand) {
			return USED.contains(getType()) ? InteractionResult.CONSUME : super.mobInteract(player, hand);
		}

		/** The server says so ({@code play} and {@code stop_playing} in a mod). */
		void play(int animation, boolean start) {
			if (animation < 0 || animation >= playing.length) {
				return;
			}
			if (start) {
				playing[animation].start(tickCount);
			} else {
				playing[animation].stop();
			}
		}
	}

	/** One of kind "monster": the game then offers no lead for it. */
	static final class WeldMonster extends WeldMob implements Enemy {
		WeldMonster(EntityType<? extends WeldMob> type, Level level) {
			super(type, level);
		}
	}

	/** The attributes a mod's mob starts with, or null for any other type ({@code DefaultAttributesMixin}). */
	public static AttributeSupplier attributes(EntityType<?> type) {
		return ATTRIBUTES.get(type);
	}

	static void registerPayload() {
		PayloadTypeRegistry.clientboundPlay().register(PLAY, Handshake.codec(PLAY));
	}

	/** {@code weld:play}: the mob's number, its animation's, and whether it starts. One that's gone meanwhile is nothing. */
	private static void onPlay(byte[] bytes, Level level) {
		try {
			FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
			int mob = buf.readVarInt();
			int animation = buf.readVarInt();
			boolean start = buf.readBoolean();
			if (level != null && level.getEntity(mob) instanceof WeldMob m) {
				m.play(animation, start);
			}
		} catch (RuntimeException e) {
			WeldClient.LOG.debug("Ignored a malformed weld:play payload");
		}
	}

	/** Registers them in order; call after the attributes and before the items (their eggs). */
	static void register(List<ContentList.MobKind> mobs) {
		ClientPlayNetworking.registerGlobalReceiver(PLAY, (payload, ctx) -> onPlay(payload.bytes(), ctx.client().level));
		for (ContentList.MobKind m : mobs) {
			boolean monster = m.kind().equals("monster");
			// Not saved: only a server's world has them, and the game would look for their upgrade rules.
			EntityType.Builder<WeldMob> builder = EntityType.Builder
				.<WeldMob>of(monster ? WeldMonster::new : WeldMob::new, monster ? MobCategory.MONSTER : MobCategory.CREATURE)
				.sized(m.width(), m.height()).eyeHeight(m.eyes()).noLootTable().noSave();
			if (m.fire_immune()) {
				builder.fireImmune();
			}
			if (monster) {
				builder.notInPeaceful();
			}
			ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, m.identifier());
			EntityType<WeldMob> type = Registry.register(BuiltInRegistries.ENTITY_TYPE, key, builder.build(key));
			ATTRIBUTES.put(type, supplier(m));
			if (m.used()) {
				USED.add(type);
			}
			if (m.animations() != null) {
				ANIMATIONS.put(type, m.animations());
			}
			EntityRendererRegistry.register(type, context -> new WeldMobRenderer(context, m));
		}
	}

	/** The server's list; what it leaves out of the ones every mob needs is as vanilla's. */
	private static AttributeSupplier supplier(ContentList.MobKind m) {
		AttributeSupplier.Builder builder = new AttributeSupplier.Builder();
		Set<Attribute> given = new HashSet<>();
		for (ContentList.MobAttribute a : m.attributes()) {
			Attribute attribute = BuiltInRegistries.ATTRIBUTE.getValue(Identifier.parse(a.id()));
			given.add(attribute);
			builder.add(BuiltInRegistries.ATTRIBUTE.wrapAsHolder(attribute), a.value());
		}
		AttributeSupplier usual = Mob.createMobAttributes().build();
		for (Attribute attribute : BuiltInRegistries.ATTRIBUTE) {
			Holder<Attribute> holder = BuiltInRegistries.ATTRIBUTE.wrapAsHolder(attribute);
			if (!given.contains(attribute) && usual.hasAttribute(holder)) {
				builder.add(holder, usual.getBaseValue(holder));
			}
		}
		return builder.build();
	}
}
