package com.sjims.weldclient;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Riding mods' mobs (Weld's step9l.md §9, bundle format 20). A ridden mob is moved by its rider's game, as a horse is: this one steers it and
 * tells the server where it went.
 */
final class WeldRides {
	private static final Map<EntityType<?>, ContentList.MobRide> RIDES = new HashMap<>();

	private WeldRides() {}

	static void put(EntityType<?> type, ContentList.MobRide ride) {
		RIDES.put(type, ride);
	}

	/** The player who steers it, or null. */
	static LivingEntity steers(Mob mob) {
		ContentList.MobRide ride = RIDES.get(mob.getType());
		return ride != null && ride.speed() != null && mob.getFirstPassenger() instanceof Player player ? player : null;
	}

	/** It turns with its rider; the degrees its body, head and last tick turn with. */
	static float pitch(Player rider) {
		return rider.getXRot() * 0.5f;
	}

	private static boolean flies(Mob mob) {
		ContentList.MobRide ride = RIDES.get(mob.getType());
		return ride != null && ride.flies();
	}

	/** Whether its rider flies it now. */
	static boolean flown(Mob mob) {
		return flies(mob) && steers(mob) != null;
	}

	/** Where to, by the keys they walk with: on the ground as a horse, in the air where they look, and up with the jump key. */
	static Vec3 input(Mob mob, Player rider) {
		float side = rider.xxa * 0.5f;
		float ahead = rider.zza;
		if (!flies(mob)) {
			return new Vec3(side, 0, ahead <= 0 ? ahead * 0.25f : ahead);
		}
		float up = 0;
		if (ahead != 0) {
			float pitch = rider.getXRot() * Mth.DEG_TO_RAD;
			float way = ahead < 0 ? -0.5f : 1;
			ahead = Mth.cos(pitch) * way;
			up = -Mth.sin(pitch) * way;
		}
		return new Vec3(side, rider.isJumping() ? up + 0.5f : up, ahead);
	}

	static float speed(Mob mob) {
		return (float) (mob.getAttributeValue(Attributes.MOVEMENT_SPEED) * RIDES.get(mob.getType()).speed());
	}

	/** A click that would get this player on, so nothing in the hand is used too; the server does it. */
	static InteractionResult click(Mob mob, Player player, InteractionResult otherwise) {
		ContentList.MobRide ride = RIDES.get(mob.getType());
		boolean may = ride != null && otherwise == InteractionResult.PASS && !player.isSecondaryUseActive() && !player.isPassenger() && !mob.isBaby()
			&& mob.getPassengers().size() < Math.max(1, ride.seats().size());
		return may ? InteractionResult.SUCCESS : otherwise;
	}

	static Vec3[] seats(ContentList.MobRide ride) {
		return ride.seats().stream().map(s -> new Vec3(0, s.get(0), s.get(1))).toArray(Vec3[]::new);
	}
}
