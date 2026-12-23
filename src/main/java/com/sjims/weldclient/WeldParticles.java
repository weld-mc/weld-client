package com.sjims.weldclient;

import java.util.List;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.LightCoordsUtil;

/**
 * The server's mods' particles (format 13): each a type without a payload, drawn by one class from the bundle's
 * settings. {@code ParticleResourcesMixin} tells the game how, when it makes its list of particles.
 */
public final class WeldParticles {
	/** What the game needs to draw one: its type and settings. */
	public record Kind(SimpleParticleType type, ContentList.ParticleKind settings) {}

	private static volatile List<Kind> kinds = List.of();

	private WeldParticles() {}

	/** Registers the types, in the server's order. */
	static void register(List<ContentList.ParticleKind> particles) {
		kinds = particles.stream().map(p -> new Kind(Registry.register(BuiltInRegistries.PARTICLE_TYPE, p.identifier(), new Type(p.always_shown())), p)).toList();
	}

	public static List<Kind> kinds() {
		return kinds;
	}

	/** One particle, or none when a mod's own {@code particles/<name>.json} gave it no picture. */
	public static Drawn draw(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, SpriteSet sprites, ContentList.ParticleKind s) {
		try {
			return new Drawn(level, x, y, z, xd, yd, zd, sprites, s);
		} catch (IndexOutOfBoundsException | NullPointerException e) {
			return null;
		}
	}

	/** Vanilla's constructor is protected. */
	private static final class Type extends SimpleParticleType {
		Type(boolean alwaysShown) {
			super(alwaysShown);
		}
	}

	/** One particle. */
	public static final class Drawn extends SingleQuadParticle {
		private final SpriteSet sprites;
		private final boolean glows;
		private final boolean fades;

		public Drawn(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, SpriteSet sprites, ContentList.ParticleKind s) {
			super(level, x, y, z, sprites.first());
			this.sprites = sprites;
			this.glows = s.glows();
			this.fades = s.fades();
			this.xd = xd;
			this.yd = yd;
			this.zd = zd;
			this.gravity = s.gravity();
			this.friction = 0.98F;
			this.hasPhysics = s.collides();
			// The quad reaches this far to each side.
			this.quadSize = s.size() / 2;
			// Up to a fifth longer, so a burst doesn't go out all at once.
			this.lifetime = s.lasts() + this.random.nextInt(s.lasts() / 5 + 1);
			setColor((s.tint() >> 16 & 0xFF) / 255F, (s.tint() >> 8 & 0xFF) / 255F, (s.tint() & 0xFF) / 255F);
			setSpriteFromAge(sprites);
		}

		@Override
		public void tick() {
			super.tick();
			if (!this.removed) {
				setSpriteFromAge(this.sprites);
				if (this.fades) {
					setAlpha(alpha(this.age, this.lifetime));
				}
			}
		}

		@Override
		protected int getLightCoords(float partialTick) {
			return this.glows ? LightCoordsUtil.FULL_BRIGHT : super.getLightCoords(partialTick);
		}

		@Override
		protected Layer getLayer() {
			return Layer.TRANSLUCENT;
		}
	}

	/** How solid a fading particle is: whole for half its life, then going out. */
	static float alpha(int age, int lifetime) {
		return Math.clamp(2F * (lifetime - age) / lifetime, 0F, 1F);
	}
}
