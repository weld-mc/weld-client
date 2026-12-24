package com.sjims.weldclient;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Weld Client (Weld design, phase2 §3, "Weld Client v1"): lets the game know the blocks and items of a
 * server built with Weld, so the server can send their real ids.
 *
 * <ol>
 * <li>At startup (Fabric freezes the registries right after this), the chosen bundle is checked and its
 * blocks and items registered in the server's order, all or nothing, under a start marker.</li>
 * <li>Its files become an always-on resource pack ({@link ContentPack}).</li>
 * <li>Once the game has loaded ({@code MinecraftMixin}), the marker goes, the bundle becomes active and
 * every id is checked against the server's.</li>
 * <li>Joining a Weld server ({@link Handshake}): play, download its bundle, or say why not.</li>
 * </ol>
 */
public final class WeldClient implements ModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("Weld Client");
	static final String VERSION = FabricLoader.getInstance().getModContainer("weld_client")
		.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("unknown");

	/** The bundle this start registered. */
	record Started(String hash, Path bundle, ContentList content) {}

	private static BundleStore store;
	private static ContentRegistrar.Counts vanilla;
	private static Started started;
	/** Why the server's content can't be used in this start, if it can't. */
	private static volatile String problem;

	static BundleStore store() {
		return store;
	}

	static ContentRegistrar.Counts vanilla() {
		return vanilla;
	}

	static Started started() {
		return started;
	}

	static String problem() {
		return problem;
	}

	@Override
	public void onInitialize() {
		vanilla = ContentRegistrar.Counts.now();
		Handshake.register();
		ConnectionTarget.register();
		HudOverlay.registerPayload();
		WeldMobs.registerPayload();
		Keys.registerPayload();
		WornThings.registerPayload();
		Seen.registerPayload();
		ClientParts.registerPayload();
		try {
			store = new BundleStore(FabricLoader.getInstance().getConfigDir().resolve("weld-client"));
			String hash = store.chooseAtStartup();
			if (hash == null) {
				LOG.info("No server content installed yet");
				return;
			}
			List<String> problems = new ArrayList<>();
			ContentList content = store.open(hash, problems);
			if (content != null) {
				problems.addAll(ContentRegistrar.problems(content, vanilla));
			}
			if (!problems.isEmpty()) {
				problem = String.join("; ", problems);
				LOG.error("Not using bundle {}: {}", hash, problem);
				return;
			}
			store.markStarting(hash);
			try {
				ContentRegistrar.register(content);
			} catch (RuntimeException e) {
				// Registered entries can't be removed: this start can't play on that server.
				problem = "Weld Client couldn't register this server's content; restart Minecraft";
				LOG.error("Registering bundle {} failed partway", hash, e);
				throw e;
			}
			HudOverlay.register(content);
			WornThings.register(content);
			Seen.register();
			Keys.register(content, FabricLoader.getInstance().getConfigDir().resolve("weld-client"));
			started = new Started(hash, store.path(hash), content);
			ClientCode.load(started, store);
			ClientParts.register(content);
			LOG.info("Registered {} block(s) and {} item(s) from bundle {}", content.blocks().size(), content.items().size(), hash);
		} catch (IOException e) {
			problem = "Weld Client couldn't read its folder: " + e.getMessage();
			LOG.error("Can't use Weld Client's folder", e);
		}
	}

	/** Called after the options are saved: the mods' key bindings are kept too ({@link Keys}). */
	public static void onOptionsSaved() {
		Keys.onOptionsSaved();
	}

	/** Called once the game has loaded (the first resource reload succeeded): the start was clean. */
	public static void onGameLoaded() {
		Started s = started;
		if (s == null) {
			return;
		}
		Keys.onGameLoaded(net.minecraft.client.Minecraft.getInstance());
		String wrongId = ContentRegistrar.idProblem(s.content());
		if (wrongId != null) {
			problem = "another mod shifted the ids (" + wrongId + ")";
			LOG.error("The ids don't match the server's: {}", wrongId);
		}
		try {
			store.startedCleanly(s.hash());
			LOG.info("Started cleanly with bundle {}", s.hash());
		} catch (IOException e) {
			LOG.error("Can't record the clean start", e);
		}
	}
}
