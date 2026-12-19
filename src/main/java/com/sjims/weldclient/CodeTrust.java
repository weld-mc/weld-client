package com.sjims.weldclient;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which servers' mod code the player said may run (Weld design client.md, 8f): {@code code-trust.json}, a map
 * from the server's address (the one really connected to: {@link ConnectionTarget}) to each trusted mod's module
 * hash. Code that's new, or changed since, isn't trusted; a "no" is never saved, so it's asked again.
 */
final class CodeTrust {
	private static final Gson GSON = new Gson();
	private static final java.lang.reflect.Type SHAPE = new TypeToken<TreeMap<String, TreeMap<String, String>>>() {}.getType();

	private static CodeTrust shared;

	private final Path file;
	private TreeMap<String, TreeMap<String, String>> trusted;

	CodeTrust(Path file) {
		this.file = file;
	}

	/** The game's own, in Weld Client's folder. */
	static synchronized CodeTrust shared() {
		if (shared == null) {
			shared = new CodeTrust(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("weld-client").resolve("code-trust.json"));
		}
		return shared;
	}

	/** The client parts of {@code code} the player hasn't trusted for {@code server}, or trusted with other code. */
	synchronized List<ContentList.Code> untrusted(String server, List<ContentList.Code> code) {
		Map<String, String> here = load().getOrDefault(server, new TreeMap<>());
		List<ContentList.Code> out = new ArrayList<>();
		for (ContentList.Code c : code) {
			if (!c.sha256().equals(here.get(c.mod()))) {
				out.add(c);
			}
		}
		return out;
	}

	/** Whether this mod's code was trusted on this server before, with other code (so the question says "changed"). */
	synchronized boolean changed(String server, ContentList.Code c) {
		String before = load().getOrDefault(server, new TreeMap<>()).get(c.mod());
		return before != null && !before.equals(c.sha256());
	}

	/** The player said yes: these client parts may run on {@code server}, until their code changes. */
	synchronized void trust(String server, List<ContentList.Code> code) throws IOException {
		TreeMap<String, String> here = load().computeIfAbsent(server, s -> new TreeMap<>());
		for (ContentList.Code c : code) {
			here.put(c.mod(), c.sha256());
		}
		Files.createDirectories(file.getParent());
		Path temp = file.resolveSibling(file.getFileName() + ".part");
		Files.writeString(temp, GSON.toJson(trusted, SHAPE), StandardCharsets.UTF_8);
		try {
			Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private TreeMap<String, TreeMap<String, String>> load() {
		if (trusted == null) {
			trusted = new TreeMap<>();
			if (Files.isRegularFile(file)) {
				try {
					TreeMap<String, TreeMap<String, String>> read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), SHAPE);
					if (read != null) {
						read.values().removeIf(java.util.Objects::isNull);
						trusted = read;
					}
				} catch (IOException | JsonParseException e) {
					// Nothing trusted: every server's code is asked about again, which is the safe side.
					WeldClient.LOG.warn("Can't read {}; asking about every server's code again", file, e);
				}
			}
		}
		return trusted;
	}
}
