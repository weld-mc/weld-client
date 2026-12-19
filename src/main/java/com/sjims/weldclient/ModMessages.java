package com.sjims.weldclient;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * {@code weld:mod} bodies, both ways (Weld design client.md 8f-4): the mod's id and the channel (each a VarInt length
 * and UTF-8), then the message's bytes. Read strictly; a body over vanilla's serverbound limit is refused both ways
 * (an oversized payload drops the connection).
 */
final class ModMessages {
	static final int MAX_BODY = 32_767, MAX_CHANNEL = 64, MAX_MOD = 64;

	record Message(String mod, String channel, byte[] data) {}

	private ModMessages() {}

	/** A mod id as Weld writes them: 1 to 64 of a-z, 0-9 and _. */
	static boolean validMod(String mod) {
		return !mod.isEmpty() && mod.length() <= MAX_MOD && mod.chars().allMatch(c -> c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_');
	}

	/** A channel's name: 1 to 64 characters, none of them control characters. */
	static boolean validChannel(String channel) {
		int n = channel.codePointCount(0, channel.length());
		return n >= 1 && n <= MAX_CHANNEL && channel.codePoints().noneMatch(Character::isISOControl);
	}

	/** The body's size for a message of {@code dataLength} bytes. */
	static int size(String mod, String channel, int dataLength) {
		int m = mod.getBytes(StandardCharsets.UTF_8).length, c = channel.getBytes(StandardCharsets.UTF_8).length;
		return varIntSize(m) + m + varIntSize(c) + c + dataLength;
	}

	static byte[] body(String mod, String channel, byte[] data) {
		ByteArrayOutputStream out = new ByteArrayOutputStream(size(mod, channel, data.length));
		for (String s : new String[] {mod, channel}) {
			byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
			writeVarInt(out, utf8.length);
			out.writeBytes(utf8);
		}
		out.writeBytes(data);
		return out.toByteArray();
	}

	/** The message in a body, or null when it isn't one (too large, cut short, a bad id or channel). */
	static Message read(byte[] body) {
		if (body.length > MAX_BODY) {
			return null;
		}
		int[] at = {0};
		String mod = string(body, at, MAX_MOD);
		String channel = mod == null ? null : string(body, at, MAX_CHANNEL * 4);
		if (mod == null || channel == null || !validMod(mod) || !validChannel(channel)) {
			return null;
		}
		return new Message(mod, channel, Arrays.copyOfRange(body, at[0], body.length));
	}

	private static String string(byte[] body, int[] at, int maxBytes) {
		int len = readVarInt(body, at);
		if (len < 0 || len > maxBytes || len > body.length - at[0]) {
			return null;
		}
		try {
			String s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body, at[0], len)).toString();
			at[0] += len;
			return s;
		} catch (CharacterCodingException e) {
			return null;
		}
	}

	/** A VarInt of at most 5 bytes; -1 if cut short or too long. */
	private static int readVarInt(byte[] b, int[] at) {
		int value = 0;
		for (int i = 0; i < 5; i++) {
			if (at[0] >= b.length) {
				return -1;
			}
			int x = b[at[0]++];
			value |= (x & 0x7F) << (7 * i);
			if ((x & 0x80) == 0) {
				return value;
			}
		}
		return -1;
	}

	private static void writeVarInt(ByteArrayOutputStream out, int value) {
		while ((value & ~0x7F) != 0) {
			out.write((value & 0x7F) | 0x80);
			value >>>= 7;
		}
		out.write(value);
	}

	private static int varIntSize(int value) {
		int n = 1;
		while ((value & ~0x7F) != 0) {
			value >>>= 7;
			n++;
		}
		return n;
	}
}
