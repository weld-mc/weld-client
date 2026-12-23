package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Client code (Weld design client.md 8f-2): the code list, the player's trust in it, and the address it's keyed by. */
class CodeTest {
	private static final String HASH_A = "a".repeat(64), HASH_B = "b".repeat(64);

	private static ContentList.Code code(String mod, String sha) {
		return new ContentList.Code(mod, "Gems", "1.0", "https://example.com/gems", sha, 1000);
	}

	@Test
	void theFormatThisClientReadsIsSeven() {
		assertEquals(15, ContentList.BUNDLE_FORMAT);
	}

	@Test
	void theCodeListIsCheckedBeforeAnythingIsAsked() {
		assertEquals(List.of(), ContentList.codeProblems(7, List.of(code("gems", HASH_A), code("ores", HASH_B))));
		assertEquals(List.of("client code in a format 6 bundle"), ContentList.codeProblems(6, List.of(code("gems", HASH_A))));
		for (ContentList.Code bad : List.of(
			new ContentList.Code("Gems!", "Gems", "1", "", HASH_A, 10),
			new ContentList.Code("gems", " ", "1", "", HASH_A, 10),
			new ContentList.Code("gems", "Gems", "1", "http://example.com", HASH_A, 10),
			new ContentList.Code("gems", "Gems", "1", "", "abc", 10),
			new ContentList.Code("gems", "Gems", "1", "", HASH_A, 0),
			new ContentList.Code("gems", "Gems", "1", "", HASH_A, ContentList.MAX_CODE_SIZE + 1),
			new ContentList.Code("gems", null, "1", "", HASH_A, 10))) {
			assertEquals(1, ContentList.codeProblems(7, List.of(bad)).size(), bad.toString());
		}
		assertEquals(1, ContentList.codeProblems(7, List.of(code("gems", HASH_A), code("gems", HASH_B))).size(), "one per mod");
		List<ContentList.Code> big = List.of(5L, 5L, 5L, 5L, 5L).stream()
			.map(n -> new ContentList.Code("m" + Math.random(), "M", "1", "", HASH_A, 7L * 1024 * 1024)).toList();
		assertTrue(ContentList.codeProblems(7, big).stream().anyMatch(p -> p.contains("add up to")));
	}

	@Test
	void trustIsPerServerAndPerCodeAndSurvivesARestart(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("code-trust.json");
		CodeTrust trust = new CodeTrust(file);
		List<ContentList.Code> both = List.of(code("gems", HASH_A), code("ores", HASH_B));
		assertEquals(both, trust.untrusted("play.example.com:25565", both), "nothing trusted yet");

		trust.trust("play.example.com:25565", List.of(both.get(0)));
		assertEquals(List.of(both.get(1)), trust.untrusted("play.example.com:25565", both));
		assertEquals(both, trust.untrusted("other.example.com:25565", both), "per server");

		CodeTrust again = new CodeTrust(file);
		ContentList.Code changed = code("gems", HASH_B);
		assertEquals(List.of(changed), again.untrusted("play.example.com:25565", List.of(changed)), "changed code asks again");
		assertTrue(again.changed("play.example.com:25565", changed));
		assertFalse(again.changed("play.example.com:25565", code("ores", HASH_B)), "never trusted: new, not changed");
	}

	@Test
	void anUnreadableTrustFileTrustsNothing(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("code-trust.json");
		Files.writeString(file, "{ not json");
		List<ContentList.Code> one = List.of(code("gems", HASH_A));
		assertEquals(one, new CodeTrust(file).untrusted("s:1", one));
	}

	@Test
	void theTrustKeyIsTheLowerCaseHostAndThePort() {
		assertEquals("play.example.com:25565", ConnectionTarget.keyOf(new ServerAddress(" Play.Example.COM ", 25565)));
		assertEquals("localhost:25566", ConnectionTarget.keyOf(ServerAddress.parseString("localhost:25566")));
	}

	@Test
	void aServerKeptUnderItsOldKeyMovesToTheNewOne(@TempDir Path dir) throws Exception {
		BundleStore store = new BundleStore(dir);
		store.offeredBy("localhost", HASH_A);
		store.offeredBy("localhost:25566", "localhost", HASH_A);
		BundleStore.State state = store.state();
		assertEquals(HASH_A, state.servers.get("localhost:25566"));
		assertFalse(state.servers.containsKey("localhost"), "moved, not copied");
	}
}
