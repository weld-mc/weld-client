package com.sjims.weldclient;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.InfestedBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.WoodType;

/**
 * Makes a block of the same kind as a vanilla one (Weld's step9l.md, F2): stairs from stairs, a door from a door. What a class's
 * constructor wants beside the properties (a door's set type, a stair's base) comes from the copied block's own fields, by type. A kind
 * where that doesn't say which is refused, by name; {@code BlockCopiesTest} makes every vanilla block again and compares it.
 */
public final class BlockCopies {
	/** Every block made for a mod, and what it copies: the game colours blocks by a list of them. */
	private static final Map<Block, Block> MADE = new LinkedHashMap<>();

	private BlockCopies() {}

	public static Map<Block, Block> made() {
		return MADE;
	}

	static void remember(Block copy, Block source) {
		MADE.put(copy, source);
	}

	/** The item that places a copy of {@code source}: a door's puts down both halves, a lily pad's goes on water. */
	static BlockItem item(Block source, Block copy, Item.Properties properties) {
		if (source instanceof SignBlock) {
			return Signs.item(copy, properties);
		}
		Item own = source.asItem();
		if (own.getClass() == DoubleHighBlockItem.class) {
			return new DoubleHighBlockItem(copy, properties);
		}
		return own.getClass() == PlaceOnWaterBlockItem.class ? new PlaceOnWaterBlockItem(copy, properties) : new BlockItem(copy, properties);
	}

	/** A constructor, and what it's called with; the place of the properties is null. */
	record Recipe(Constructor<?> constructor, Object[] args) {
		Block make(BlockBehaviour.Properties properties) {
			Object[] all = args.clone();
			Class<?>[] types = constructor.getParameterTypes();
			for (int i = 0; i < all.length; i++) {
				if (types[i] == BlockBehaviour.Properties.class) {
					all[i] = properties;
				}
			}
			try {
				return (Block) constructor.newInstance(all);
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException("a copy of " + constructor.getDeclaringClass().getSimpleName() + " couldn't be made", e);
			}
		}
	}

	/** Why a block like {@code source} can't be made; null when it can. */
	static String problem(Block source) {
		if (source instanceof EntityBlock && !(source instanceof SignBlock)) {
			return "it holds something of its own (a block entity)";
		}
		// These put themselves in a table of the game, in place of vanilla's own.
		if (source instanceof FlowerPotBlock || source instanceof InfestedBlock) {
			return "a " + source.getClass().getSimpleName() + " goes with one other block";
		}
		return recipe(source) == null ? "Weld Client can't make another " + source.getClass().getSimpleName() : null;
	}

	/** A block like {@code source} with these properties. */
	static Block make(Block source, BlockBehaviour.Properties properties) {
		Recipe r = recipe(source);
		if (r == null) {
			throw new IllegalStateException(problem(source));
		}
		return r.make(properties);
	}

	/** As {@link #make(Block, BlockBehaviour.Properties)}, for a block of this name: a sign goes by it. */
	static Block make(Block source, BlockBehaviour.Properties properties, Identifier id) {
		Recipe r = source instanceof SignBlock ? recipe(source) : null;
		if (r == null) {
			return make(source, properties);
		}
		Object[] args = r.args().clone();
		for (int i = 0; i < args.length; i++) {
			if (args[i] instanceof WoodType wood) {
				args[i] = Signs.type(id, wood);
			}
		}
		Block sign = new Recipe(r.constructor(), args).make(properties);
		Signs.add(sign);
		return sign;
	}

	/** The constructor that takes the most of what the block has, all of it known; null when none is. */
	static Recipe recipe(Block source) {
		return Stream.of(source.getClass().getDeclaredConstructors())
			.sorted(Comparator.comparingInt((Constructor<?> c) -> c.getParameterCount()).reversed())
			.map(c -> fill(c, source)).filter(r -> r != null).findFirst().orElse(null);
	}

	private static Recipe fill(Constructor<?> constructor, Block source) {
		Class<?>[] types = constructor.getParameterTypes();
		if (Stream.of(types).filter(t -> t == BlockBehaviour.Properties.class).count() != 1) {
			return null;
		}
		Object[] args = new Object[types.length];
		for (int i = 0; i < types.length; i++) {
			if (types[i] == BlockBehaviour.Properties.class) {
				continue;
			}
			Class<?> type = types[i];
			// Two of a kind: which is which isn't known.
			if (Stream.of(types).filter(t -> t == type).count() != 1) {
				return null;
			}
			List<Object> found = values(source, type);
			if (found.size() != 1) {
				return null;
			}
			args[i] = found.getFirst();
		}
		constructor.setAccessible(true);
		return new Recipe(constructor, args);
	}

	/** The values of the block's fields of this type, those of {@link Block} itself aside. */
	private static List<Object> values(Block source, Class<?> type) {
		List<Object> found = new ArrayList<>();
		for (Class<?> c = source.getClass(); c != Block.class; c = c.getSuperclass()) {
			for (Field f : c.getDeclaredFields()) {
				if (!Modifier.isStatic(f.getModifiers()) && f.getType() == type) {
					f.setAccessible(true);
					try {
						found.add(f.get(source));
					} catch (IllegalAccessException e) {
						throw new IllegalStateException(e);
					}
				}
			}
		}
		return found;
	}
}
