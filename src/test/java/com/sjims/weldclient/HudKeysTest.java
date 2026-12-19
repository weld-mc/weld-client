package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** HUD elements and keys (Weld's client.md 8d): bugs H3 (payloads read strictly), K1 (changes only), K5, K6. */
class HudKeysTest {
	private static final List<ContentList.Hud> HUD = List.of(
		new ContentList.Hud("gems:polish_bar", "bar", "gems:hud/polish_bar", null, "top_center", 0, 20),
		new ContentList.Hud("gems:note", "text", null, 5, "bottom_center", 0, -60),
		new ContentList.Hud("gems:gem", "icon", "minecraft:hud/heart/full", null, "top_left", 4, 4));

	@Test
	void theServersTemplatesHaveNoProblems() {
		assertEquals(List.of(), ContentList.hudProblems(6, HUD));
		assertEquals(List.of("HUD elements in a format 5 bundle"), ContentList.hudProblems(5, HUD));
	}

	@Test
	void templatesTheClientCouldntDrawAreRefused() {
		List<String> problems = ContentList.hudProblems(6, List.of(
			new ContentList.Hud("gems:a", "gauge", null, null, "top_left", 0, 0),
			new ContentList.Hud("gems:b", "text", null, 0, "top_left", 0, 0),
			new ContentList.Hud("gems:c", "bar", null, null, "middle", 0, 0),
			new ContentList.Hud("gems:d", "icon", "gems:x", null, "center", 5000, 0),
			new ContentList.Hud("minecraft:e", "icon", "gems:x", null, "center", 0, 0),
			new ContentList.Hud("gems:f", null, null, null, null, 0, 0)));
		assertEquals(List.of(
			"HUD element gems:a: kind \"gauge\" isn't one this Weld Client knows",
			"HUD element gems:b: its length is not 1 to 256",
			"HUD element gems:c: anchor \"middle\" isn't one this Weld Client knows",
			"HUD element gems:c: its sprite isn't a sprite name",
			"HUD element gems:d: placed more than 4096 pixels from its anchor",
			"minecraft:e: not a mod's own name",
			"a HUD element is incomplete"), problems);
	}

	private static byte[] bar(int index, float value) {
		return ByteBuffer.allocate(6).put((byte) index).put((byte) 1).putFloat(value).array();
	}

	@Test
	void payloadsAreReadStrictly() {
		assertEquals(new HudOverlay.Update(0, new HudOverlay.Bar(0.5f)), HudOverlay.read(bar(0, 0.5f), HUD));
		assertEquals(new HudOverlay.Update(1, new HudOverlay.Text("Hi")), HudOverlay.read(HudOverlay.textPayload(1, "Hi"), HUD));
		assertEquals(new HudOverlay.Update(2, new HudOverlay.Shown()), HudOverlay.read(new byte[] {2, 3}, HUD));
		assertEquals(new HudOverlay.Update(1, null), HudOverlay.read(new byte[] {1, 0}, HUD), "hidden");

		assertNull(HudOverlay.read(new byte[] {3, 0}, HUD), "an index this bundle hasn't");
		assertNull(HudOverlay.read(bar(0, 1.5f), HUD), "a bar past full");
		assertNull(HudOverlay.read(bar(1, 0.5f), HUD), "a bar's value for a text");
		assertNull(HudOverlay.read(HudOverlay.textPayload(1, "Too long"), HUD), "longer than its template");
		assertNull(HudOverlay.read(new byte[] {0, 3}, HUD), "show is for icons");
		assertNull(HudOverlay.read(new byte[] {2, 3, 0}, HUD), "trailing bytes");
		assertNull(HudOverlay.read(new byte[] {2, 9}, HUD), "unknown");
		assertNull(HudOverlay.read(new byte[] {2}, HUD), "cut short");
	}

	@Test
	void elementsArePlacedFromTheirAnchor() {
		assertArrayEquals(new int[] {4, 4}, HudOverlay.place("top_left", 4, 4, 10, 10, 400, 300));
		assertArrayEquals(new int[] {195, 20}, HudOverlay.place("top_center", 0, 20, 10, 10, 400, 300));
		assertArrayEquals(new int[] {390, 145}, HudOverlay.place("center_right", 0, 0, 10, 10, 400, 300));
		assertArrayEquals(new int[] {150, 230}, HudOverlay.place("bottom_center", 0, -60, 100, 10, 400, 300));
	}

	@Test
	void keysNeedANameACategoryAndAKnownDefault() {
		Set<String> known = Set.of("key.keyboard.k", "key.keyboard.unknown");
		assertEquals(List.of(), ContentList.keyProblems(6, List.of(new ContentList.Key("gems:show_time", "Show polishing time", "key.keyboard.k", "Gems")), known::contains));
		List<String> problems = ContentList.keyProblems(6, List.of(
			new ContentList.Key("gems:a", "A", "key.keyboard.kk", "Gems"),
			new ContentList.Key("gems:b", " ", "key.keyboard.k", "Gems"),
			new ContentList.Key("gems:b", "B", "key.keyboard.k", "Gems"),
			new ContentList.Key("gems:c", "C", null, "Gems")), known::contains);
		assertEquals(List.of(
			"key gems:a: its default key.keyboard.kk isn't a key this game knows",
			"key gems:b: its name or category is empty or longer than 64",
			"key gems:b: listed twice",
			"a key is incomplete"), problems);
	}

	@Test
	void onlyChangedKeysAreSentAndARespawnReleasesThem() {
		Keys.Held held = new Keys.Held(3);
		assertEquals(List.of(), held.changed(new boolean[] {false, false, false}));
		assertEquals(List.of(0, 2), held.changed(new boolean[] {true, false, true}));
		assertEquals(List.of(), held.changed(new boolean[] {true, false, true}), "held, not pressed again");
		assertEquals(List.of(0), held.changed(new boolean[] {false, false, true}));
		assertEquals(List.of(2), held.releaseAll(), "a respawn: what was sent held is released");
		assertEquals(List.of(2), held.changed(new boolean[] {false, false, true}), "still held: sent again");
		held.forget();
		assertEquals(List.of(2), held.changed(new boolean[] {false, false, true}), "a new connection");
	}

	@Test
	void theFormatThisClientReadsIsSix() {
		assertEquals(6, ContentList.BUNDLE_FORMAT);
		assertTrue(ContentList.ANCHORS.contains("bottom_right"));
	}
}
