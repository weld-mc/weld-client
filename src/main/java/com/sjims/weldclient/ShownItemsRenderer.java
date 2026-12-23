package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Draws the items a block shows (format 11, {@link ShownItems}), each resting on the point the mod gave. */
final class ShownItemsRenderer implements BlockEntityRenderer<ShownItems.Entity, ShownItemsRenderer.State> {
	/** Degrees a tick: a full turn in about six seconds, as a dropped item. */
	private static final float SPIN = 180F / (float) Math.PI / 20F;

	private final ItemModelResolver models;

	ShownItemsRenderer(BlockEntityRendererProvider.Context context) {
		models = context.itemModelResolver();
	}

	/** One item: where, how, and its own light (the block itself may be solid, so dark inside). */
	private record One(ContentList.Shown at, ItemStackRenderState item, int light) {}

	static final class State extends BlockEntityRenderState {
		private final List<One> items = new ArrayList<>();
		private float turn;
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(ShownItems.Entity entity, State state, float partialTicks, Vec3 camera,
			ModelFeatureRenderer.CrumblingOverlay breaking) {
		BlockEntityRenderer.super.extractRenderState(entity, state, partialTicks, camera, breaking);
		state.items.clear();
		Level level = entity.getLevel();
		List<ContentList.Shown> shows = ShownItems.of(entity.getBlockState().getBlock());
		for (int i = 0; i < shows.size(); i++) {
			ItemStack stack = entity.shown(i);
			if (stack.isEmpty()) {
				continue;
			}
			ContentList.Shown at = shows.get(i);
			ItemStackRenderState item = new ItemStackRenderState();
			models.updateForTopItem(item, stack, ItemDisplayContext.FIXED, level, null, (int) entity.getBlockPos().asLong() + i);
			state.items.add(new One(at, item, level == null ? state.lightCoords : light(level, entity.getBlockPos(), at)));
		}
		// Kept small, so a world that has run for months still turns smoothly.
		state.turn = level == null ? 0 : (level.getGameTime() % 72000 + partialTicks) * SPIN % 360F;
	}

	/** Of the block the item is in; a hair above its point, so an item on top gets the light on top. */
	private static int light(Level level, BlockPos pos, ContentList.Shown at) {
		return LightCoordsUtil.getLightCoords(level, BlockPos.containing(pos.getX() + at.x(), pos.getY() + at.y() + 0.01, pos.getZ() + at.z()));
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		for (One one : state.items) {
			ContentList.Shown at = one.at();
			AABB box = one.item().getModelBoundingBox();
			pose.pushPose();
			pose.translate(at.x(), at.y() + lift(at, box), at.z());
			if (at.spins()) {
				pose.rotateDegrees(Axis.YP, state.turn);
			}
			if (at.flat()) {
				pose.rotateDegrees(Axis.XP, 90F);
			}
			pose.scale(at.size(), at.size(), at.size());
			one.item().submit(pose, collector, one.light(), OverlayTexture.NO_OVERLAY, 0);
			pose.popPose();
		}
	}

	/** How far up the item goes so its lowest part is at its point: lying down, the model's far side is below. */
	static float lift(ContentList.Shown at, AABB box) {
		return (float) (at.flat() ? box.maxZ : -box.minY) * at.size();
	}
}
