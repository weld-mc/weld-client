package com.sjims.weldclient;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Items a right-click throws (Weld's step9l.md §9, bundle format 20): the server does it, and the off hand isn't used too. */
public final class ThrownItems {
	private static final Set<Item> ITEMS = new HashSet<>();

	private ThrownItems() {}

	static void add(Item item) {
		ITEMS.add(item);
	}

	public static boolean has(ItemStack stack) {
		return ITEMS.contains(stack.getItem()) && Handshake.patchesOn();
	}
}
