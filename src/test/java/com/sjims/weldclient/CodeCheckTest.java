package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dylibso.chicory.wasm.Parser;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Weld Client's check and compile of client code (Weld design client.md 8f-3; bugs C5, C11, C13, C16, C20). */
class CodeCheckTest {
	private static byte[] resource(String name) throws Exception {
		try (var in = CodeCheckTest.class.getResourceAsStream("/code/" + name)) {
			return in.readAllBytes();
		}
	}

	/** A hand-built module: the header, then the given sections. */
	private static byte[] module(int[]... sections) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.writeBytes(new byte[] {0, 'a', 's', 'm', 1, 0, 0, 0});
		for (int[] s : sections) {
			for (int b : s) {
				out.write(b);
			}
		}
		return out.toByteArray();
	}

	private static final int[] TYPE = {0x01, 0x04, 0x01, 0x60, 0x00, 0x00};
	private static final int[] FUNC = {0x03, 0x02, 0x01, 0x00};
	private static final int[] MEMORY = {0x05, 0x04, 0x01, 0x01, 0x01, 0x01};
	private static final int[] CODE = {0x0a, 0x04, 0x01, 0x02, 0x00, 0x0b};

	private static String refusal(byte[] wasm) {
		return assertThrows(CodeCheck.Refused.class, () -> CodeCheck.check("gems", wasm)).getMessage();
	}

	@Test
	void aRealClientPartPassesAndCompiles(@TempDir Path dir) throws Exception {
		var module = CodeCheck.check("hello", resource("hello.wasm"));
		CodeCache cache = new CodeCache(dir, "a".repeat(64));
		assertNotNull(CodeCheck.compile("hello", module, cache));
		assertTrue(cache.lastHits().isEmpty(), "the first compile has nothing to read");
		assertNotNull(CodeCheck.compile("hello", module, cache));
		assertTrue(!cache.lastHits().isEmpty(), "the second reads the cache");
	}

	@Test
	void aBrokenCacheEntryIsDeletedAndCompiledAgain(@TempDir Path dir) throws Exception {
		var module = CodeCheck.check("hello", resource("hello.wasm"));
		CodeCache cache = new CodeCache(dir, "a".repeat(64));
		CodeCheck.compile("hello", module, cache);
		try (var files = Files.list(dir.resolve(CodeCache.FOLDER).resolve("a".repeat(64)))) {
			for (Path p : files.toList()) {
				Files.write(p, new byte[] {1, 2, 3});
			}
		}
		assertNotNull(CodeCheck.compile("hello", module, cache));
	}

	@Test
	void aFunctionTooLargeForTheJvmIsRefusedNotInterpreted() throws Exception {
		var module = Parser.parse(resource("big-function.wasm"));
		assertTrue(assertThrows(CodeCheck.Refused.class, () -> CodeCheck.compile("big", module, null)).getMessage().contains("can't be compiled"));
	}

	@Test
	void theRulesRefuseWhatAClientPartMayNotHave() {
		assertTrue(refusal(new byte[CodeCheck.MAX_SIZE + 1]).contains("bytes"));
		assertTrue(refusal(new byte[] {0, 'a', 's', 'm', 0x0d, 0, 1, 0}).contains("component"));
		assertTrue(refusal(module(TYPE, FUNC, MEMORY, new int[] {0x08, 0x01, 0x00}, CODE)).contains("start"));
		assertTrue(refusal(module(TYPE, new int[] {0x02, 0x0a, 0x01, 0x04, 'w', 'a', 's', 'i', 0x01, 'x', 0x00, 0x00}, FUNC, MEMORY, CODE)).contains("imports wasi"));
		assertTrue(refusal(module(TYPE, FUNC, CODE)).contains("0 memories"));
		assertTrue(refusal(module(TYPE, FUNC, new int[] {0x05, 0x05, 0x01, 0x01, 0x01, 0xd0, 0x0f}, CODE)).contains("pages"));
		assertTrue(refusal(module(TYPE, FUNC, MEMORY, CODE)).contains("doesn't export init"));
	}
}
