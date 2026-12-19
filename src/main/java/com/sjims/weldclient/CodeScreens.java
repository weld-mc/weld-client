package com.sjims.weldclient;

import java.net.URI;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The screens that ask the player whether a server's mod code may run (Weld design client.md 8f): at install, on
 * the "installed" screen, and at the join, when the code is new or changed (the client has left without replying,
 * so nothing waits on the server). Shown instead of the disconnect screen ({@code DisconnectScreenMixin}).
 */
final class CodeScreens {
	static final Component TITLE = Component.literal("Weld Client");
	private static final int MAX_SOURCE_BUTTONS = 3;

	private CodeScreens() {}

	/** What an install came to: the message, and the content if it was kept (null if refused). */
	record Installed(Component message, ContentList content) {}

	/** At the join: the code is new or changed. Run it trusts it and connects again; Leave (or Esc) goes back. */
	static Screen atJoin(Screen parent, ConnectionTarget.Target target, List<ContentList.Code> untrusted) {
		if (target == null) {
			return new DisconnectedScreen(parent, TITLE, Component.literal(
				"This server's mods run code on your computer. Weld Client can only ask you about it when you join from the server list."));
		}
		return new Question(parent, target.key(), untrusted, true, yes -> {
			Minecraft mc = Minecraft.getInstance();
			if (yes && trusted(target.key(), untrusted)) {
				ConnectScreen.startConnecting(parent, mc, target.address(), target.server(), false, target.transfer());
			} else {
				mc.gui.setScreen(parent);
			}
		});
	}

	/** At install: follows the store's work, then shows its outcome, asking about the code first if there is some. */
	static Screen installing(Screen parent, ConnectionTarget.Target target, CompletableFuture<Installed> job) {
		return new Installing(parent, target, job);
	}

	private static boolean trusted(String server, List<ContentList.Code> code) {
		try {
			CodeTrust.shared().trust(server, code);
			return true;
		} catch (java.io.IOException e) {
			WeldClient.LOG.error("Can't save which mod code may run", e);
			return false;
		}
	}

	/** "Installing this server's content…" until the store thread is done. */
	private static final class Installing extends GenericMessageScreen {
		private final Screen parent;
		private final ConnectionTarget.Target target;
		private final CompletableFuture<Installed> job;

		Installing(Screen parent, ConnectionTarget.Target target, CompletableFuture<Installed> job) {
			super(Component.literal("Installing this server's content…"));
			this.parent = parent;
			this.target = target;
			this.job = job;
		}

		@Override
		public void tick() {
			if (job.isDone()) {
				minecraft.gui.setScreen(outcome(job.getNow(null)));
			}
		}

		/** Back before it's done: the work goes on, and the code is asked about at the join. */
		@Override
		public boolean shouldCloseOnEsc() {
			return true;
		}

		@Override
		public void onClose() {
			minecraft.gui.setScreen(parent);
		}

		private Screen outcome(Installed done) {
			if (done == null) {
				return new DisconnectedScreen(parent, TITLE, Component.literal("Weld Client couldn't install this server's content; see the log."));
			}
			List<ContentList.Code> code = done.content() == null || done.content().code() == null ? List.of() : done.content().code();
			List<ContentList.Code> untrusted = target == null ? List.of() : CodeTrust.shared().untrusted(target.key(), code);
			if (untrusted.isEmpty()) {
				return new DisconnectedScreen(parent, TITLE, done.message());
			}
			return new Question(parent, target.key(), untrusted, false, yes -> {
				Component then = yes && trusted(target.key(), untrusted) ? done.message()
					: done.message().copy().append(" You'll be asked about its mod code again when you join.");
				Minecraft.getInstance().gui.setScreen(new DisconnectedScreen(parent, TITLE, then));
			});
		}
	}

	/** The question itself: the mods, what code can and can't do, and links to their source. */
	private static final class Question extends ConfirmScreen {
		private final List<ContentList.Code> code;

		Question(Screen parent, String server, List<ContentList.Code> code, boolean atJoin, Consumer<Boolean> answer) {
			super(answer::accept, Component.literal("This server's mods run code on your computer"), message(server, code),
				Component.literal("Run it"), Component.literal(atJoin ? "Leave" : "Don't run it"));
			this.code = code;
		}

		private static Component message(String server, List<ContentList.Code> code) {
			StringBuilder s = new StringBuilder();
			for (ContentList.Code c : code) {
				s.append("• ").append(c.name());
				if (!c.version().isEmpty()) {
					s.append(' ').append(c.version());
				}
				s.append(CodeTrust.shared().changed(server, c) ? " (changed)" : " (new)").append('\n');
			}
			s.append('\n')
				.append("It can draw on your screen, react to its own keys and screens, read where you are and what you hold, and talk to its server.\n")
				.append("It can't read your files, use the network or reach other mods.\n\n")
				.append("Run it on ").append(server).append('?');
			return Component.literal(s.toString());
		}

		@Override
		protected void addButtons(LinearLayout buttons) {
			super.addButtons(buttons);
			int added = 0;
			for (ContentList.Code c : code) {
				if (c.source().isEmpty() || added == MAX_SOURCE_BUTTONS) {
					continue;
				}
				try {
					URI uri = URI.create(c.source());
					buttons.addChild(Button.builder(Component.literal("Source: " + c.name()), ConfirmLinkScreen.confirmLink(this, uri)).width(100).build());
					added++;
				} catch (IllegalArgumentException e) {
					WeldClient.LOG.warn("Mod {}'s source isn't a link: {}", c.mod(), c.source());
				}
			}
		}
	}
}
