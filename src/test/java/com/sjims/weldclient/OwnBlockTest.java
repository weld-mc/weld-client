package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.stream.Collectors;

import com.google.gson.Gson;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Blocks with states of their own number them as the server does (step9l.md, bug L1): `own.json` is written by the server's own test. */
class OwnBlockTest {
	record Known(String id, OwnBlock.Own own, List<String> order, int[] dampening) {}

	@BeforeAll
	static void game() throws Exception {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		for (var f : new Object[][] {{"frozen", false}, {"unregisteredIntrusiveHolders", new IdentityHashMap<>()}}) {
			Field field = MappedRegistry.class.getDeclaredField((String) f[0]);
			field.setAccessible(true);
			field.set(BuiltInRegistries.BLOCK, f[1]);
		}
	}

	private static List<Known> known() {
		var in = new InputStreamReader(OwnBlockTest.class.getResourceAsStream("/own.json"), StandardCharsets.UTF_8);
		return List.of(new Gson().fromJson(in, Known[].class));
	}

	private static Block make(Known k, Block source) {
		var key = ResourceKey.create(Registries.BLOCK, Identifier.parse(k.id()));
		return OwnBlock.make(k.own(), BlockBehaviour.Properties.ofFullCopy(source).setId(key), false);
	}

	private static <T extends Comparable<T>> String value(BlockState state, Property<T> p) {
		return p.getName() + "=" + p.getName(state.getValue(p));
	}

	@Test
	void theStatesAreInTheServersOrderEachWithItsShapeAndLight() {
		List<Known> all = known();
		assertTrue(all.size() >= 8, "the server's test blocks");
		for (Known k : all) {
			assertNull(k.own().problem(), k.id());
			Block block = make(k, k.id().endsWith("post") ? Blocks.IRON_BLOCK : Blocks.OAK_PLANKS);
			List<BlockState> states = block.getStateDefinition().getPossibleStates();
			assertEquals(k.order(), states.stream().map(s -> block.getStateDefinition().getProperties().stream().map(p -> value(s, p)).collect(Collectors.joining(","))).toList(), k.id());
			assertEquals(k.order().get(k.own().usual()), k.order().get(states.indexOf(block.defaultBlockState())), k.id());
			for (int i = 0; i < states.size(); i++) {
				BlockState s = states.get(i);
				s.initCache();
				AABB whole = s.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
				double top = 0;
				for (double[] b : k.own().shapes()[k.own().shape()[i]]) {
					top = Math.max(top, b[4] / 16);
				}
				assertEquals(top, whole.maxY, 1e-6, k.id() + " " + k.order().get(i));
				assertEquals(k.dampening()[i], s.getLightDampening(), k.id() + " " + k.order().get(i));
				assertEquals(k.own().no_collision(), s.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty(), k.id());
				assertEquals(k.order().get(i).contains("waterlogged=true"), !s.getFluidState().isEmpty(), k.id());
			}
		}
	}

	@Test
	void aBadOneIsRefusedByName() {
		Known chair = known().stream().filter(k -> k.id().endsWith("chair")).findFirst().orElseThrow();
		OwnBlock.Own o = chair.own();
		List<OwnBlock.State> less = new ArrayList<>(o.states());
		less.removeIf(s -> s.name().equals("facing"));
		var fewer = new OwnBlock.Own(less, 0, o.shapes(), new int[12], false, false, "player", false, false, false, List.of(), List.of(), false);
		assertEquals("what it does needs a state it hasn't got", fewer.problem());
		var shapes = new OwnBlock.Own(o.states(), 0, o.shapes(), new int[3], false, false, "player", false, false, false, List.of(), List.of(), false);
		assertTrue(shapes.problem().contains("3 shapes"));
		var box = new OwnBlock.Own(o.states(), 0, new double[][][] {{{0, 0, 0, 99, 1, 1}}}, new int[o.shape().length], false, false, "player", false, false, false, List.of(), List.of(), false);
		assertTrue(box.problem().contains("isn't one"));
	}
}
