package com.sjims.weldclient;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Vector3f;

import net.minecraft.client.animation.AnimationChannel;
import net.minecraft.client.animation.AnimationDefinition;
import net.minecraft.client.animation.Keyframe;
import net.minecraft.client.animation.KeyframeAnimation;
import net.minecraft.client.animation.KeyframeAnimations;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.AnimationState;
import net.minecraft.world.entity.Mob;

/**
 * Draws a mod's mob (format 17) with {@code textures/entity/<name>.png}: the parts the server sent, or a plain box of its size.
 * A part named {@code head} turns to where the mob looks, and its animations play on top of each other.
 */
final class WeldMobRenderer extends MobRenderer<Mob, WeldMobRenderer.State, WeldMobRenderer.Model> {
	/** Where the ground is in a model: its up is down, and it starts a block and a half up. */
	private static final float GROUND = 24;

	/** A walk of one second then makes a round of steps where vanilla's legs do, and is full at a usual pace. */
	private static final float WALK_SPEED = 2, WALK_SIZE = 2.5F;
	/** Before each part's name, as the game keeps "root" for itself. */
	private static final String PART = "weld/";

	private final Identifier texture;
	private final boolean dies;

	WeldMobRenderer(EntityRendererProvider.Context context, ContentList.MobKind mob) {
		super(context, new Model(mob.model() == null ? box(mob.width() * 16, mob.height() * 16) : parts(mob.model()), mob.animations()), mob.width() / 2);
		dies = mob.animations() != null && mob.animations().stream().anyMatch(a -> a.name().equals("death"));
		texture = mob.identifier().withPath(path -> "textures/entity/" + path + ".png");
	}

	static final class State extends LivingEntityRenderState {
		/** As the mob's own, by number. */
		private AnimationState[] playing = {};
	}

	static final class Model extends EntityModel<State> {
		/** Null without one. */
		private final ModelPart head;
		private final KeyframeAnimation[] animations;
		private int walk = -1;

		Model(ModelPart root, List<ContentList.MobAnimation> list) {
			super(root);
			head = root.createPartLookup().apply(PART + "head");
			animations = new KeyframeAnimation[list == null ? 0 : list.size()];
			for (int i = 0; i < animations.length; i++) {
				animations[i] = keyframes(list.get(i)).bake(root);
				if (list.get(i).name().equals("walk")) {
					walk = i;
				}
			}
		}

		@Override
		public void setupAnim(State state) {
			super.setupAnim(state);
			for (int i = 0; i < animations.length && i < state.playing.length; i++) {
				if (i == walk) {
					animations[i].applyWalk(state.walkAnimationPos, state.walkAnimationSpeed, WALK_SPEED, WALK_SIZE);
				} else {
					animations[i].apply(state.playing[i], state.ageInTicks);
				}
			}
			if (head != null) {
				head.xRot += state.xRot * (float) (Math.PI / 180);
				head.yRot += state.yRot * (float) (Math.PI / 180);
			}
		}
	}

	/** An animation as the game's own. */
	private static AnimationDefinition keyframes(ContentList.MobAnimation a) {
		AnimationDefinition.Builder builder = AnimationDefinition.Builder.withLength(a.seconds());
		if (a.loops()) {
			builder.looping();
		}
		for (ContentList.MobMove m : a.moves()) {
			AnimationChannel.Target target = switch (m.channel()) {
				case "rotation" -> AnimationChannel.Targets.ROTATION;
				case "position" -> AnimationChannel.Targets.POSITION;
				default -> AnimationChannel.Targets.SCALE;
			};
			Keyframe[] keys = m.keys().stream()
				.map(k -> new Keyframe(k.at(), value(m.channel(), k.to()), value(m.channel(), k.then() == null ? k.to() : k.then()),
					k.smooth() ? AnimationChannel.Interpolations.CATMULLROM : AnimationChannel.Interpolations.LINEAR))
				.toArray(Keyframe[]::new);
			builder.addAnimation(PART + m.part(), new AnimationChannel(target, keys));
		}
		return builder.build();
	}

	private static Vector3f value(String channel, float[] v) {
		return switch (channel) {
			case "rotation" -> KeyframeAnimations.degreeVec(v[0], v[1], v[2]);
			case "position" -> KeyframeAnimations.posVec(v[0], v[1], v[2]);
			default -> KeyframeAnimations.scaleVec(v[0], v[1], v[2]);
		};
	}

	private static ModelPart box(float width, float height) {
		MeshDefinition mesh = new MeshDefinition();
		mesh.getRoot().addOrReplaceChild("body",
			CubeListBuilder.create().addBox(-width / 2, GROUND - height, -width / 2, width, height, width), PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64).bakeRoot();
	}

	/** The server's list as the game's own parts; {@link ContentList} checked that each comes after its parent. */
	static ModelPart parts(ContentList.MobModel model) {
		MeshDefinition mesh = new MeshDefinition();
		Map<String, PartDefinition> made = new HashMap<>();
		for (ContentList.MobPart p : model.parts()) {
			CubeListBuilder boxes = CubeListBuilder.create();
			for (ContentList.MobBox b : p.boxes()) {
				boxes.texOffs((int) b.uv()[0], (int) b.uv()[1]).mirror(b.mirror())
					.addBox(b.from()[0], b.from()[1], b.from()[2], b.size()[0], b.size()[1], b.size()[2], new CubeDeformation(b.inflate()));
			}
			PartDefinition parent = p.parent() == null ? mesh.getRoot() : made.get(p.parent());
			made.put(p.name(), parent.addOrReplaceChild(PART + p.name(), boxes,
				PartPose.offsetAndRotation(p.at()[0], p.at()[1], p.at()[2], p.turned()[0], p.turned()[1], p.turned()[2])));
		}
		return LayerDefinition.create(mesh, model.texture_width(), model.texture_height()).bakeRoot();
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(Mob mob, State state, float partialTicks) {
		super.extractRenderState(mob, state, partialTicks);
		AnimationState[] playing = ((WeldMobs.Moving) mob).moves().playing;
		if (state.playing.length != playing.length) {
			state.playing = new AnimationState[playing.length];
			Arrays.setAll(state.playing, i -> new AnimationState());
		}
		for (int i = 0; i < state.playing.length; i++) {
			state.playing[i].copyFrom(playing[i]);
		}
	}

	/** A young animal is the same model, as small as its body. */
	@Override
	protected void scale(State state, PoseStack pose) {
		if (state.isBaby) {
			pose.scale(state.ageScale, state.ageScale, state.ageScale);
		}
	}

	/** With a death of its own it doesn't tip over. */
	@Override
	protected float getFlipDegrees() {
		return dies ? 0 : super.getFlipDegrees();
	}

	@Override
	public Identifier getTextureLocation(State state) {
		return texture;
	}
}
