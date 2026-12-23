package com.sjims.weldclient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;

/**
 * Blocks that show what's in them (format 11): a pedestal, a cutting board. The server sends only the shown stacks, as
 * the block entity's data; {@link ShownItemsRenderer} draws them. One block entity type, {@code weld:block}, for every
 * such block, with the number it has on the server.
 */
final class ShownItems {
	static final Identifier TYPE_ID = Identifier.fromNamespaceAndPath("weld", "block");
	/** What each such block shows, in the order the server numbers it. */
	private static final Map<Block, List<ContentList.Shown>> SHOWS = new HashMap<>();
	private static BlockEntityType<Entity> type;

	private ShownItems() {}

	/** A block of the same class as {@code source}, with a block entity. */
	static Block block(Class<? extends Block> source, BlockBehaviour.Properties properties) {
		if (source == DropExperienceBlock.class) {
			return new Experience(properties);
		}
		return source == RedstoneLampBlock.class ? new Lamp(properties) : new Plain(properties);
	}

	static void add(Block block, List<ContentList.Shown> shows) {
		SHOWS.put(block, shows);
	}

	static List<ContentList.Shown> of(Block block) {
		return SHOWS.getOrDefault(block, List.of());
	}

	/** Registers the type, once every block is there; nothing when none shows anything. */
	static void registerType() {
		if (!SHOWS.isEmpty()) {
			type = new BlockEntityType<>(Entity::new, java.util.Set.copyOf(SHOWS.keySet()));
			Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, ResourceKey.create(Registries.BLOCK_ENTITY_TYPE, TYPE_ID), type);
		}
	}

	static BlockEntityType<Entity> type() {
		return type;
	}

	/** The shown stacks of one block. */
	static final class Entity extends BlockEntity {
		private ItemStack[] shown = {};

		Entity(BlockPos pos, BlockState state) {
			super(type, pos, state);
		}

		/** The {@code n}-th thing it shows; empty when there's nothing in that slot. */
		ItemStack shown(int n) {
			return n < shown.length ? shown[n] : ItemStack.EMPTY;
		}

		@Override
		protected void loadAdditional(ValueInput input) {
			super.loadAdditional(input);
			ValueInput stacks = input.childOrEmpty("shown");
			ItemStack[] now = new ItemStack[of(getBlockState().getBlock()).size()];
			for (int i = 0; i < now.length; i++) {
				now[i] = stacks.read(Integer.toString(i), ItemStack.CODEC).orElse(ItemStack.EMPTY);
			}
			shown = now;
		}
	}

	private static final class Plain extends Block implements EntityBlock {
		Plain(BlockBehaviour.Properties properties) {
			super(properties);
		}

		@Override
		public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
			return new Entity(pos, state);
		}
	}

	private static final class Experience extends DropExperienceBlock implements EntityBlock {
		Experience(BlockBehaviour.Properties properties) {
			super(ConstantInt.ZERO, properties);
		}

		@Override
		public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
			return new Entity(pos, state);
		}
	}

	private static final class Lamp extends RedstoneLampBlock implements EntityBlock {
		Lamp(BlockBehaviour.Properties properties) {
			super(properties);
		}

		@Override
		public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
			return new Entity(pos, state);
		}
	}
}
