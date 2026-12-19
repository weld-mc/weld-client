package com.sjims.weldclient;

import com.dylibso.chicory.runtime.Memory;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Reading and writing a client part's memory in the shapes wit-bindgen gives {@code weld:client@0.1.0}'s types
 * (the component model's canonical layout, for a core module). Everything read is checked as it's read (bug C15):
 * a bad length, a pointer outside the memory, text that isn't UTF-8, too many elements, an unknown id is a
 * {@link Fault}, which stops the part. What comes out is immutable, so the render thread only draws.
 */
final class GuestAbi {
	/** An {@code element} variant: a 1-byte case, then the largest case (sprite: 24 bytes) at offset 4. */
	static final int ELEMENT_SIZE = 28;
	static final int MAX_ELEMENTS = 128, MAX_TEXT = 256, MAX_ID = 256;
	/** {@code player-state}'s size; its fields' offsets are in {@link #writePlayer}. */
	static final int PLAYER_SIZE = 64;
	static final List<String> ANCHORS = List.of("top_left", "top_center", "top_right", "center_left", "center", "center_right",
		"bottom_left", "bottom_center", "bottom_right");

	private GuestAbi() {}

	/** What a part handed back was wrong: the part is switched off with this reason. */
	static final class Fault extends RuntimeException {
		Fault(String message) {
			super(message, null, false, false);
		}
	}

	/** One thing to draw, checked. */
	sealed interface Draw permits Rect, Sprite, Text, Item {}

	record Rect(int x, int y, int w, int h, int argb) implements Draw {}

	record Sprite(String id, int x, int y, int w, int h) implements Draw {}

	record Text(int x, int y, int argb, String text) implements Draw {}

	record Item(String id, int x, int y) implements Draw {}

	/** The player as the game saw them at the last client tick (bug C7: built on the client thread, never changed). */
	record Player(double x, double y, double z, float yaw, float pitch, float health, float maxHealth, int food,
		int heldItem, int heldCount, int selectedSlot, long gameTime) {
		static final Player NONE = new Player(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
	}

	private static int size(Memory m) {
		return m.pages() * 65_536;
	}

	/** Bytes [ptr, ptr + len) of the memory, checked to lie in it. */
	static byte[] bytes(Memory m, long ptr, long len, int max, String what) {
		if (len < 0 || len > max) {
			throw new Fault(what + " is " + len + " bytes, more than " + max);
		}
		if (ptr < 0 || ptr + len > size(m)) {
			throw new Fault(what + " lies outside the part's memory");
		}
		return m.readBytes((int) ptr, (int) len);
	}

	/** A string (UTF-8 bytes) of at most {@code maxChars} characters. */
	static String string(Memory m, long ptr, long len, int maxChars, String what) {
		byte[] utf8 = bytes(m, ptr, len, maxChars * 4, what);
		String s;
		try {
			s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(utf8)).toString();
		} catch (CharacterCodingException e) {
			throw new Fault(what + " isn't UTF-8 text");
		}
		if (s.codePointCount(0, s.length()) > maxChars) {
			throw new Fault(what + " is longer than " + maxChars + " characters");
		}
		return s;
	}

	/**
	 * A {@code list<element>}: at most {@link #MAX_ELEMENTS}, text at most {@link #MAX_TEXT} characters, each sprite
	 * and item one the game has.
	 */
	static List<Draw> elements(Memory m, long ptr, long len, Predicate<String> sprite, Predicate<String> item) {
		if (len < 0 || len > MAX_ELEMENTS) {
			throw new Fault("a draw list of " + len + " elements, more than " + MAX_ELEMENTS);
		}
		if (ptr < 0 || ptr % 4 != 0 || ptr + len * ELEMENT_SIZE > size(m)) {
			throw new Fault("a draw list outside the part's memory");
		}
		List<Draw> out = new ArrayList<>((int) len);
		for (int i = 0; i < len; i++) {
			int at = (int) ptr + i * ELEMENT_SIZE;
			int p = at + 4;
			switch (m.read(at)) {
				case 0 -> out.add(new Rect(m.readInt(p), m.readInt(p + 4), m.readInt(p + 8), m.readInt(p + 12), m.readInt(p + 16)));
				case 1 -> {
					String id = string(m, m.readU32(p), m.readU32(p + 4), MAX_ID, "a sprite's id");
					if (!sprite.test(id)) {
						throw new Fault("a sprite the game doesn't have: " + id);
					}
					out.add(new Sprite(id, m.readInt(p + 8), m.readInt(p + 12), m.readInt(p + 16), m.readInt(p + 20)));
				}
				case 2 -> out.add(new Text(m.readInt(p), m.readInt(p + 4), m.readInt(p + 8),
					string(m, m.readU32(p + 12), m.readU32(p + 16), MAX_TEXT, "a text")));
				case 3 -> {
					String id = string(m, m.readU32(p), m.readU32(p + 4), MAX_ID, "an item's id");
					if (!item.test(id)) {
						throw new Fault("an item the game doesn't have: " + id);
					}
					out.add(new Item(id, m.readInt(p + 8), m.readInt(p + 12)));
				}
				default -> throw new Fault("a draw list element of an unknown kind");
			}
		}
		return List.copyOf(out);
	}

	/** Writes {@code player-state} at {@code at} (the return area wit-bindgen passes). */
	static void writePlayer(Memory m, long at, Player s) {
		if (at < 0 || at % 8 != 0 || at + PLAYER_SIZE > size(m)) {
			throw new Fault("the player's return area lies outside the part's memory");
		}
		int a = (int) at;
		m.writeF64(a, s.x());
		m.writeF64(a + 8, s.y());
		m.writeF64(a + 16, s.z());
		m.writeF32(a + 24, s.yaw());
		m.writeF32(a + 28, s.pitch());
		m.writeF32(a + 32, s.health());
		m.writeF32(a + 36, s.maxHealth());
		m.writeI32(a + 40, s.food());
		m.writeI32(a + 44, s.heldItem());
		m.writeI32(a + 48, s.heldCount());
		m.writeI32(a + 52, s.selectedSlot());
		m.writeLong(a + 56, s.gameTime());
	}

	/** Writes an {@code option<u32>} at {@code at}: a 1-byte case, the value at offset 4. */
	static void writeOptionU32(Memory m, long at, Integer value) {
		if (at < 0 || at % 4 != 0 || at + 8 > size(m)) {
			throw new Fault("a return area lies outside the part's memory");
		}
		m.writeByte((int) at, (byte) (value == null ? 0 : 1));
		m.writeI32((int) at + 4, value == null ? 0 : value);
	}
}
