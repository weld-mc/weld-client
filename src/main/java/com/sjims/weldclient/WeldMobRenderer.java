package com.sjims.weldclient;

import java.util.HashMap;
import java.util.Map;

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

/**
 * Draws a mod's mob (format 17) with {@code textures/entity/<name>.png}: the parts the server sent, or a plain box of its size.
 * A part named {@code head} turns to where the mob looks.
 */
final class WeldMobRenderer extends MobRenderer<WeldMobs.WeldMob, LivingEntityRenderState, WeldMobRenderer.Model> {
	/** Where the ground is in a model: its up is down, and it starts a block and a half up. */
	private static final float GROUND = 24;

	private final Identifier texture;

	WeldMobRenderer(EntityRendererProvider.Context context, ContentList.MobKind mob) {
		super(context, new Model(mob.model() == null ? box(mob.width() * 16, mob.height() * 16) : parts(mob.model())), mob.width() / 2);
		texture = mob.identifier().withPath(path -> "textures/entity/" + path + ".png");
	}

	static final class Model extends EntityModel<LivingEntityRenderState> {
		/** Null without one. */
		private final ModelPart head;

		Model(ModelPart root) {
			super(root);
			head = root.createPartLookup().apply("head");
		}

		@Override
		public void setupAnim(LivingEntityRenderState state) {
			super.setupAnim(state);
			if (head != null) {
				head.xRot += state.xRot * (float) (Math.PI / 180);
				head.yRot += state.yRot * (float) (Math.PI / 180);
			}
		}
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
			made.put(p.name(), parent.addOrReplaceChild(p.name(), boxes,
				PartPose.offsetAndRotation(p.at()[0], p.at()[1], p.at()[2], p.turned()[0], p.turned()[1], p.turned()[2])));
		}
		return LayerDefinition.create(mesh, model.texture_width(), model.texture_height()).bakeRoot();
	}

	@Override
	public LivingEntityRenderState createRenderState() {
		return new LivingEntityRenderState();
	}

	@Override
	public Identifier getTextureLocation(LivingEntityRenderState state) {
		return texture;
	}
}
