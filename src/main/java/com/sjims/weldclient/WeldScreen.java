package com.sjims.weldclient;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;

/**
 * Draws a mod screen from its layout: the mod's background (or a plain panel with slot squares), the
 * progress bars, and buttons that send their place in the list (the server runs the mod's hook).
 */
final class WeldScreen extends AbstractContainerScreen<WeldMenu> {
	private static final Identifier SLOT = Identifier.withDefaultNamespace("container/slot");
	private static final int LABEL_COLOR = 0xFF404040;

	WeldScreen(WeldMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title, menu.layout.width(), menu.layout.height());
		titleLabelX = menu.layout.title().get(0);
		titleLabelY = menu.layout.title().get(1);
		if (menu.layout.player_inventory() != null) {
			inventoryLabelX = menu.layout.player_inventory().get(0);
			inventoryLabelY = menu.layout.player_inventory().get(1) - 12;
		}
	}

	@Override
	protected void init() {
		super.init();
		var buttons = menu.layout.buttons();
		for (int i = 0; i < buttons.size(); i++) {
			ContentList.Button b = buttons.get(i);
			int id = i;
			addRenderableWidget(Button.builder(Component.literal(b.label() == null ? "" : b.label()),
				press -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id))
				.bounds(leftPos + b.x(), topPos + b.y(), b.width(), b.height()).build());
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
		super.extractBackground(g, mouseX, mouseY, partial);
		ContentList.Menu l = menu.layout;
		if (l.background() != null) {
			g.blit(RenderPipelines.GUI_TEXTURED, Identifier.parse(l.background()), leftPos, topPos, 0f, 0f, imageWidth, imageHeight, 256, 256);
		} else {
			panel(g);
		}
		for (var s : menu.slots) {
			if (s instanceof WeldMenu.WornSlot worn && !s.hasItem()) {
				WornThings.icon(g, worn.worn, leftPos + s.x, topPos + s.y);
			}
		}
		for (int i = 0; i < l.progress().size(); i++) {
			bar(g, l.progress().get(i), menu.data(i));
		}
	}

	/** An empty extra slot says what it's for. */
	@Override
	protected void extractTooltip(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		super.extractTooltip(g, mouseX, mouseY);
		if (hoveredSlot instanceof WeldMenu.WornSlot s && !s.hasItem() && menu.getCarried().isEmpty()) {
			g.setTooltipForNextFrame(font, s.worn.name(), mouseX, mouseY);
		}
	}

	/** A plain window in vanilla's colours, with a square under every slot. */
	private void panel(GuiGraphicsExtractor g) {
		int x = leftPos, y = topPos, w = imageWidth, h = imageHeight;
		g.fill(x, y, x + w, y + h, 0xFF000000);
		g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFFFFFFFF);
		g.fill(x + 2, y + 2, x + w - 1, y + h - 1, 0xFF555555);
		g.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0xFFC6C6C6);
		for (var s : menu.slots) {
			g.blitSprite(RenderPipelines.GUI_TEXTURED, SLOT, leftPos + s.x - 1, topPos + s.y - 1, 18, 18);
		}
	}

	/** A progress bar: as much of its sprite as the value is of the max, from the side it grows from. */
	private void bar(GuiGraphicsExtractor g, ContentList.Progress p, int value) {
		if (value <= 0) {
			return;
		}
		Identifier sprite = Identifier.parse(p.sprite());
		int w = p.width(), h = p.height(), x = leftPos + p.x(), y = topPos + p.y();
		float part = (float) value / p.max();
		int across = Mth.ceil(part * w), down = Mth.ceil(part * h);
		switch (p.towards()) {
			case "right" -> g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, w, h, 0, 0, x, y, across, h);
			case "left" -> g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, w, h, w - across, 0, x + w - across, y, across, h);
			case "down" -> g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, w, h, 0, 0, x, y, w, down);
			default -> g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, w, h, 0, h - down, x, y + h - down, w, down);
		}
	}

	@Override
	protected void extractLabels(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		if (menu.layout.player_inventory() != null) {
			super.extractLabels(g, mouseX, mouseY);
		} else {
			g.text(font, title, titleLabelX, titleLabelY, LABEL_COLOR, false);
		}
		ClientParts.drawScreen(g, font, menu.layout); // mods' client code, over the screen (8f)
	}

	/** The mod screen's layout (its place in the content list's menus names it). */
	ContentList.Menu layout() {
		return menu.layout;
	}
}
