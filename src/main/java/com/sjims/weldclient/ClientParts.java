package com.sjims.weldclient;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.AtlasIds;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * The game's side of the running client parts (Weld design client.md 8f): started at <i>Ready</i> (the player said
 * yes), fed from the client tick (the player's snapshot, key and screen changes, ticks), drawn on the HUD and over
 * their mod screens, ended at disconnect. A part that's stopped loses its drawings, the player gets a chat line and
 * the server {@code weld:code_off}.
 */
final class ClientParts implements PartRunner.Host {
	static final CustomPacketPayload.Type<Handshake.Raw> CODE_OFF = Handshake.type("code_off");
	/** Messages between a mod's parts, both ways ({@link ModMessages}). */
	static final CustomPacketPayload.Type<Handshake.Raw> MOD = Handshake.type("mod");
	private static final ClientParts INSTANCE = new ClientParts();

	/** A HUD group as its part last set it. */
	record Group(String anchor, int x, int y, List<GuestAbi.Draw> elements) {}

	/** What a part draws over its screen, for the screen's opening it was set in. */
	record ScreenList(long opening, List<GuestAbi.Draw> elements) {}

	private ContentList content;
	private final List<PartRunner> running = new CopyOnWriteArrayList<>();
	private final Map<PartRunner, AtomicReferenceArray<Group>> hud = new ConcurrentHashMap<>();
	private final Map<PartRunner, ScreenList> screens = new ConcurrentHashMap<>();
	private final Map<PartRunner, AtomicLong> opensSent = new ConcurrentHashMap<>();
	private final Watchdog watchdog = new Watchdog(Watchdog.Limits.DEFAULT, Watchdog.Clock.SYSTEM);
	private boolean watching;
	/** Set at <i>Ready</i>; the parts start when play begins (configuration has no play connection yet). */
	private volatile boolean startAtJoin;
	/**
	 * Between the join and the parts' start (they load meanwhile): messages the server sends then wait here, at
	 * most {@link PartRunner#MAX_MESSAGES_WAITING}, so a join's first message isn't lost. The client thread's own.
	 */
	private boolean starting;
	private final List<ModMessages.Message> early = new java.util.ArrayList<>();
	// The client thread's own.
	private boolean[] keysDown = new boolean[0];
	private int openScreen = -1;
	private long lastDropLog;

	private ClientParts() {}

	static void registerPayload() {
		PayloadTypeRegistry.serverboundPlay().register(CODE_OFF, Handshake.codec(CODE_OFF));
		PayloadTypeRegistry.serverboundPlay().register(MOD, Handshake.codec(MOD));
		PayloadTypeRegistry.clientboundPlay().register(MOD, Handshake.codec(MOD));
	}

	/** At startup, for a bundle with client code. */
	static void register(ContentList content) {
		if (content.code() == null || content.code().isEmpty()) {
			return;
		}
		INSTANCE.content = content;
		ClientTickEvents.END_CLIENT_TICK.register(INSTANCE::tick);
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			if (INSTANCE.startAtJoin) {
				INSTANCE.startAtJoin = false;
				client.execute(() -> INSTANCE.starting = true);
				ClientCode.loaded().thenAccept(parts -> client.execute(() -> INSTANCE.start(parts)));
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(MOD, (payload, ctx) -> INSTANCE.received(payload.bytes()));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> INSTANCE.endAll());
		net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents.DISCONNECT.register((handler, client) -> INSTANCE.startAtJoin = false);
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("weld_client", "code"), INSTANCE::drawHud);
	}

	/**
	 * At <i>Ready</i> (the network thread, the player having said yes): the started bundle's parts start when play
	 * begins, once loaded, on the client thread.
	 */
	static void join() {
		if (INSTANCE.content != null) {
			INSTANCE.startAtJoin = true;
		}
	}

	private void start(List<CodeCheck.Part> parts) {
		Minecraft mc = Minecraft.getInstance();
		List<ModMessages.Message> waiting = List.copyOf(early);
		early.clear();
		starting = false;
		if (mc.getConnection() == null || !running.isEmpty()) {
			return; // left before the parts were ready, or already running
		}
		// The server learns which parts don't run here (refused at the start, or all code off), so its
		// `has_client_code` is right.
		for (ContentList.Code code : content.code()) {
			if (watchdog.allOff() || parts.stream().noneMatch(p -> p.code().mod().equals(code.mod()))) {
				codeOff(code.mod());
			}
		}
		if (watchdog.allOff()) {
			WeldClient.LOG.warn("Client code is off until Minecraft restarts (parts didn't stop when asked)");
			return;
		}
		if (!watching) {
			watching = true;
			watchdog.start();
		}
		keysDown = new boolean[Keys.count()];
		openScreen = -1;
		for (CodeCheck.Part part : parts) {
			PartRunner p = new PartRunner(part, this);
			hud.put(p, new AtomicReferenceArray<>(PartRunner.MAX_GROUPS));
			opensSent.put(p, new AtomicLong());
			running.add(p);
			watchdog.add(p);
			p.start();
			WeldClient.LOG.info("Started the client code of {} {}", part.code().name(), part.code().version());
		}
		waiting.forEach(this::deliver);
	}

	/** A {@code weld:mod} from the server (the client thread): to its mod's part. */
	private void received(byte[] body) {
		ModMessages.Message m = ModMessages.read(body);
		if (m == null) {
			WeldClient.LOG.debug("Ignored a malformed weld:mod payload");
		} else if (starting && running.isEmpty()) {
			if (early.size() < PartRunner.MAX_MESSAGES_WAITING) {
				early.add(m);
			}
		} else {
			deliver(m);
		}
	}

	private void deliver(ModMessages.Message m) {
		for (PartRunner p : running) {
			if (p.mod().equals(m.mod())) {
				p.queue(new PartRunner.Message(m.channel(), m.data()));
				return;
			}
		}
		WeldClient.LOG.debug("Ignored a weld:mod for {}, which runs no client code here", m.mod());
	}

	private void endAll() {
		Minecraft.getInstance().execute(() -> {
			starting = false;
			early.clear();
		});
		for (PartRunner p : running) {
			p.end();
		}
		running.clear();
		hud.clear();
		screens.clear();
		opensSent.clear();
	}

	private void tick(Minecraft mc) {
		if (running.isEmpty() || mc.player == null || mc.level == null) {
			return;
		}
		GuestAbi.Player snapshot = snapshot(mc.player, mc.level.getGameTime());
		long gameTick = mc.level.getGameTime();
		for (PartRunner p : running) {
			p.setPlayer(snapshot);
			p.tick(gameTick);
		}
		for (int i = 0; i < keysDown.length; i++) {
			boolean down = Keys.isDown(i);
			if (down != keysDown[i]) {
				keysDown[i] = down;
				for (PartRunner p : running) {
					if (p.wantsKey(i)) {
						p.queue(new PartRunner.Key(i, down));
					}
				}
			}
		}
		int screen = mc.gui.screen() instanceof WeldScreen ws ? content.menus().indexOf(ws.layout()) : -1;
		if (screen != openScreen) {
			if (openScreen >= 0) {
				for (PartRunner p : running) {
					if (p.wantsScreen(openScreen)) {
						p.queue(new PartRunner.Screen(openScreen, false));
					}
				}
				screens.clear(); // never shown on the next screen (bug C9)
			}
			openScreen = screen;
			if (screen >= 0) {
				for (PartRunner p : running) {
					if (p.wantsScreen(screen)) {
						opensSent.get(p).incrementAndGet();
						p.queue(new PartRunner.Screen(screen, true));
					}
				}
			}
		}
		long now = System.nanoTime();
		if (now - lastDropLog > 1_000_000_000L) {
			lastDropLog = now;
			for (PartRunner p : running) {
				int dropped = p.takeDropped();
				if (dropped > 0) {
					WeldClient.LOG.warn("{}'s client code fell behind; dropped {} message(s)", p.mod(), dropped);
				}
			}
		}
	}

	/** The player as the parts see them (bug C7: built here, on the client thread, and never changed). */
	static GuestAbi.Player snapshot(LocalPlayer p, long gameTime) {
		ItemStack held = p.getMainHandItem();
		return new GuestAbi.Player(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), p.getHealth(), p.getMaxHealth(),
			p.getFoodData().getFoodLevel(), held.isEmpty() ? 0 : BuiltInRegistries.ITEM.getId(held.getItem()), held.getCount(),
			p.getInventory().getSelectedSlot(), gameTime);
	}

	// PartRunner.Host: called on the parts' workers.

	@Override
	public int key(String mod, String name) {
		String id = mod + ":" + name;
		for (int i = 0; i < content.keys().size(); i++) {
			if (content.keys().get(i).id().equals(id)) {
				return i;
			}
		}
		return -1;
	}

	@Override
	public int screen(String mod, String name) {
		String id = mod + ":" + name;
		List<ContentList.Menu> menus = content.menus() == null ? List.of() : content.menus();
		for (int i = 0; i < menus.size(); i++) {
			if (menus.get(i).id().equals(id)) {
				return i;
			}
		}
		return -1;
	}

	@Override
	public boolean sprite(String id) {
		Identifier i = Identifier.tryParse(id);
		if (i == null) {
			return false;
		}
		TextureAtlas gui = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
		return gui.getSprite(i) != gui.missingSprite();
	}

	@Override
	public boolean item(String id) {
		Identifier i = Identifier.tryParse(id);
		return i != null && BuiltInRegistries.ITEM.containsKey(i);
	}

	@Override
	public Integer itemNumber(String id) {
		return item(id) ? BuiltInRegistries.ITEM.getId(BuiltInRegistries.ITEM.getValue(Identifier.parse(id))) : null;
	}

	@Override
	public void hud(PartRunner part, int group, String anchor, int x, int y, List<GuestAbi.Draw> elements) {
		var groups = hud.get(part);
		if (groups != null && !part.stopped()) {
			groups.set(group, elements.isEmpty() ? null : new Group(anchor, x, y, elements));
		}
	}

	@Override
	public void screen(PartRunner part, long opening, List<GuestAbi.Draw> elements) {
		if (!part.stopped()) {
			screens.put(part, new ScreenList(opening, elements));
		}
	}

	@Override
	public void send(PartRunner part, String channel, byte[] data) {
		// The part's worker has checked the channel and the size; the connection's send is thread-safe.
		Minecraft mc = Minecraft.getInstance();
		var connection = mc.getConnection();
		if (connection != null && !part.stopped() && running.contains(part)) {
			connection.send(ClientPlayNetworking.createServerboundPacket(new Handshake.Raw(MOD, ModMessages.body(part.mod(), channel, data))));
		}
	}

	@Override
	public void log(PartRunner part, String line) {
		WeldClient.LOG.info("[{}] {}", part.name(), line);
	}

	@Override
	public void stopped(PartRunner part, String reason) {
		hud.remove(part);
		screens.remove(part);
		WeldClient.LOG.warn("Stopped the client code of {}: {}", part.mod(), reason);
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.player != null) {
				mc.player.sendSystemMessage(Component.literal(part.name() + "'s client code was stopped: " + reason).withStyle(net.minecraft.ChatFormatting.YELLOW));
			}
			if (running.contains(part)) {
				codeOff(part.mod());
			}
		});
	}

	/** Tells the server a mod's part doesn't run here: {@code weld:code_off}, the mod's id. */
	private static void codeOff(String mod) {
		var connection = Minecraft.getInstance().getConnection();
		if (connection != null) {
			connection.send(ClientPlayNetworking.createServerboundPacket(new Handshake.Raw(CODE_OFF, mod.getBytes(StandardCharsets.UTF_8))));
		}
	}

	// Drawing, on the render thread.

	private void drawHud(GuiGraphicsExtractor g, DeltaTracker delta) {
		if (hud.isEmpty()) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		for (var groups : hud.values()) {
			for (int i = 0; i < groups.length(); i++) {
				Group group = groups.get(i);
				if (group != null) {
					int[] size = bounds(font, group.elements());
					int[] at = HudOverlay.place(group.anchor(), group.x(), group.y(), size[0], size[1], g.guiWidth(), g.guiHeight());
					draw(g, font, group.elements(), at[0], at[1]);
				}
			}
		}
	}

	/** From {@link WeldScreen}: what parts draw over this screen, from its top-left (labels are drawn there). */
	static void drawScreen(GuiGraphicsExtractor g, Font font, ContentList.Menu layout) {
		ClientParts c = INSTANCE;
		if (c.screens.isEmpty() || c.content == null) {
			return;
		}
		int screen = c.content.menus().indexOf(layout);
		for (var e : c.screens.entrySet()) {
			PartRunner p = e.getKey();
			AtomicLong sent = c.opensSent.get(p);
			if (screen >= 0 && p.wantsScreen(screen) && sent != null && e.getValue().opening() == sent.get()) {
				draw(g, font, e.getValue().elements(), 0, 0);
			}
		}
	}

	/** A group's width and height: the elements' extent from (0, 0). */
	static int[] bounds(Font font, List<GuestAbi.Draw> elements) {
		int w = 0, h = 0;
		for (GuestAbi.Draw d : elements) {
			switch (d) {
				case GuestAbi.Rect r -> { w = Math.max(w, r.x() + r.w()); h = Math.max(h, r.y() + r.h()); }
				case GuestAbi.Sprite s -> { w = Math.max(w, s.x() + s.w()); h = Math.max(h, s.y() + s.h()); }
				case GuestAbi.Text t -> { w = Math.max(w, t.x() + font.width(t.text())); h = Math.max(h, t.y() + font.lineHeight); }
				case GuestAbi.Item it -> { w = Math.max(w, it.x() + 16); h = Math.max(h, it.y() + 16); }
			}
		}
		return new int[] {w, h};
	}

	private static void draw(GuiGraphicsExtractor g, Font font, List<GuestAbi.Draw> elements, int x, int y) {
		for (GuestAbi.Draw d : elements) {
			switch (d) {
				case GuestAbi.Rect r -> g.fill(x + r.x(), y + r.y(), x + r.x() + r.w(), y + r.y() + r.h(), r.argb());
				case GuestAbi.Sprite s -> g.blitSprite(RenderPipelines.GUI_TEXTURED, Identifier.parse(s.id()), x + s.x(), y + s.y(), s.w(), s.h());
				case GuestAbi.Text t -> g.text(font, t.text(), x + t.x(), y + t.y(), t.argb(), true);
				case GuestAbi.Item it -> g.item(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(it.id()))), x + it.x(), y + it.y());
			}
		}
	}
}
