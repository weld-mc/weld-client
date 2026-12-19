package com.sjims.weldclient;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipFile;

/**
 * The started bundle's client code (Weld design client.md 8f): checked and loaded at game start on a thread of its
 * own (the checks run every start, bug C22; compiled code comes from the cache, compiling on a miss). Nothing is
 * instantiated here: parts start at the join, once the player has said yes.
 */
final class ClientCode {
	private static volatile CompletableFuture<List<CodeCheck.Part>> loaded = CompletableFuture.completedFuture(List.of());

	private ClientCode() {}

	/** The started bundle's parts, once loaded; an empty list when it has none or they couldn't load. */
	static CompletableFuture<List<CodeCheck.Part>> loaded() {
		return loaded;
	}

	/** Starts loading the started bundle's client code, if it has any. */
	static void load(WeldClient.Started started, BundleStore store) {
		if (started.content().code() == null || started.content().code().isEmpty()) {
			return;
		}
		CompletableFuture<List<CodeCheck.Part>> job = new CompletableFuture<>();
		loaded = job;
		Thread.ofPlatform().daemon().name("weld-client-code-loader").start(() -> {
			long start = System.nanoTime();
			try (ZipFile zip = new ZipFile(started.bundle().toFile())) {
				store.noteCode(started.hash(), started.content()); // a bundle stored before 8f has no record yet
				List<CodeCheck.Part> parts = CodeCheck.checkAndCompile(zip, started.content(), store.codeCache());
				WeldClient.LOG.info("Loaded {} client part(s) in {} ms", parts.size(), (System.nanoTime() - start) / 1_000_000);
				job.complete(parts);
			} catch (CodeCheck.Refused e) {
				// A check this Weld Client tightened, or a module that no longer compiles. Not set aside (the
				// content itself is fine, and a refusal can't crash the game): the server plays without the mods'
				// client code, and every start checks again.
				WeldClient.LOG.error("This server's client code is refused; playing without it: {}", e.getMessage(), e.getCause());
				job.complete(List.of());
			} catch (java.io.IOException | RuntimeException | OutOfMemoryError e) {
				// May not happen again: only this session goes without client code.
				WeldClient.LOG.error("Can't load this server's client code; playing without it this time", e);
				job.complete(List.of());
			}
		});
	}
}
