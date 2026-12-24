package com.sjims.weldclient.mixin;

import com.sjims.weldclient.WornThings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The inventory's button for the extra slots (WornThings). */
@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin extends AbstractRecipeBookScreen<InventoryMenu> {
	@Unique
	private Button weld$worn;

	private InventoryScreenMixin(InventoryMenu menu, RecipeBookComponent<?> book, Inventory inventory, Component title) {
		super(menu, book, inventory, title);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void weld$addButton(CallbackInfo ci) {
		weld$worn = minecraft.player.hasInfiniteMaterials() ? null : WornThings.button(leftPos, topPos);
		if (weld$worn != null) {
			addRenderableWidget(weld$worn);
		}
	}

	@Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("HEAD"))
	private void weld$followRecipeBook(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial, CallbackInfo ci) {
		if (weld$worn != null) {
			WornThings.follow(weld$worn, leftPos);
		}
	}
}
