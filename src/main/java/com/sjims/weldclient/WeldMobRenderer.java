package com.sjims.weldclient;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;

/** Draws a mod's mob (format 17): a plain box of its size, with {@code textures/entity/<name>.png}. */
final class WeldMobRenderer extends MobRenderer<WeldMobs.WeldMob, LivingEntityRenderState, WeldMobRenderer.Box> {
	/** Where the ground is in a model: its up is down, and it starts a block and a half up. */
	private static final float GROUND = 24;

	private final Identifier texture;

	WeldMobRenderer(EntityRendererProvider.Context context, ContentList.MobKind mob) {
		super(context, new Box(box(mob.width() * 16, mob.height() * 16)), mob.width() / 2);
		texture = mob.identifier().withPath(path -> "textures/entity/" + path + ".png");
	}

	static final class Box extends EntityModel<LivingEntityRenderState> {
		Box(ModelPart root) {
			super(root);
		}
	}

	private static ModelPart box(float width, float height) {
		MeshDefinition mesh = new MeshDefinition();
		mesh.getRoot().addOrReplaceChild("body",
			CubeListBuilder.create().addBox(-width / 2, GROUND - height, -width / 2, width, height, width), PartPose.ZERO);
		return LayerDefinition.create(mesh, 64, 64).bakeRoot();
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
