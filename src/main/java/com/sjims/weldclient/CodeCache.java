package com.sjims.weldclient;

import com.dylibso.chicory.compiler.Cache;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.nio.charset.StandardCharsets;

/**
 * Chicory's compiled classes for one module, kept between starts (Weld design client.md 8f): under a folder named
 * for Chicory's version and the compile options (so an update never loads classes an older one made), a folder per
 * module, named by its SHA-256 (so entries no stored bundle uses can be pruned). Entries are written to a temporary
 * file and moved into place, so a game closed mid-write leaves no half entry (bug C20). Keys are Chicory's own;
 * file names are their hex, so any key is a safe name.
 */
final class CodeCache implements Cache {
	/** The folder's name: Chicory's version and {@code FAIL} (CodeCheck's interpreter fallback). */
	static final String FOLDER = "chicory-1.7.5-fail";

	private final Path dir;
	private final List<String> hits = new ArrayList<>();

	CodeCache(Path codeCache, String moduleSha256) {
		this.dir = codeCache.resolve(FOLDER).resolve(moduleSha256);
	}

	/**
	 * Deletes the compiled code of modules not in {@code keep}, temporary files a closed game left, and folders of
	 * other Chicory versions or options.
	 */
	static void prune(Path codeCache, java.util.Set<String> keep) {
		if (!Files.isDirectory(codeCache)) {
			return;
		}
		try (var folders = Files.list(codeCache)) {
			for (Path f : folders.toList()) {
				if (!f.getFileName().toString().equals(FOLDER)) {
					deleteTree(f);
				}
			}
		} catch (IOException e) {
			WeldClient.LOG.warn("Can't tidy {}", codeCache, e);
		}
		Path ours = codeCache.resolve(FOLDER);
		if (!Files.isDirectory(ours)) {
			return;
		}
		try (var modules = Files.list(ours)) {
			for (Path m : modules.toList()) {
				if (!keep.contains(m.getFileName().toString())) {
					deleteTree(m);
					continue;
				}
				try (var files = Files.list(m)) {
					for (Path p : files.filter(p -> p.getFileName().toString().endsWith(".part")).toList()) {
						Files.deleteIfExists(p);
					}
				}
			}
		} catch (IOException e) {
			WeldClient.LOG.warn("Can't tidy {}", ours, e);
		}
	}

	private static void deleteTree(Path p) throws IOException {
		try (var walk = Files.walk(p)) {
			for (Path q : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(q);
			}
		}
	}

	private Path file(String key) {
		return dir.resolve(HexFormat.of().formatHex(key.getBytes(StandardCharsets.UTF_8)) + ".bin");
	}

	synchronized void startCompile() {
		hits.clear();
	}

	/** The entries the last compile read. */
	synchronized List<String> lastHits() {
		return List.copyOf(hits);
	}

	synchronized void forget(List<String> keys) {
		for (String k : keys) {
			try {
				Files.deleteIfExists(file(k));
			} catch (IOException e) {
				WeldClient.LOG.warn("Can't delete compiled code {}", file(k), e);
			}
		}
	}

	@Override
	public synchronized byte[] get(String key) throws IOException {
		Path f = file(key);
		if (!Files.isRegularFile(f)) {
			return null;
		}
		hits.add(key);
		return Files.readAllBytes(f);
	}

	@Override
	public synchronized void putIfAbsent(String key, byte[] data) throws IOException {
		Path f = file(key);
		if (Files.exists(f)) {
			return;
		}
		Files.createDirectories(dir);
		Path temp = f.resolveSibling(f.getFileName() + ".part");
		Files.write(temp, data);
		try {
			Files.move(temp, f, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(temp, f, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
