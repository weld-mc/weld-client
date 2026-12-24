package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Blocks of vanilla's kinds (step9l.md, bug L2): every vanilla block is made again and is the same. */
class BlockCopiesTest {
	@BeforeAll
	static void game() throws Exception {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		// A block can only be made while the registry takes new ones.
		field(MappedRegistry.class, "frozen").setBoolean(BuiltInRegistries.BLOCK, false);
		field(MappedRegistry.class, "unregisteredIntrusiveHolders").set(BuiltInRegistries.BLOCK, new IdentityHashMap<>());
	}

	private static Field field(Class<?> c, String name) throws Exception {
		Field f = c.getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}

	@Test
	void everyVanillaBlockCanBeMadeAgainOrSaysWhyNot() throws Exception {
		Map<String, TreeSet<String>> refused = new TreeMap<>();
		List<String> differs = new ArrayList<>();
		int made = 0;
		for (Block source : BuiltInRegistries.BLOCK) {
			String name = BuiltInRegistries.BLOCK.getKey(source).getPath();
			if (name.equals("scaffolding")) {
				continue; // its shape asks for its item, which this copy has none of
			}
			if (BlockCopies.problem(source) != null) {
				refused.computeIfAbsent(source.getClass().getSimpleName(), k -> new TreeSet<>()).add(name);
				continue;
			}
			ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("gems", name));
			Block copy = BlockCopies.make(source, BlockBehaviour.Properties.ofFullCopy(source).setId(key));
			made++;
			String d = difference(source, copy);
			if (d != null) {
				differs.add(name + ": " + d);
			}
		}
		assertEquals(List.of(), differs);
		assertEquals(1074, made);
		// Weld's server refuses the same ones at its start (weld_api's `block_kinds.rs`): both lists change together.
		refused.values().forEach(names -> names.removeIf(n -> BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(n)) instanceof EntityBlock));
		refused.values().removeIf(TreeSet::isEmpty);
		assertEquals(Set.of("AmethystClusterBlock", "AttachedStemBlock", "CandleCakeBlock", "FlowerPotBlock", "InfestedBlock", "InfestedRotatedPillarBlock", "StemBlock"), refused.keySet());
	}

	/** A mod's sign has a wood type of its own, and vanilla's block entity goes with it. */
	@Test
	void aSignIsOfItsOwnWood() {
		for (String end : List.of("sign", "wall_sign", "hanging_sign", "wall_hanging_sign")) {
			Identifier id = Identifier.fromNamespaceAndPath("gems", "ruby_" + end);
			Block source = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("cherry_" + end));
			Block copy = BlockCopies.make(source, BlockBehaviour.Properties.ofFullCopy(source).setId(ResourceKey.create(Registries.BLOCK, id)), id);
			assertEquals("gems:ruby", SignBlock.getWoodType(copy).name());
			boolean hangs = end.contains("hanging");
			assertEquals(!hangs, Signs.accepts(BlockEntityTypes.SIGN, copy));
			assertEquals(hangs, Signs.accepts(BlockEntityTypes.HANGING_SIGN, copy));
			assertEquals(false, Signs.accepts(BlockEntityTypes.SIGN, source));
		}
	}

	private static String difference(Block a, Block b) throws Exception {
		if (a.getClass() != b.getClass()) {
			return "another class";
		}
		for (Class<?> c = a.getClass(); c != Block.class; c = c.getSuperclass()) {
			for (Field f : c.getDeclaredFields()) {
				if (Modifier.isStatic(f.getModifiers()) || java.util.function.Function.class.isAssignableFrom(f.getType()) || Map.class.isAssignableFrom(f.getType())) {
					continue;
				}
				f.setAccessible(true);
				Object x = f.get(a), y = f.get(b);
				if (x != y && !(x != null && x.equals(y)) && !String.valueOf(x).replaceAll("@[0-9a-f]+|Block\\{[^}]*}", "").equals(String.valueOf(y).replaceAll("@[0-9a-f]+|Block\\{[^}]*}", ""))) {
					return f.getName() + " is " + y + ", not " + x;
				}
			}
		}
		List<BlockState> as = a.getStateDefinition().getPossibleStates(), bs = b.getStateDefinition().getPossibleStates();
		if (as.size() != bs.size() || as.indexOf(a.defaultBlockState()) != bs.indexOf(b.defaultBlockState())) {
			return "other states";
		}
		for (int i = 0; i < as.size(); i++) {
			BlockState x = as.get(i), y = bs.get(i);
			if (!x.getValues().toList().toString().equals(y.getValues().toList().toString())) {
				return "state " + i + " is " + y + ", not " + x;
			}
			if (x.getLightEmission() != y.getLightEmission() || x.getSoundType() != y.getSoundType()
				|| !x.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs().equals(y.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs())
				|| !x.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs().equals(y.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs())) {
				return "state " + x + " looks or sounds different";
			}
		}
		return null;
	}
}
