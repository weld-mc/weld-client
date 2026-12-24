package com.sjims.weldclient;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.HangingSignItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CeilingHangingSignBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.state.properties.WoodType;

/**
 * Mods' signs (Weld's step9m.md §3): vanilla's four kinds of sign, whose names end as vanilla's do. Each wood has a type of its own, by which
 * the editing screen finds its picture, {@code textures/gui/signs/<wood>.png} of the mod; without one it's that of the wood copied.
 */
public final class Signs {
	/** The mods' wood types by name, "example_gems:gemwood", and the vanilla one each is like. */
	private static final Map<String, WoodType> LIKE = new HashMap<>();
	private static final Set<Block> ALL = new HashSet<>();

	private Signs() {}

	/** The wood type for a sign of this name that's like {@code source}. */
	static WoodType type(Identifier sign, WoodType source) {
		String wood = sign.getPath().replaceFirst("(_wall)?(_hanging)?_sign$", "");
		String name = sign.getNamespace() + ":" + wood;
		LIKE.put(name, source);
		return new WoodType(name, source.setType(), source.soundType(), source.hangingSignSoundType(), source.fenceGateClose(), source.fenceGateOpen());
	}

	static void add(Block block) {
		if (block instanceof SignBlock) {
			ALL.add(block);
		}
	}

	/** Whether vanilla's block entity of signs goes with this block, which its own list doesn't have (BlockEntityTypeMixin). */
	public static boolean accepts(BlockEntityType<?> type, Block block) {
		if (type != BlockEntityTypes.SIGN && type != BlockEntityTypes.HANGING_SIGN || !ALL.contains(block)) {
			return false;
		}
		boolean hangs = block instanceof CeilingHangingSignBlock || block instanceof WallHangingSignBlock;
		return hangs == (type == BlockEntityTypes.HANGING_SIGN);
	}

	/** The item of a sign that stands or hangs: it also puts the one of its wall up. */
	static BlockItem item(Block sign, Item.Properties properties) {
		Identifier id = BuiltInRegistries.BLOCK.getKey(sign);
		boolean hangs = sign instanceof CeilingHangingSignBlock;
		String end = hangs ? "_hanging_sign" : "_sign";
		String root = id.getPath().substring(0, id.getPath().length() - end.length());
		Block wall = BuiltInRegistries.BLOCK.getValue(id.withPath(root + "_wall" + end));
		return hangs ? new HangingSignItem(sign, wall, properties) : new StandingAndWallBlockItem(sign, wall, Direction.DOWN, properties);
	}

	/** The editing screen's picture, for the path the game asks for. */
	public static Identifier picture(String path) {
		int slash = path.lastIndexOf('/') + 1;
		String name = path.substring(slash).replaceFirst("\\.png$", "");
		WoodType like = LIKE.get(name);
		if (like == null) {
			return Identifier.withDefaultNamespace(path);
		}
		Identifier wood = Identifier.parse(name);
		Identifier own = wood.withPath(path.substring(0, slash) + wood.getPath() + ".png");
		boolean there = Minecraft.getInstance().getResourceManager().getResource(own).isPresent();
		return there ? own : Identifier.withDefaultNamespace(path.substring(0, slash) + like.name() + ".png");
	}
}
