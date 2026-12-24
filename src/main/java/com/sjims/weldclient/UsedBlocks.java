package com.sjims.weldclient;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import net.minecraft.world.level.block.Block;

/**
 * The modded blocks with a right-click hook on the server (`on_used`, bundle format 8). The client can't run
 * the hook, so it takes the click for them, as for a crafting table: without this it predicts the held block's
 * placement and plays its sound while the server runs the hook (bug U1). Registered once per game, as the
 * blocks are.
 */
public final class UsedBlocks {
	private static final Set<Block> USED = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

	/** Vanilla blocks a mod keeps something in (format 20): as any block with a block entity, pistons leave them. */
	private static final Set<Block> KEPT = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

	private UsedBlocks() {}

	static void keep(Block block) {
		KEPT.add(block);
		USED.add(block);
	}

	/** Whether {@code block} is vanilla's, and a mod keeps something in it. */
	public static boolean keeps(Block block) {
		return KEPT.contains(block);
	}

	static void add(Block block) {
		USED.add(block);
	}

	/** Whether a right-click on {@code block} is the server's hook to answer. */
	public static boolean has(Block block) {
		return USED.contains(block);
	}
}
