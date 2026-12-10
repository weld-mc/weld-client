package com.sjims.weldclient;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.google.gson.Gson;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Weld Client, spike (Weld design, phase2 §3, option B): registers a Weld server's modded blocks and items
 * at startup, from the content list `weld steel world content` writes, in the same order as the server,
 * so both sides give them the same ids and the server can send real ones.
 */
public final class WeldClient implements ModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("Weld Client");

	/** The content list, as the server writes it. */
	record ContentList(String minecraft, int vanilla_blocks, int vanilla_states, int vanilla_items, List<Entry> entries) {}

	record Entry(String kind, String id, String copy_of, String looks_like, String name) {}

	@Override
	public void onInitialize() {
		if (Boolean.getBoolean("weld.spike.lateRegister")) {
			lateRegisterSpike();
		}
		Path file = FabricLoader.getInstance().getConfigDir().resolve("weld-client").resolve("content.json");
		if (!Files.exists(file)) {
			LOG.info("No content list at {}: nothing to register", file);
			return;
		}
		ContentList list;
		try {
			list = new Gson().fromJson(Files.readString(file), ContentList.class);
		} catch (IOException | RuntimeException e) {
			LOG.error("Can't read the content list {}", file, e);
			return;
		}
		// The ids only match if vanilla's do: same game version, nothing else adding blocks or items first.
		int blocks = BuiltInRegistries.BLOCK.size();
		int states = Block.BLOCK_STATE_REGISTRY.size();
		int items = BuiltInRegistries.ITEM.size();
		if (blocks != list.vanilla_blocks() || states != list.vanilla_states() || items != list.vanilla_items()) {
			LOG.error(
				"The server's vanilla content differs from this game's (blocks {} vs {}, states {} vs {}, items {} vs {}): "
					+ "not registering, since the ids wouldn't match",
				list.vanilla_blocks(), blocks, list.vanilla_states(), states, list.vanilla_items(), items);
			return;
		}
		for (Entry entry : list.entries()) {
			switch (entry.kind()) {
				case "block" -> registerBlock(entry);
				case "block_item" -> registerBlockItem(entry);
				case "item" -> registerItem(entry);
				default -> LOG.warn("Unknown kind {} for {}", entry.kind(), entry.id());
			}
		}
		LOG.info(
			"Registered {} block(s) and {} item(s) from {}; block states now {}",
			BuiltInRegistries.BLOCK.size() - blocks, BuiltInRegistries.ITEM.size() - items, file,
			Block.BLOCK_STATE_REGISTRY.size());
	}

	/**
	 * Spike, option A (adding blocks while the game runs, as joining a server would need): 20 seconds
	 * after startup, try to register a block on the game thread and log what happens.
	 */
	private static void lateRegisterSpike() {
		Thread thread = new Thread(() -> {
			try {
				Thread.sleep(20_000);
			} catch (InterruptedException e) {
				return;
			}
			net.minecraft.client.Minecraft.getInstance().execute(() -> {
				try {
					registerBlock(new Entry("block", "weld_spike:late_block", "minecraft:stone", "minecraft:stone", "Late"));
					LOG.info("SPIKE late registration: worked");
				} catch (RuntimeException e) {
					LOG.info("SPIKE late registration: refused: {}", e.toString());
				}
			});
		}, "weld-late-register-spike");
		thread.setDaemon(true);
		thread.start();
	}

	private static void registerBlock(Entry entry) {
		Block source = BuiltInRegistries.BLOCK.getValue(Identifier.parse(entry.copy_of()));
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, Identifier.parse(entry.id()));
		BlockBehaviour.Properties properties = BlockBehaviour.Properties.ofFullCopy(source).setId(key);
		Block block = sameKindAs(source, properties);
		// Fabric's registry module numbers the new block's states, after vanilla's, in the order the
		// server does.
		Registry.register(BuiltInRegistries.BLOCK, key, block);
		for (var state : block.getStateDefinition().getPossibleStates()) {
			LOG.info("  state {} = {}", Block.BLOCK_STATE_REGISTRY.getId(state), state);
		}
		LOG.info(
			"Block {} (id {}, first state {}, {} state(s)) as a {}",
			entry.id(), BuiltInRegistries.BLOCK.getId(block),
			Block.BLOCK_STATE_REGISTRY.getId(block.defaultBlockState()) - block.getStateDefinition().getPossibleStates().indexOf(block.defaultBlockState()),
			block.getStateDefinition().getPossibleStates().size(), block.getClass().getSimpleName());
	}

	/**
	 * A block of the same class as `source`, so it has the same block states. Spike: classes taking only
	 * properties, plus experience-dropping ores.
	 */
	private static Block sameKindAs(Block source, BlockBehaviour.Properties properties) {
		if (source instanceof DropExperienceBlock) {
			return new DropExperienceBlock(ConstantInt.ZERO, properties);
		}
		try {
			Constructor<? extends Block> constructor = source.getClass().getConstructor(BlockBehaviour.Properties.class);
			return constructor.newInstance(properties);
		} catch (ReflectiveOperationException e) {
			LOG.warn("Can't copy the class of {}; using a plain block", source, e);
			return new Block(properties);
		}
	}

	private static void registerBlockItem(Entry entry) {
		Identifier id = Identifier.parse(entry.id());
		Block block = BuiltInRegistries.BLOCK.getValue(id);
		ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id);
		BlockItem item = new BlockItem(block, new Item.Properties().setId(key).useBlockDescriptionPrefix());
		Registry.register(BuiltInRegistries.ITEM, key, item);
		item.registerBlocks(Item.BY_BLOCK, item);
		LOG.info("Block item {} (id {})", entry.id(), BuiltInRegistries.ITEM.getId(item));
	}

	private static void registerItem(Entry entry) {
		ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.parse(entry.id()));
		Item item = new Item(new Item.Properties().setId(key));
		Registry.register(BuiltInRegistries.ITEM, key, item);
		LOG.info("Item {} (id {})", entry.id(), BuiltInRegistries.ITEM.getId(item));
	}
}
