package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class SettingsTest {
	@Test
	void lightTakesTheLastMatchingRuleElseTheBase() {
		ContentList.Light light = new ContentList.Light(2, List.of(List.of("lit", "true", "15"), List.of("power", "3", "7")));
		assertEquals(2, Settings.light(light, Map.of("lit", "false")::get));
		assertEquals(15, Settings.light(light, Map.of("lit", "true")::get));
		assertEquals(7, Settings.light(light, Map.of("lit", "true", "power", "3")::get), "the last rule that matches wins");
		assertEquals(0, Settings.light(new ContentList.Light(0, List.of()), name -> null));
	}

	@Test
	void levelsAreWholeNumbersZeroToFifteen() {
		// Gson reads JSON numbers into strings as they're written: "15", and "15.0" from other writers.
		assertEquals(15, Settings.level("15"));
		assertEquals(15, Settings.level("15.0"));
		assertEquals(-1, Settings.level("16"));
		assertEquals(-1, Settings.level("1.5"));
		assertEquals(-1, Settings.level("bright"));
	}

	@Test
	void valuesAreBase64OrNull() {
		assertArrayEquals(new byte[] {16}, Settings.decode("EA=="));
		assertArrayEquals(new byte[] {(byte) 0xFB, (byte) 0xFF, 0x10}, Settings.decode("+/8Q"));
		assertNull(Settings.decode(null), "a removed component");
		assertThrows(IllegalArgumentException.class, () -> Settings.decode("not base64!"));
	}

	@Test
	void contentListReadsFormat3Fields() {
		ContentList list = ContentList.parse("""
			{ "bundle_format": 3, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "entries": [
			  { "kind": "block", "id": "t:lamp", "copy_of": "minecraft:redstone_lamp", "looks_like": "minecraft:redstone_lamp", "name": "Lamp",
			    "block": { "destroy_time": 0.3, "explosion_resistance": 0.3, "friction": 0.6, "requires_tool": false },
			    "light": { "base": 0, "when": [["lit", "true", 15]] } },
			  { "kind": "item", "id": "t:snack", "copy_of": "minecraft:emerald", "looks_like": "minecraft:emerald", "name": "Snack",
			    "components": { "minecraft:max_stack_size": "EA==", "minecraft:damage": null } }
			] }""");
		assertEquals(List.of(List.of("lit", "true", "15")), list.entries().get(0).light().when());
		assertEquals("EA==", list.entries().get(1).components().get("minecraft:max_stack_size"));
		assertNull(list.entries().get(1).components().get("minecraft:damage"));
		assertEquals(true, list.entries().get(1).components().containsKey("minecraft:damage"));
		assertEquals(false, list.entries().get(0).block().used(), "before format 8: absent, so false");
	}

	@Test
	void contentListReadsFormat8Used() {
		ContentList list = ContentList.parse("""
			{ "bundle_format": 8, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "entries": [
			  { "kind": "block", "id": "t:station", "copy_of": "minecraft:stone", "looks_like": "minecraft:smithing_table", "name": "Station",
			    "block": { "destroy_time": 1, "explosion_resistance": 6, "friction": 0.6, "requires_tool": true, "used": true } }
			] }""");
		assertEquals(true, list.entries().get(0).block().used());
		assertEquals(false, list.entries().get(0).block().immovable(), "before format 9: absent, so false");
	}

	@Test
	void contentListReadsFormat10HoldsItems() {
		ContentList list = ContentList.parse("""
			{ "bundle_format": 10, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "entries": [
			  { "kind": "block", "id": "t:crate", "copy_of": "minecraft:stone", "looks_like": "minecraft:stone", "name": "Crate",
			    "block": { "destroy_time": 1, "explosion_resistance": 6, "friction": 0.6, "requires_tool": true, "holds_items": true } }
			] }""");
		assertEquals(true, list.entries().get(0).block().holds_items());
	}

	@Test
	void contentListReadsFormat11ShownItems() {
		ContentList list = ContentList.parse("""
			{ "bundle_format": 11, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "vanilla_block_entity_types": 49, "entries": [
			  { "kind": "block", "id": "t:board", "copy_of": "minecraft:stone", "looks_like": "minecraft:stone", "name": "Board",
			    "block": { "destroy_time": 1, "explosion_resistance": 6, "friction": 0.6, "requires_tool": true, "immovable": true,
			      "shows": [{ "x": 0.25, "y": 1.0, "z": 0.5, "size": 0.75, "flat": true, "spins": false }] } }
			] }""");
		ContentList.BlockSettings block = list.entries().get(0).block();
		assertEquals(List.of(new ContentList.Shown(0.25F, 1, 0.5F, 0.75F, true, false)), block.shows());
		assertEquals(49, list.vanilla_block_entity_types());
		assertEquals(true, block.usable());
	}

	@Test
	void shownItemsMustBeOnTheirBlock() {
		assertEquals(false, new ContentList.Shown(Float.NaN, 1, 0, 1, false, false).usable());
		assertEquals(false, new ContentList.Shown(0, 100, 0, 1, false, false).usable());
		assertEquals(false, new ContentList.Shown(0, 1, 0, 0, false, false).usable());
		assertEquals(false, new ContentList.Shown(0, 1, 0, Float.POSITIVE_INFINITY, false, false).usable());
	}

	@Test
	void shownItemsRestOnTheirPoint() {
		net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(-0.5, -0.5, -0.03125, 0.5, 0.5, 0.03125);
		assertEquals(0.25F, ShownItemsRenderer.lift(new ContentList.Shown(0, 1, 0, 0.5F, false, false), box));
		assertEquals(0.015625F, ShownItemsRenderer.lift(new ContentList.Shown(0, 1, 0, 0.5F, true, false), box), "half its thickness, lying down");
	}

	private static ContentList sounds(String sounds, String step) {
		return ContentList.parse("""
			{ "bundle_format": 12, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "vanilla_sound_events": 1991,
			  "sounds": [%s], "entries": [
			  { "kind": "block", "id": "t:gong", "copy_of": "minecraft:stone", "looks_like": "minecraft:stone", "name": "Gong",
			    "block": { "destroy_time": 1, "explosion_resistance": 6, "friction": 0.6, "requires_tool": true,
			      "sounds": { "break": "minecraft:a", "step": "%s", "place": "minecraft:a", "hit": "minecraft:a", "fall": "minecraft:a", "volume": 1.0, "pitch": 0.5 } } }
			] }""".formatted(sounds, step));
	}

	@Test
	void contentListReadsFormat12Sounds() {
		ContentList list = sounds("{ \"id\": \"t:chime\", \"range\": null }, { \"id\": \"t:hum\", \"range\": 8.0 }", "t:chime");
		assertEquals(List.of(new ContentList.Sound("t:chime", null), new ContentList.Sound("t:hum", 8F)), list.sounds());
		assertEquals(1991, list.vanilla_sound_events());
		assertEquals(List.of("minecraft:a", "t:chime", "minecraft:a", "minecraft:a", "minecraft:a"), list.entries().get(0).block().sounds().all());
		assertEquals(List.of(), list.soundProblems("minecraft:a"::equals));
	}

	@Test
	void wrongSoundsAreRefused() {
		assertEquals(List.of("t:gong: sounds like t:other, which isn't a sound"), sounds("", "t:other").soundProblems("minecraft:a"::equals));
		assertEquals(3, sounds("{ \"id\": \"minecraft:x\" }, { \"id\": \"t:a\" }, { \"id\": \"t:a\" }, { \"id\": \"t:b\", \"range\": -1 }", "t:a")
			.soundProblems("minecraft:a"::equals).size());
	}

	private static ContentList particles(String particles) {
		return ContentList.parse("""
			{ "bundle_format": 13, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "vanilla_particle_types": 120,
			  "particles": [%s], "entries": [] }""".formatted(particles));
	}

	private static String particle(String id, String size, int lasts) {
		return """
			{ "id": "%s", "size": %s, "lasts": %d, "gravity": -0.1, "glows": true, "fades": false, "tint": 16711935, "collides": true, "always_shown": false }""".formatted(id, size, lasts);
	}

	@Test
	void contentListReadsFormat13Particles() {
		ContentList list = particles(particle("t:spark", "0.25", 20));
		assertEquals(List.of(new ContentList.ParticleKind("t:spark", 0.25F, 20, -0.1F, true, false, 0xFF00FF, true, false)), list.particles());
		assertEquals(120, list.vanilla_particle_types());
		assertEquals(List.of(), list.particleProblems());
		assertEquals(1F, WeldParticles.alpha(10, 20));
		assertEquals(0.5F, WeldParticles.alpha(15, 20));
	}

	@Test
	void wrongParticlesAreRefused() {
		String good = particle("t:a", "0.1", 20);
		assertEquals(5, particles(String.join(",", good, good, particle("minecraft:a", "0.1", 20), particle("t:b", "0", 20), particle("t:c", "17", 20), particle("t:d", "1", 0)))
			.particleProblems().size());
	}

	@Test
	void contentListReadsFormat14Attributes() {
		String list = """
			{ "bundle_format": 14, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "vanilla_attributes": 35,
			  "attributes": [%s], "attribute_ranges": [%s], "entries": [] }""";
		String luck = "{ \"id\": \"t:luck\", \"default\": 0.0, \"min\": 0.0, \"max\": 10.0 }";
		java.util.function.Function<String, Double> vanilla = id -> id.equals("minecraft:max_health") ? 20.0 : null;
		ContentList good = ContentList.parse(list.formatted(luck, "{ \"id\": \"minecraft:max_health\", \"min\": 1.0, \"max\": 4096.0 }"));
		assertEquals(List.of(new ContentList.AttributeKind("t:luck", 0, 0, 10)), good.attributes());
		assertEquals(35, good.vanilla_attributes());
		assertEquals(List.of(), good.attributeProblems(vanilla));
		String wrong = luck + "," + luck + ", { \"id\": \"minecraft:x\" }, { \"id\": \"t:a\", \"default\": 5, \"min\": 0, \"max\": 1 }";
		String ranges = "{ \"id\": \"minecraft:max_health\", \"min\": 30, \"max\": 40 }, { \"id\": \"t:luck\", \"min\": 0, \"max\": 1 }";
		assertEquals(5, ContentList.parse(list.formatted(wrong, ranges)).attributeProblems(vanilla).size());
		assertEquals("attribute.name.t.tail.length", ContentRegistrar.attributeText(net.minecraft.resources.Identifier.parse("t:tail/length")));
	}

	@Test
	void contentListReadsFormat15EffectsAndPotions() {
		String list = """
			{ "bundle_format": 15, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1,
			  "vanilla_attributes": 35, "attributes": [{ "id": "t:luck", "default": 0, "min": 0, "max": 10 }],
			  "vanilla_effects": 40, "effects": [%s], "vanilla_potions": 46, "potions": [%s], "entries": [] }""";
		String sight = """
			{ "id": "t:sight", "kind": "beneficial", "color": 14684511, "instant": false,
			  "changes": [{ "attribute": "t:luck", "id": "weld:t/effect/sight", "how": "add_value", "amount": 1.0 }] }""";
		String potion = "{ \"id\": \"t:sight\", \"name\": \"t.sight\", \"effects\": [{ \"effect\": \"%s\", \"ticks\": %d, \"level\": 1 }] }";
		java.util.function.Predicate<String> attribute = "minecraft:luck"::equals;
		java.util.function.Predicate<String> effect = "minecraft:speed"::equals;
		ContentList good = ContentList.parse(list.formatted(sight, potion.formatted("t:sight", 3600)));
		assertEquals(List.of(), good.effectProblems(attribute, effect));
		assertEquals(40, good.vanilla_effects());
		assertEquals(46, good.vanilla_potions());
		assertEquals(List.of(new ContentList.EffectChange("t:luck", "weld:t/effect/sight", "add_value", 1)), good.effects().getFirst().changes());
		assertEquals(List.of(new ContentList.Given("t:sight", 3600, 1)), good.potions().getFirst().effects());
		assertEquals(List.of(), ContentList.parse(list.formatted(sight, potion.formatted("minecraft:speed", -1))).effectProblems(attribute, effect));

		String wrong = String.join(",", sight, sight, sight.replace("t:sight", "minecraft:sight"), sight.replace("t:sight", "t:a").replace("beneficial", "nice"),
			sight.replace("t:sight", "t:b").replace("add_value", "add"), sight.replace("t:sight", "t:c").replace("t:luck", "t:lukc"));
		assertEquals(5, ContentList.parse(list.formatted(wrong, potion.formatted("t:sight", 1))).effectProblems(attribute, effect).size());
		String wrongPotions = String.join(",", potion.formatted("t:nothing", 1), potion.formatted("t:sight", 0).replace("t:sight\", \"name", "t:x\", \"name"),
			potion.formatted("t:sight", 1));
		assertEquals(3, ContentList.parse(list.formatted(sight, wrongPotions)).effectProblems(attribute, effect).size());
		assertEquals(1, ContentList.parse(list.replace("\"bundle_format\": 15", "\"bundle_format\": 14").formatted(sight, "")).effectProblems(attribute, effect).size());
	}

	@Test
	void contentListReadsFormat17Mobs() {
		String list = """
			{ "bundle_format": 17, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1,
			  "vanilla_attributes": 35, "attributes": [{ "id": "t:luck", "default": 0, "min": 0, "max": 10 }],
			  "vanilla_entity_types": 158, "mobs": [%s], "entries": [] }""";
		String golem = """
			{ "id": "t:golem", "kind": "creature", "width": 1.4, "height": 2.7, "eyes": 2.3, "fire_immune": true,
			  "attributes": [{ "id": "minecraft:max_health", "value": 60.0 }, { "id": "t:luck", "value": 1.0 }] }""";
		java.util.function.Predicate<String> attribute = "minecraft:max_health"::equals;
		ContentList good = ContentList.parse(list.formatted(golem));
		assertEquals(List.of(), good.mobProblems(attribute));
		assertEquals(158, good.vanilla_entity_types());
		assertFalse(good.mobs().getFirst().used());
		assertTrue(ContentList.parse(list.formatted(golem.replace("\"kind\"", "\"used\": true, \"kind\""))).mobs().getFirst().used());
		assertEquals(new ContentList.MobAttribute("minecraft:max_health", 60), good.mobs().getFirst().attributes().getFirst());

		String wrong = String.join(",", golem, golem, golem.replace("t:golem", "minecraft:golem"), golem.replace("t:golem", "t:a").replace("creature", "plant"),
			golem.replace("t:golem", "t:b").replace("1.4", "0"), golem.replace("t:golem", "t:c").replace("t:luck", "t:lukc"),
			golem.replace("t:golem", "t:d").replace("t:luck", "minecraft:max_health"));
		assertEquals(6, ContentList.parse(list.formatted(wrong)).mobProblems(attribute).size());
		assertEquals(1, ContentList.parse(list.replace("\"bundle_format\": 17", "\"bundle_format\": 16").formatted(golem)).mobProblems(attribute).size());
	}

	@Test
	void onlyAnimalsEat() {
		String list = """
			{ "bundle_format": 17, "minecraft": "26.3", "entries": [], "mobs": [{ "id": "t:beetle", "kind": "%s", "width": 1, "height": 1,
			  "eyes": 1, "attributes": [], "food": [%s] }] }""";
		ContentList good = ContentList.parse(list.formatted("animal", "\"t:berry\", \"minecraft:wheat\""));
		assertEquals(List.of(), good.mobProblems(name -> false));
		assertEquals(List.of("t:berry", "minecraft:wheat"), good.mobs().getFirst().food());
		assertEquals(1, ContentList.parse(list.formatted("creature", "\"t:berry\"")).mobProblems(name -> false).size());
		assertEquals(1, ContentList.parse(list.formatted("animal", "\"No Name\"")).mobProblems(name -> false).size());
	}

	@Test
	void aMobsModelIsBuiltFromItsParts() {
		String box = "{ \"from\": [-4, -4, -8], \"size\": [8, 8, 8], \"uv\": [0, 0], \"inflate\": 0.5, \"mirror\": true }";
		String part = "{ \"name\": \"%s\", %s \"at\": [0, 12, -6], \"turned\": [1.5, 0, 0], \"boxes\": [" + box + "] }";
		String list = """
			{ "bundle_format": 17, "minecraft": "26.3", "entries": [], "mobs": [{ "id": "t:golem", "kind": "creature", "width": 1, "height": 1,
			  "eyes": 1, "attributes": [], "model": { "texture_width": 64, "texture_height": 32, "parts": [%s] } }] }""";
		String body = part.formatted("body", "");
		String head = part.formatted("head", "\"parent\": \"body\",");
		ContentList good = ContentList.parse(list.formatted(body + "," + head));
		assertEquals(List.of(), good.mobProblems(name -> false));
		var root = WeldMobRenderer.parts(good.mobs().getFirst().model());
		assertEquals(12, root.getChild("weld/body").getChild("weld/head").y);
		assertEquals(1.5F, root.getChild("weld/body").getChild("weld/head").getInitialPose().xRot());
		assertEquals(3, root.getAllParts().size());

		String walk = """
			{ "name": "walk", "seconds": 1, "loops": true, "moves": [{ "part": "%s", "channel": "rotation",
			  "keys": [{ "at": 0, "to": [30, 0, 0] }, { "at": 0.5, "to": [-30, 0, 0], "then": [0, 0, 5], "smooth": true }] }] }""";
		String moving = list.formatted(body + "," + head).replace("\"attributes\": [],", "\"attributes\": [], \"animations\": [" + walk + "],");
		ContentList moves = ContentList.parse(moving.formatted("head"));
		assertEquals(List.of(), moves.mobProblems(name -> false));
		ContentList.MobKind golem = moves.mobs().getFirst();
		var model = new WeldMobRenderer.Model(WeldMobRenderer.parts(golem.model()), golem.animations());
		var state = new WeldMobRenderer.State();
		state.xRot = 90;
		model.setupAnim(state);
		assertEquals(1.5F + (float) (Math.PI / 2), model.root().getChild("weld/body").getChild("weld/head").xRot, 1e-4F);
		// Of a part that isn't there, a moment before the one before it, and without a model.
		for (String wrong : List.of(moving.formatted("tail"), moving.formatted("head").replace("\"at\": 0,", "\"at\": 0.7,"),
			moving.formatted("head").replace("\"model\"", "\"modle\""))) {
			assertEquals(1, ContentList.parse(wrong).mobProblems(name -> false).size(), wrong);
		}

		// A parent after its child, a name twice, two numbers for three, a box without a size, no parts.
		for (String wrong : List.of(head + "," + body, body + "," + body, body.replace("0, 12, -6", "0, 12"), body.replace("\"size\": [8, 8, 8],", ""), "")) {
			assertEquals(1, ContentList.parse(list.formatted(wrong)).mobProblems(name -> false).size(), wrong);
		}
	}

	@Test
	void contentListReadsFormat9Immovable() {
		ContentList list = ContentList.parse("""
			{ "bundle_format": 9, "minecraft": "26.3", "vanilla_blocks": 1, "vanilla_states": 1, "vanilla_items": 1, "entries": [
			  { "kind": "block", "id": "t:chest", "copy_of": "minecraft:stone", "looks_like": "minecraft:stone", "name": "Chest",
			    "block": { "destroy_time": 1, "explosion_resistance": 6, "friction": 0.6, "requires_tool": true, "used": true, "immovable": true } }
			] }""");
		assertEquals(true, list.entries().get(0).block().immovable());
	}

	/** Weld and Weld Client take the same components (bug A4): checked against Weld's source, when it's beside this repo. */
	@Test
	void theAllowListMatchesWelds() throws IOException {
		Path rust = Path.of("../weld/mods/steel/weld_api/src/settings.rs");
		Assumptions.assumeTrue(Files.exists(rust), "Weld's source isn't beside this repo");
		String text = Files.readString(rust);
		Matcher block = Pattern.compile("ALLOWED_COMPONENTS: &\\[&str\\] = &\\[(.*?)\\];", Pattern.DOTALL).matcher(text);
		Assumptions.assumeTrue(block.find());
		List<String> theirs = new ArrayList<>();
		Matcher id = Pattern.compile("\"([a-z0-9_:./-]+)\"").matcher(block.group(1));
		while (id.find()) {
			theirs.add(id.group(1));
		}
		assertEquals(theirs, Settings.ALLOWED_COMPONENTS);
	}

	/** Extra slots (format 18): as Weld writes them (bundle.rs), with their screen; mistakes are refused. */
	@Test
	void contentListReadsFormat18ExtraSlots() {
		String list = """
			{ "bundle_format": 18, "minecraft": "26.3", "entries": [],
			  "menus": [{ "id": "weld:worn", "slots": [{ "name": "ring.0" }, { "name": "ring.1" }, { "name": "gems:socket.0" }] }],
			  "worn": { "slots": [{ "name": "ring", "display": "Ring", "icon": null, "count": %s, "tag": "weld:worn/ring" },
			      { "name": "gems:socket", "display": "Socket", "icon": "gems:gui/socket", "count": 1, "tag": "gems:worn/socket" }],
			    "items": [{ "item": "gems:ruby_ring", "slot": "%s", "only_one": true,
			      "modifiers": [{ "attribute": "minecraft:max_health", "how": "%s", "amount": 4.0 }],
			      "effects": [{ "effect": "minecraft:speed", "level": 2 }] }] } }""";
		java.util.Set<String> items = java.util.Set.of("gems:ruby_ring");
		ContentList good = ContentList.parse(list.formatted("2", "ring", "add_value"));
		assertEquals(List.of(), good.wornProblems(items));
		assertEquals(net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE, good.worn().items().get(0).modifiers().get(0).operation());
		assertEquals(1, ContentList.parse(list.formatted("1", "ring", "add_value")).wornProblems(items).size(), "not its screen's size");
		assertEquals(1, ContentList.parse(list.formatted("2", "belt", "add_value")).wornProblems(items).size(), "no such slot");
		assertEquals(1, ContentList.parse(list.formatted("2", "ring", "twice")).wornProblems(items).size(), "no such change");
		assertEquals(1, good.wornProblems(java.util.Set.of()).size(), "no such item");
		assertEquals(1, ContentList.parse(list.replace("\"bundle_format\": 18", "\"bundle_format\": 17").formatted("2", "ring", "add_value")).wornProblems(items).size());
	}
}
