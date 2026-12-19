package com.sjims.weldclient;

import com.dylibso.chicory.compiler.InterpreterFallback;
import com.dylibso.chicory.compiler.MachineFactoryCompiler;
import com.dylibso.chicory.runtime.Instance;
import com.dylibso.chicory.runtime.Machine;
import com.dylibso.chicory.wasm.Parser;
import com.dylibso.chicory.wasm.WasmModule;
import com.dylibso.chicory.wasm.types.AnnotatedInstruction;
import com.dylibso.chicory.wasm.types.Export;
import com.dylibso.chicory.wasm.types.ExternalType;
import com.dylibso.chicory.wasm.types.FunctionBody;
import com.dylibso.chicory.wasm.types.Import;
import com.dylibso.chicory.wasm.types.MemoryLimits;
import com.dylibso.chicory.wasm.types.Table;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Weld Client's own check of a mod's client part (Weld design client.md 8f, the third check after the build and
 * the server's), then compiling it. The same rules as {@code weld_api/src/client_check.rs}: a core module that
 * imports only Weld Client's functions, one plain memory of at most 64 MiB, no start function, tables and counts
 * capped, the exports {@code weld_client_mod::main!} makes, and only the WebAssembly features Rust uses for
 * {@code wasm32-unknown-unknown}. Compiling uses {@link InterpreterFallback#FAIL}: a function too large for the
 * JVM refuses the module, since Chicory's interpreter can't be interrupted (bug C16).
 */
final class CodeCheck {
	static final String HOST_MODULE = "weld:client/host@0.1.";
	static final Set<String> HOST_FUNCTIONS = Set.of("player", "set-hud", "set-screen", "send", "log", "subscribe-key", "subscribe-screen", "tick-every", "item-number");
	/**
	 * Each function's core signature as wit-bindgen lowers {@code weld:client@0.1.0} (all {@code i32}): parameters,
	 * results. A record or an option is returned through a pointer the guest passes last.
	 */
	static final java.util.Map<String, int[]> SIGNATURES = java.util.Map.of("player", new int[] {1, 0}, "set-hud", new int[] {6, 0},
		"set-screen", new int[] {2, 0}, "send", new int[] {4, 0}, "log", new int[] {2, 0}, "subscribe-key", new int[] {2, 1},
		"subscribe-screen", new int[] {2, 1}, "tick-every", new int[] {1, 0}, "item-number", new int[] {3, 0});
	/** The exports Weld Client calls, with their parameter counts (all {@code i32}, no results). */
	static final java.util.Map<String, Integer> EXPORT_PARAMS = java.util.Map.of("init", 0, "on-key", 2, "on-message", 4, "on-screen", 2, "on-tick", 0,
		"cabi_realloc", 4);
	static final List<String> EXPORTS = List.of("init", "on-key", "on-message", "on-screen", "on-tick", "memory", "cabi_realloc");
	static final int MAX_SIZE = 8 * 1024 * 1024, MAX_PAGES = 1024, MAX_FUNCTIONS = 100_000, MAX_GLOBALS = 10_000;
	static final long MAX_TABLE = 65_536;
	/** Instructions of features outside the allowlist (SIMD, threads, exceptions, tail calls, GC), by name prefix or part. */
	private static final List<String> REFUSED_PREFIXES = List.of("V128", "I8X16", "I16X8", "I32X4", "I64X2", "F32X4", "F64X2",
		"STRUCT_", "ARRAY_", "REF_I31", "I31_", "REF_CAST", "REF_TEST", "BR_ON_", "CALL_REF", "RETURN_CALL", "REF_AS_NON_NULL",
		"ANY_CONVERT", "EXTERN_CONVERT", "TRY", "THROW", "CATCH", "RETHROW", "DELEGATE");

	/** All client parts together may declare at most this much memory (bug C13). */
	static final long MAX_TOTAL_MEMORY = 256L * 1024 * 1024;

	private CodeCheck() {}

	/** A mod's client part, checked and compiled, ready to be instantiated. */
	record Part(ContentList.Code code, WasmModule module, Function<Instance, Machine> machine) {}

	/**
	 * Checks and compiles every client part a bundle lists, all or nothing (bug C12): its module is in the zip with
	 * the listed hash, passes {@link #check}, and compiles; the parts' memories fit in {@link #MAX_TOTAL_MEMORY}.
	 * Compiled code is kept in {@code codeCache}. Runs none of the code.
	 */
	static List<Part> checkAndCompile(java.util.zip.ZipFile zip, ContentList content, java.nio.file.Path codeCache) throws Refused, java.io.IOException {
		if (content.code() == null || content.code().isEmpty()) {
			return List.of();
		}
		List<Part> parts = new java.util.ArrayList<>();
		long memory = 0;
		for (ContentList.Code c : content.code()) {
			java.util.zip.ZipEntry entry = zip.getEntry("weld/code/" + c.mod() + ".wasm");
			if (entry == null || entry.getSize() != c.size() || c.size() > MAX_SIZE) {
				throw new Refused(c.mod() + "'s client code is missing or not the size listed");
			}
			byte[] wasm;
			try (var in = zip.getInputStream(entry)) {
				wasm = in.readNBytes(MAX_SIZE + 1);
			}
			if (!BundleStore.sha256(wasm).equals(c.sha256())) {
				throw new Refused(c.mod() + "'s client code doesn't match its hash");
			}
			WasmModule module = check(c.mod(), wasm);
			memory += (long) module.memorySection().get().getMemory(0).limits().maximumPages() * 65_536;
			if (memory > MAX_TOTAL_MEMORY) {
				throw new Refused("this server's client code may use more than " + MAX_TOTAL_MEMORY / (1024 * 1024) + " MiB of memory");
			}
			parts.add(new Part(c, module, compile(c.mod(), module, new CodeCache(codeCache, c.sha256()))));
		}
		return List.copyOf(parts);
	}

	/** A module that failed a check or didn't compile; the message names what and is shown to the player. */
	static final class Refused extends Exception {
		Refused(String message) {
			super(message);
		}

		Refused(String message, Throwable cause) {
			super(message, cause);
		}
	}

	/** Parses and checks one mod's module. */
	static WasmModule check(String mod, byte[] wasm) throws Refused {
		String which = mod + "'s client code";
		if (wasm.length > MAX_SIZE) {
			throw new Refused(which + " is " + wasm.length + " bytes, more than " + MAX_SIZE);
		}
		if (wasm.length >= 8 && wasm[4] != 1) {
			throw new Refused(which + " is a component, not a core module");
		}
		WasmModule m;
		try {
			m = Parser.parse(wasm);
		} catch (RuntimeException e) {
			throw new Refused(which + " isn't a valid WebAssembly module: " + e.getMessage(), e);
		}
		for (int i = 0; i < m.importSection().importCount(); i++) {
			Import imp = m.importSection().getImport(i);
			if (imp.importType() != ExternalType.FUNCTION || !imp.module().startsWith(HOST_MODULE) || !HOST_FUNCTIONS.contains(imp.name())) {
				throw new Refused(which + " imports " + imp.module() + " " + imp.name() + "; client code may only use Weld Client's functions");
			}
			var type = m.typeSection().getType(((com.dylibso.chicory.wasm.types.FunctionImport) imp).typeIndex());
			if (!shaped(type, SIGNATURES.get(imp.name())[0], SIGNATURES.get(imp.name())[1])) {
				throw new Refused(which + " uses " + imp.name() + " with another signature (built for another weld-client-mod?)");
			}
		}
		if (m.startSection().isPresent()) {
			throw new Refused(which + " has a start function");
		}
		int memories = m.memorySection().map(s -> s.memoryCount()).orElse(0);
		if (memories != 1) {
			throw new Refused(which + " has " + memories + " memories, not one");
		}
		MemoryLimits limits = m.memorySection().get().getMemory(0).limits();
		if (limits.shared() || limits.maximumPages() > MAX_PAGES || limits.initialPages() > MAX_PAGES) {
			throw new Refused(which + "'s memory is shared or may grow past " + MAX_PAGES + " pages (64 MiB)");
		}
		for (int i = 0; i < m.tableSection().tableCount(); i++) {
			Table t = m.tableSection().getTable(i);
			if (t.limits().min() > MAX_TABLE || t.limits().max() > MAX_TABLE) {
				throw new Refused(which + " has a table of more than " + MAX_TABLE + " entries");
			}
		}
		if (m.functionSection().functionCount() > MAX_FUNCTIONS || m.globalSection().globalCount() > MAX_GLOBALS) {
			throw new Refused(which + " has more than " + MAX_FUNCTIONS + " functions or " + MAX_GLOBALS + " globals");
		}
		Set<String> exports = new HashSet<>();
		for (int i = 0; i < m.exportSection().exportCount(); i++) {
			Export e = m.exportSection().getExport(i);
			if (e.exportType() == ExternalType.FUNCTION || e.exportType() == ExternalType.MEMORY) {
				exports.add(e.name());
			}
		}
		for (String e : EXPORTS) {
			if (!exports.contains(e)) {
				throw new Refused(which + " doesn't export " + e);
			}
		}
		int imported = m.importSection().count(ExternalType.FUNCTION);
		for (int i = 0; i < m.exportSection().exportCount(); i++) {
			Export e = m.exportSection().getExport(i);
			Integer params = EXPORT_PARAMS.get(e.name());
			if (params != null && (e.exportType() != ExternalType.FUNCTION || e.index() < imported
				|| !shaped(m.functionSection().getFunctionType(e.index() - imported, m.typeSection()), params, e.name().equals("cabi_realloc") ? 1 : 0))) {
				throw new Refused(which + " exports " + e.name() + " with another signature");
			}
		}
		for (FunctionBody body : m.codeSection().functionBodies()) {
			for (AnnotatedInstruction ins : body.instructions()) {
				String op = ins.opcode().name();
				if (op.contains("ATOMIC") || REFUSED_PREFIXES.stream().anyMatch(op::startsWith)) {
					throw new Refused(which + " uses " + op + ", a WebAssembly feature Weld Client doesn't run");
				}
			}
		}
		return m;
	}

	private static boolean shaped(com.dylibso.chicory.wasm.types.FunctionType t, int params, int results) {
		return t.params().size() == params && t.returns().size() == results
			&& t.params().stream().allMatch(v -> v.equals(com.dylibso.chicory.wasm.types.ValType.I32))
			&& t.returns().stream().allMatch(v -> v.equals(com.dylibso.chicory.wasm.types.ValType.I32));
	}

	/**
	 * Compiles a checked module to Java classes, through the cache if there is one; refuses one it can't compile
	 * fully. A cache entry Chicory can't load (half-written, or from something else) is deleted and the module
	 * compiled again (bug C20).
	 */
	static Function<Instance, Machine> compile(String mod, WasmModule module, CodeCache cache) throws Refused {
		long start = System.nanoTime();
		try {
			return compileOnce(mod, module, cache);
		} finally {
			WeldClient.LOG.info("Client code of {} ready in {} ms", mod, (System.nanoTime() - start) / 1_000_000);
		}
	}

	private static Function<Instance, Machine> compileOnce(String mod, WasmModule module, CodeCache cache) throws Refused {
		try {
			return compileWith(module, cache);
		} catch (RuntimeException | LinkageError first) {
			if (cache == null || cache.lastHits().isEmpty()) {
				throw new Refused(mod + "'s client code can't be compiled: " + first.getMessage(), first);
			}
			WeldClient.LOG.warn("Compiled code for {} didn't load; compiling it again", mod, first);
			cache.forget(cache.lastHits());
			try {
				return compileWith(module, cache);
			} catch (RuntimeException | LinkageError e) {
				throw new Refused(mod + "'s client code can't be compiled: " + e.getMessage(), e);
			}
		}
	}

	private static Function<Instance, Machine> compileWith(WasmModule module, CodeCache cache) {
		MachineFactoryCompiler.Builder b = MachineFactoryCompiler.builder(module).withInterpreterFallback(InterpreterFallback.FAIL);
		if (cache != null) {
			cache.startCompile();
			b.withCache(cache);
		}
		return b.compile();
	}
}
