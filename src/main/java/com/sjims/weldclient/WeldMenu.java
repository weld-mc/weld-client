package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

/**
 * A mod screen's menu on the client, built from its layout (format 5) the way the server builds it
 * (Weld's menus.rs), so slots and data have the same numbers and the client predicts the clicks and
 * shift-clicks the server allows (bug M6). The server decides; a wrong guess is corrected by its next
 * update.
 */
final class WeldMenu extends AbstractContainerMenu {
	final ContentList.Menu layout;
	private final List<ShiftClicks.Moves> moves;
	private final List<DataSlot> data = new ArrayList<>();

	WeldMenu(MenuType<?> type, int containerId, Inventory inventory, ContentList.Menu layout) {
		super(type, containerId);
		this.layout = layout;
		SimpleContainer storage = new SimpleContainer(layout.slots().size());
		List<WornThings.Slot> worn = layout.id().equals(WornThings.MENU) ? WornThings.places() : null;
		for (int i = 0; i < layout.slots().size(); i++) {
			if (worn != null) {
				addSlot(new WornSlot(storage, i, layout.slots().get(i), worn.get(i)));
				continue;
			}
			addSlot(new LayoutSlot(storage, i, layout.slots().get(i), layout.no_containers()));
		}
		if (layout.player_inventory() != null) {
			addStandardInventorySlots(inventory, layout.player_inventory().get(0), layout.player_inventory().get(1));
		}
		for (int i = 0; i < layout.progress().size(); i++) {
			data.add(addDataSlot(DataSlot.standalone()));
		}
		moves = ShiftClicks.of(layout);
	}

	/** A progress bar's value from the server, 0 to its max. */
	int data(int bar) {
		return Math.clamp(data.get(bar).get(), 0, layout.progress().get(bar).max());
	}

	@Override
	public ItemStack quickMoveStack(Player player, int index) {
		Slot slot = slots.get(index);
		if (!slot.hasItem()) {
			return ItemStack.EMPTY;
		}
		for (ShiftClicks.Moves m : moves) {
			if (index < m.from() || index >= m.fromEnd()) {
				continue;
			}
			ItemStack stack = slot.getItem();
			ItemStack before = stack.copy();
			boolean moved = false;
			for (int[] t : m.targets()) {
				if (moveItemStackTo(stack, t[0], t[1], m.backward())) {
					moved = true;
					break;
				}
			}
			if (!moved) {
				return ItemStack.EMPTY;
			}
			if (stack.isEmpty()) {
				slot.setByPlayer(ItemStack.EMPTY);
			} else {
				slot.setChanged();
			}
			slot.onTake(player, stack);
			return before;
		}
		return ItemStack.EMPTY;
	}

	@Override
	public boolean stillValid(Player player) {
		return true; // the server decides (reach, its block, its mod) and closes the screen
	}

	/** An extra slot (format 18), as Weld's worn_screen.rs has it: one item that goes there, and not off when it's bound. */
	static final class WornSlot extends Slot {
		final WornThings.Slot worn;

		WornSlot(SimpleContainer storage, int index, ContentList.MenuSlot layout, WornThings.Slot worn) {
			super(storage, index, layout.x(), layout.y());
			this.worn = worn;
		}

		@Override
		public boolean mayPlace(ItemStack stack) {
			if (!worn.takes(stack)) {
				return false;
			}
			if (worn.onlyOne(stack)) {
				for (int i = 0; i < container.getContainerSize(); i++) {
					if (i != getContainerSlot() && container.getItem(i).is(stack.getItem())) {
						return false;
					}
				}
			}
			return true;
		}

		@Override
		public boolean mayPickup(Player player) {
			return player.hasInfiniteMaterials() || !EnchantmentHelper.has(getItem(), EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE);
		}

		@Override
		public int getMaxStackSize() {
			return 1;
		}
	}

	/** A screen slot that takes what its layout says. */
	private static final class LayoutSlot extends Slot {
		private final ContentList.MenuSlot layout;
		private final TagKey<net.minecraft.world.item.Item> tag;
		private final boolean noContainers;

		LayoutSlot(SimpleContainer storage, int index, ContentList.MenuSlot layout, boolean noContainers) {
			super(storage, index, layout.x(), layout.y());
			this.layout = layout;
			this.noContainers = noContainers;
			this.tag = layout.accepts().equals("tag") ? TagKey.create(Registries.ITEM, Identifier.parse(layout.accepts_id())) : null;
		}

		@Override
		public boolean mayPlace(ItemStack stack) {
			if (noContainers && !stack.getItem().canFitInsideContainerItems()) {
				return false;
			}
			return switch (layout.accepts()) {
				case "any" -> true;
				case "item" -> net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(layout.accepts_id());
				case "tag" -> stack.is(tag);
				default -> false;
			};
		}
	}
}
