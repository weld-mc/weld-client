package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A bundle's client code, checked and compiled all or nothing (Weld design client.md 8f-3; bugs C12, C13, C21). */
class BundleCodeTest {
	private static byte[] hello() throws Exception {
		try (var in = BundleCodeTest.class.getResourceAsStream("/code/hello.wasm")) {
			return in.readAllBytes();
		}
	}

	/** A bundle zip with a content list naming these mods' modules (one {@code size} lie allowed by passing it). */
	private static Path bundle(Path dir, Map<String, byte[]> modules) throws Exception {
		StringBuilder code = new StringBuilder();
		for (var e : modules.entrySet()) {
			code.append(code.isEmpty() ? "" : ",").append(String.format(
				"{\"mod\":\"%s\",\"name\":\"%s\",\"version\":\"1\",\"source\":\"\",\"sha256\":\"%s\",\"size\":%d}",
				e.getKey(), e.getKey(), BundleStore.sha256(e.getValue()), e.getValue().length));
		}
		String json = "{\"bundle_format\":7,\"minecraft\":\"26.3\",\"entries\":[],\"code\":[" + code + "]}";
		Path zip = Files.createTempFile(dir, "bundle", ".zip");
		try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
			put(out, "weld/content.json", json.getBytes(StandardCharsets.UTF_8));
			for (var e : modules.entrySet()) {
				put(out, "weld/code/" + e.getKey() + ".wasm", e.getValue());
			}
		}
		return zip;
	}

	private static void put(ZipOutputStream out, String name, byte[] bytes) throws Exception {
		out.putNextEntry(new ZipEntry(name));
		out.write(bytes);
		out.closeEntry();
	}

	private static List<CodeCheck.Part> compileAll(Path zip, Path cache) throws Exception {
		List<String> problems = new ArrayList<>();
		ContentList content = BundleStore.read(zip, problems);
		assertEquals(List.of(), problems);
		try (ZipFile z = new ZipFile(zip.toFile())) {
			return CodeCheck.checkAndCompile(z, content, cache);
		}
	}

	@Test
	void everyPartIsCheckedAndCompiled(@TempDir Path dir) throws Exception {
		List<CodeCheck.Part> parts = compileAll(bundle(dir, Map.of("hello", hello(), "again", hello())), dir.resolve("cache"));
		assertEquals(2, parts.size());
	}

	@Test
	void oneBadPartRefusesThemAll(@TempDir Path dir) throws Exception {
		byte[] broken = hello();
		broken[broken.length / 2] ^= 0x55;
		Path zip = bundle(dir, Map.of("hello", hello(), "broken", broken));
		assertThrows(CodeCheck.Refused.class, () -> compileAll(zip, dir.resolve("cache")));
	}

	@Test
	void aStoredBundleWhoseCodeIsRefusedIsDeleted(@TempDir Path dir) throws Exception {
		BundleStore store = new BundleStore(dir);
		byte[] broken = hello();
		broken[8] = 0x7f; // a section id that doesn't exist
		Path zip = bundle(dir, Map.of("broken", broken));
		String hash = BundleStore.sha256(Files.readAllBytes(zip));
		Files.move(zip, store.path(hash));
		assertFalse(store.prepare(hash).isEmpty());
		assertFalse(Files.exists(store.path(hash)), "refused bundles aren't kept to be refused again");
	}

	@Test
	void compiledCodeNoBundleUsesIsPruned(@TempDir Path dir) throws Exception {
		Path cache = dir.resolve("code-cache");
		Files.createDirectories(cache.resolve(CodeCache.FOLDER).resolve("keep"));
		Files.createDirectories(cache.resolve(CodeCache.FOLDER).resolve("gone"));
		Files.createDirectories(cache.resolve("chicory-1.0.0-fail"));
		Files.writeString(cache.resolve(CodeCache.FOLDER).resolve("keep").resolve("x.bin.part"), "half");
		CodeCache.prune(cache, java.util.Set.of("keep"));
		assertTrue(Files.isDirectory(cache.resolve(CodeCache.FOLDER).resolve("keep")));
		assertFalse(Files.exists(cache.resolve(CodeCache.FOLDER).resolve("gone")));
		assertFalse(Files.exists(cache.resolve("chicory-1.0.0-fail")), "an older Chicory's classes are never loaded");
		assertFalse(Files.exists(cache.resolve(CodeCache.FOLDER).resolve("keep").resolve("x.bin.part")));
	}
}
