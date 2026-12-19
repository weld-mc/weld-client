package com.sjims.weldclient;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * The bundles Weld Client has (Weld design, phase2 §3, "Weld Client v1"), in
 * `config/weld-client/`:
 *
 * <pre>
 * bundles/&lt;sha256&gt;.zip   every bundle downloaded, the most recently used kept
 * state.json              which is active, which is pending (downloaded, not yet started), start failures
 * starting                the start marker: the hash being started, removed once the game has loaded
 * </pre>
 *
 * A new bundle is pending until a start with it finishes; only then does it become active. A start that
 * doesn't finish (a crash, a hang, a failed resource reload) leaves the marker behind; after two such
 * starts the bundle is set aside and the game starts without it. A server offering a set-aside bundle
 * gets a mismatch instead of a new download, so a broken bundle can't loop.
 *
 * Each server's latest bundle is remembered (by its address): when a server moves to a new bundle, the old
 * one is deleted once nothing needs it (no other server's latest, not active or pending), so one server
 * never keeps two.
 */
final class BundleStore {
	/** Biggest bundle accepted (the server warns past 8 MiB). */
	static final long MAX_BUNDLE = 64L * 1024 * 1024;
	/** Room kept for bundles, oldest out first (never the active or pending one). */
	static final long KEEP_BYTES = 256L * 1024 * 1024;
	/** Most entries accepted in a bundle. */
	static final int MAX_FILES = 20_000;
	/** Failed starts before a bundle is set aside. */
	static final int FAILED_STARTS = 2;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** What `state.json` holds. */
	static final class State {
		String active;
		String pending;
		Map<String, Integer> failedStarts = new LinkedHashMap<>();
		Set<String> setAside = new LinkedHashSet<>();
		Map<String, Long> lastUsed = new LinkedHashMap<>();
		/** Each server's latest bundle, by the address the player joined with. */
		Map<String, String> servers = new LinkedHashMap<>();
		/** Bundles a server moved away from, deleted once nothing needs them. */
		Set<String> replaced = new LinkedHashSet<>();
		/** Each stored bundle's client modules (their SHA-256), so compiled code no bundle uses can go (8f). */
		Map<String, List<String>> code = new LinkedHashMap<>();
	}

	private final Path dir;
	private final Path bundles;
	private State state;

	BundleStore(Path dir) throws IOException {
		this.dir = dir;
		this.bundles = dir.resolve("bundles");
		Files.createDirectories(bundles);
		Path file = dir.resolve("state.json");
		State read = null;
		if (Files.exists(file)) {
			try {
				read = GSON.fromJson(Files.readString(file), State.class);
			} catch (RuntimeException e) {
				WeldClient.LOG.warn("Can't read {}; starting from scratch", file, e);
			}
		}
		state = read != null ? read : new State();
		if (state.failedStarts == null) state.failedStarts = new LinkedHashMap<>();
		if (state.setAside == null) state.setAside = new LinkedHashSet<>();
		if (state.lastUsed == null) state.lastUsed = new LinkedHashMap<>();
		if (state.servers == null) state.servers = new LinkedHashMap<>();
		if (state.replaced == null) state.replaced = new LinkedHashSet<>();
		if (state.code == null) state.code = new LinkedHashMap<>();
		this.codeCache = dir.resolve("code-cache");
	}

	private final Path codeCache;

	/** Where compiled client code is kept. */
	Path codeCache() {
		return codeCache;
	}

	/**
	 * Checks and compiles a stored bundle's client code (the <i>Cached</i> path, and a bundle stored before 8f):
	 * a refusal deletes the bundle, so it isn't offered again at every join (bug C21).
	 */
	List<String> prepare(String hash) throws IOException {
		List<String> problems = new ArrayList<>();
		ContentList content = read(path(hash), problems);
		if (content == null) {
			return problems;
		}
		try (ZipFile zip = new ZipFile(path(hash).toFile())) {
			CodeCheck.checkAndCompile(zip, content, codeCache);
		} catch (CodeCheck.Refused e) {
			WeldClient.LOG.error("Refused bundle {}: {}", hash, e.getMessage(), e.getCause());
			synchronized (this) {
				Files.deleteIfExists(path(hash));
				state.lastUsed.remove(hash);
				state.code.remove(hash);
				save();
			}
			return List.of(e.getMessage());
		}
		noteCode(hash, content);
		return List.of();
	}

	/** Records the bundle's client modules, so their compiled code is kept while the bundle is (before compiling). */
	synchronized void noteCode(String hash, ContentList content) throws IOException {
		state.code.put(hash, content.code() == null ? List.of() : content.code().stream().map(ContentList.Code::sha256).toList());
		save();
	}

	/** Deletes compiled code no stored bundle uses. */
	private synchronized void pruneCode() {
		state.code.keySet().removeIf(h -> !Files.exists(path(h)));
		Set<String> keep = new java.util.HashSet<>();
		state.code.values().forEach(keep::addAll);
		CodeCache.prune(codeCache, keep);
	}

	/** What the store keeps (tests read it). */
	synchronized State state() {
		return state;
	}

	/** A server offered this bundle: it's that server's latest now, and the one before it is replaced. */
	synchronized void offeredBy(String server, String hash) throws IOException {
		offeredBy(server, null, hash);
	}

	/** As {@link #offeredBy(String, String)}, first moving an entry under {@code legacy} (an older key) to {@code server}. */
	synchronized void offeredBy(String server, String legacy, String hash) throws IOException {
		if (legacy != null && !legacy.equals(server) && !state.servers.containsKey(server)) {
			String moved = state.servers.remove(legacy);
			if (moved != null) {
				state.servers.put(server, moved);
			}
		}
		String before = state.servers.put(server, hash);
		if (before != null && !before.equals(hash)) {
			state.replaced.add(before);
			WeldClient.LOG.info("Server {} moved from bundle {} to {}", server, before, hash);
		} else if (before == null) {
			WeldClient.LOG.info("Server {} uses bundle {}", server, hash);
		}
		state.replaced.remove(hash);
		removeReplaced();
	}

	/** Deletes the replaced bundles nothing needs any more (the active one waits for the next start). */
	private void removeReplaced() throws IOException {
		for (var it = state.replaced.iterator(); it.hasNext();) {
			String hash = it.next();
			if (hash.equals(state.active) || hash.equals(state.pending) || state.servers.containsValue(hash)) {
				continue;
			}
			if (Files.deleteIfExists(path(hash))) {
				WeldClient.LOG.info("Removed bundle {} (its server has a newer one)", hash);
			}
			state.lastUsed.remove(hash);
			it.remove();
		}
		pruneCode();
		save();
	}

	synchronized String active() {
		return state.active;
	}

	synchronized String pending() {
		return state.pending;
	}

	synchronized boolean isSetAside(String hash) {
		return state.setAside.contains(hash);
	}

	/** Sets a bundle aside (it failed on this game), so the next start doesn't use it. */
	synchronized void setAside(String hash) throws IOException {
		state.setAside.add(hash);
		if (hash.equals(state.pending)) state.pending = null;
		if (hash.equals(state.active)) state.active = null;
		save();
	}

	synchronized boolean has(String hash) {
		return Files.exists(path(hash));
	}

	Path path(String hash) {
		return bundles.resolve(hash + ".zip");
	}

	/**
	 * At startup: if the last start didn't finish, count it against that bundle, and set the bundle
	 * aside after {@link #FAILED_STARTS} of them. Then the bundle to start with: the pending one if
	 * any, else the active one.
	 */
	synchronized String chooseAtStartup() throws IOException {
		Path marker = dir.resolve("starting");
		if (Files.exists(marker)) {
			String hash = Files.readString(marker).strip();
			int failures = state.failedStarts.merge(hash, 1, Integer::sum);
			WeldClient.LOG.warn("The last start with bundle {} didn't finish ({} time(s))", hash, failures);
			if (failures >= FAILED_STARTS) {
				WeldClient.LOG.error("Setting bundle {} aside: the game didn't start with it {} times", hash, failures);
				state.setAside.add(hash);
				state.failedStarts.remove(hash);
				if (hash.equals(state.pending)) state.pending = null;
				if (hash.equals(state.active)) state.active = null;
			}
			Files.delete(marker);
			save();
		}
		return state.pending != null ? state.pending : state.active;
	}

	/** Before registering: the marker that says a start with this bundle is under way. */
	void markStarting(String hash) throws IOException {
		Files.writeString(dir.resolve("starting"), hash);
	}

	/** Once the game has loaded with this bundle: it's the active one now. */
	synchronized void startedCleanly(String hash) throws IOException {
		Files.deleteIfExists(dir.resolve("starting"));
		state.failedStarts.remove(hash);
		if (hash.equals(state.pending)) {
			state.active = hash;
			state.pending = null;
		}
		state.lastUsed.put(hash, System.currentTimeMillis());
		removeReplaced();
	}

	/** A bundle already here becomes the one to start with next time. */
	synchronized void makePending(String hash) throws IOException {
		state.pending = hash.equals(state.active) ? null : hash;
		state.lastUsed.put(hash, System.currentTimeMillis());
		save();
	}

	/**
	 * Stores a downloaded bundle: checks it (hash, entries, content list), writes it to a temporary file
	 * and moves it into place, and makes it pending.
	 *
	 * @return the problems found; empty when it was stored
	 */
	List<String> store(String hash, byte[] bytes, int vanillaBlocks, int vanillaStates, int vanillaItems) throws IOException {
		if (!sha256(bytes).equals(hash)) {
			return List.of("the download doesn't match its hash");
		}
		Path temp = Files.createTempFile(bundles, hash, ".part");
		try {
			Files.write(temp, bytes);
			List<String> problems = new ArrayList<>();
			ContentList content = read(temp, problems);
			if (content != null) {
				problems.addAll(content.problems());
				if (problems.isEmpty()
					&& (content.vanilla_blocks() != vanillaBlocks || content.vanilla_states() != vanillaStates || content.vanilla_items() != vanillaItems)) {
					problems.add("the server's vanilla content differs from this game's, so the ids wouldn't match");
				}
			}
			if (!problems.isEmpty()) {
				return problems;
			}
			// Client code (8f): checked and compiled before the bundle is kept; a refusal keeps nothing (C21).
			try (ZipFile zip = new ZipFile(temp.toFile())) {
				CodeCheck.checkAndCompile(zip, content, codeCache);
			} catch (CodeCheck.Refused e) {
				WeldClient.LOG.error("Refused the server's client code: {}", e.getMessage(), e.getCause());
				return List.of(e.getMessage());
			}
			try {
				Files.move(temp, path(hash), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(temp, path(hash), StandardCopyOption.REPLACE_EXISTING);
			}
			noteCode(hash, content);
		} finally {
			Files.deleteIfExists(temp);
		}
		makePending(hash);
		evict();
		return List.of();
	}

	/**
	 * Opens a stored bundle for a start: its hash checked again, its entries and content list read.
	 *
	 * @return the content list, or null with the problems added
	 */
	ContentList open(String hash, List<String> problems) throws IOException {
		Path file = path(hash);
		if (!Files.exists(file)) {
			problems.add("bundle " + hash + " is missing");
			return null;
		}
		if (!sha256(Files.readAllBytes(file)).equals(hash)) {
			problems.add("bundle " + hash + " changed on disk");
			return null;
		}
		ContentList content = read(file, problems);
		if (content != null) {
			problems.addAll(content.problems());
		}
		return problems.isEmpty() ? content : null;
	}

	/**
	 * Reads a bundle with the zip reader the game uses: only `pack.mcmeta`, `weld/` and the mods' own
	 * `assets/` (never `assets/minecraft/`), no path tricks, within the limits; then its content list.
	 */
	static ContentList read(Path file, List<String> problems) {
		try (ZipFile zip = new ZipFile(file.toFile())) {
			long total = 0;
			int count = 0;
			Enumeration<? extends ZipEntry> entries = zip.entries();
			while (entries.hasMoreElements()) {
				ZipEntry e = entries.nextElement();
				String name = e.getName();
				if (++count > MAX_FILES) {
					problems.add("more than " + MAX_FILES + " files");
					return null;
				}
				total += Math.max(e.getSize(), 0);
				if (total > MAX_BUNDLE) {
					problems.add("larger than " + MAX_BUNDLE / (1024 * 1024) + " MiB");
					return null;
				}
				if (!allowedEntry(name)) {
					problems.add("it contains a file it may not: " + name);
					return null;
				}
			}
			ZipEntry contentEntry = zip.getEntry("weld/content.json");
			if (contentEntry == null) {
				problems.add("it has no content list");
				return null;
			}
			ContentList content;
			try (InputStream in = zip.getInputStream(contentEntry)) {
				content = ContentList.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
			}
			// Format 7: each listed client part is in the zip, as large and with the hash the list says (the hash keys
			// the player's trust, so it must be the module's own).
			if (content != null && content.code() != null) {
				for (ContentList.Code c : content.code()) {
					if (c == null || c.mod() == null) {
						continue; // ContentList.problems names it
					}
					ZipEntry module = zip.getEntry("weld/code/" + c.mod() + ".wasm");
					if (module == null || module.getSize() != c.size()) {
						problems.add("the client part of " + c.mod() + " is missing or not the size listed");
						continue;
					}
					try (InputStream in = zip.getInputStream(module)) {
						if (!sha256(in.readNBytes((int) Math.min(c.size(), ContentList.MAX_CODE_SIZE))).equals(c.sha256())) {
							problems.add("the client part of " + c.mod() + " doesn't match its hash");
						}
					}
				}
			}
			return content;
		} catch (IOException | IllegalArgumentException e) {
			problems.add("it can't be read: " + e.getMessage());
			return null;
		}
	}

	static boolean allowedEntry(String name) {
		if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains(":")) {
			return false;
		}
		for (String part : name.split("/")) {
			if (part.equals("..") || part.equals(".")) {
				return false;
			}
		}
		if (name.equals("pack.mcmeta") || name.equals("weld/") || name.startsWith("weld/")) {
			return true;
		}
		return name.startsWith("assets/") && !name.startsWith("assets/minecraft/") && !name.equals("assets/");
	}

	static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Drops the least recently used bundles past {@link #KEEP_BYTES}, never the active or pending one. */
	private synchronized void evict() throws IOException {
		List<Path> files;
		try (var stream = Files.list(bundles)) {
			files = new ArrayList<>(stream.filter(p -> p.toString().endsWith(".zip")).toList());
		}
		files.sort(Comparator.comparingLong(p -> -state.lastUsed.getOrDefault(hashOf(p), 0L)));
		long kept = 0;
		for (Path p : files) {
			String hash = hashOf(p);
			kept += Files.size(p);
			if (kept > KEEP_BYTES && !hash.equals(state.active) && !hash.equals(state.pending)) {
				Files.delete(p);
				state.lastUsed.remove(hash);
				WeldClient.LOG.info("Removed bundle {} (least recently used)", hash);
			}
		}
		pruneCode();
		save();
	}

	private static String hashOf(Path p) {
		String name = p.getFileName().toString();
		return name.substring(0, name.length() - ".zip".length());
	}

	private void save() throws IOException {
		Path file = dir.resolve("state.json");
		Path temp = dir.resolve("state.json.part");
		Files.writeString(temp, GSON.toJson(state));
		Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
	}
}
