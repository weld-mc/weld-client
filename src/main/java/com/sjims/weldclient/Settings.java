package com.sjims.weldclient;

import java.util.Base64;
import java.util.List;
import java.util.function.Function;

/**
 * The parts of format 3 (a server's item components and block light, Weld's `settings.rs`) that need no
 * game: the components a bundle may change, decoding their values, and the light rules.
 */
final class Settings {
	private Settings() {}

	/** The components a bundle may change; the same list as Weld's {@code ALLOWED_COMPONENTS} (a test checks). */
	static final List<String> ALLOWED_COMPONENTS = List.of(
		"minecraft:max_stack_size",
		"minecraft:max_damage",
		"minecraft:damage",
		"minecraft:food",
		"minecraft:consumable",
		"minecraft:damage_resistant",
		"minecraft:attribute_modifiers",
		"minecraft:provides_trim_material",
		"minecraft:jukebox_playable",
		"minecraft:provides_banner_patterns",
		"minecraft:tool",
		"minecraft:enchantable",
		"minecraft:repairable",
		"minecraft:equippable",
		"minecraft:use_remainder");

	/** A component's value in vanilla's network form; {@code null} for a removed one. */
	static byte[] decode(String base64) {
		return base64 == null ? null : Base64.getDecoder().decode(base64);
	}

	/**
	 * The light of a state: the last rule whose property has its value, else the base level.
	 *
	 * @param valueOf a property's value in the state, by name ({@code null} when it has none)
	 */
	static int light(ContentList.Light light, Function<String, String> valueOf) {
		for (int i = light.when().size() - 1; i >= 0; i--) {
			List<String> rule = light.when().get(i);
			if (rule.get(1).equals(valueOf.apply(rule.get(0)))) {
				return level(rule.get(2));
			}
		}
		return light.base();
	}

	/** A rule's level, or -1 when it isn't a whole number 0 to 15. */
	static int level(String text) {
		try {
			double v = Double.parseDouble(text);
			return v == Math.rint(v) && v >= 0 && v <= 15 ? (int) v : -1;
		} catch (NumberFormatException e) {
			return -1;
		}
	}
}
