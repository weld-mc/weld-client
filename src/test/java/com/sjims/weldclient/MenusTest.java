package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Mod screens (Weld's client.md 8c): bugs M2 (slot counts), M5 (layouts checked), M6 (shift-clicks predicted as the server does). */
class MenusTest {
	private static final Set<String> ITEMS = Set.of("gems:ruby");

	/** The design's Ruby Polisher, as Weld writes it (bundle.rs's test). */
	private static ContentList.Menu polisher(List<ContentList.Route> routes, boolean fallback) {
		return new ContentList.Menu("gems:polisher", 176, 166, null, List.of(8, 6),
			List.of(new ContentList.MenuSlot("input", 56, 35, "item", "gems:ruby"), new ContentList.MenuSlot("output", 116, 35, "nothing", null)),
			List.of(8, 84), routes, fallback,
			List.of(new ContentList.Progress("progress", 79, 34, 24, 17, "minecraft:container/furnace/burn_progress", 60, "right")),
			List.of(new ContentList.Button("polish", 52, 60, 72, 20, "Polish")), null, false);
	}

	private static final List<ContentList.Route> ROUTES = List.of(
		new ContentList.Route("player", List.of("input"), "forward"),
		new ContentList.Route("output", List.of("player"), "backward"));

	private static List<String> problems(int format, ContentList.Menu... menus) {
		return ContentList.menuProblems(format, List.of(menus), ITEMS);
	}

	@Test
	void aGoodScreenHasNoProblemsAndTheServersSlotCount() {
		assertEquals(List.of(), problems(5, polisher(ROUTES, true)));
		assertEquals(2 + 36, polisher(ROUTES, true).slotCount(), "bug M2");
	}

	@Test
	void screensTheClientCouldntDrawAreRefused() {
		ContentList.Menu outside = new ContentList.Menu("gems:bad", 100, 100, null, List.of(8, 6),
			List.of(new ContentList.MenuSlot("a", 0, 0, "any", null), new ContentList.MenuSlot("a", 10, 10, "weird", null)),
			List.of(8, 84), List.of(new ContentList.Route("a", List.of("a", "c"), "forward"), new ContentList.Route("a", List.of("player"), "sideways")),
			false, List.of(new ContentList.Progress("p", 0, 90, 10, 20, "minecraft:x", 40_000, "right")),
			List.of(new ContentList.Button("b", 90, 90, 20, 20, "x".repeat(65))), null, false);
		List<String> got = problems(5, outside);
		for (String expected : List.of(
			"screen gems:bad: slot a is outside the screen",
			"screen gems:bad: a slot is incomplete or its name is used twice",
			"screen gems:bad: the player's inventory is outside the screen",
			"screen gems:bad: progress p is outside the screen",
			"screen gems:bad: progress p has a bad sprite, max or direction",
			"screen gems:bad: button b is outside the screen",
			"screen gems:bad: button b's label is longer than 64",
			"screen gems:bad: shift-click: c is not a slot",
			"screen gems:bad: shift-click: a goes to itself",
			"screen gems:bad: a shift-click route is incomplete")) {
			assertTrue(got.contains(expected), "missing \"" + expected + "\" in " + got);
		}
		assertEquals(List.of("screen gems:polisher: listed twice"), problems(5, polisher(ROUTES, true), polisher(ROUTES, true)));
		assertEquals(List.of("mod screens in a format 4 bundle"), problems(4, polisher(ROUTES, true)));
		assertEquals(List.of("minecraft:polisher: not a mod's own name"), problems(5, new ContentList.Menu("minecraft:polisher", 1, 1, null,
			List.of(0, 0), List.of(), null, List.of(), false, List.of(), List.of(), null, false)));
		assertEquals(List.of("screen gems:polisher: slot input accepts gems:ruby, which isn't an item"),
			ContentList.menuProblems(5, List.of(polisher(ROUTES, true)), Set.of()), "an item the list doesn't register");
		List<ContentList.MenuSlot> many = new ArrayList<>();
		for (int i = 0; i < 300; i++) {
			many.add(new ContentList.MenuSlot("s" + i, 1, 1, "any", null));
		}
		assertEquals(List.of("screen gems:many: too many parts"), problems(5, new ContentList.Menu("gems:many", 256, 256, null, List.of(0, 0),
			many, null, List.of(), false, List.of(), List.of(), null, false)));
	}

	/** A chest-like screen of one loose slot, then a grid of 3 by 2. */
	private static ContentList.Menu crate(List<ContentList.Group> groups, List<ContentList.Route> routes) {
		List<ContentList.MenuSlot> slots = new ArrayList<>();
		slots.add(new ContentList.MenuSlot("key", 8, 60, "any", null));
		for (int i = 0; i < 6; i++) {
			slots.add(new ContentList.MenuSlot("items." + i, 8 + 18 * (i % 3), 18 + 18 * (i / 3), "any", null));
		}
		return new ContentList.Menu("gems:crate", 176, 166, null, List.of(8, 6), slots, List.of(8, 84), routes, false, List.of(), List.of(), groups, true);
	}

	/** Bug F14: a grid is one range, as the server's section. */
	@Test
	void aGridIsOneRange() {
		List<ContentList.Group> groups = List.of(new ContentList.Group("items", 1, 6));
		ContentList.Menu crate = crate(groups, List.of(new ContentList.Route("player", List.of("items", "key"), "forward"),
			new ContentList.Route("items", List.of("player"), "backward")));
		assertEquals(List.of(), problems(10, crate));
		assertEquals("7..43 -> 1..7 0..1; 1..7 -> 7..43 backward; ", ranges(ShiftClicks.of(crate)));
		assertEquals(List.of("screen gems:crate: slot groups in a format 9 bundle"), problems(9, crate));
	}

	@Test
	void aBadGridIsRefused() {
		assertEquals(List.of("screen gems:crate: group items isn't slots of its own"), problems(10, crate(List.of(new ContentList.Group("items", 1, 7)), List.of())));
		assertEquals(List.of("screen gems:crate: group items isn't slots of its own"),
			problems(10, crate(List.of(new ContentList.Group("items", 5, Integer.MAX_VALUE)), List.of())));
		assertEquals(List.of("screen gems:crate: group b isn't slots of its own"),
			problems(10, crate(List.of(new ContentList.Group("a", 1, 3), new ContentList.Group("b", 3, 2)), List.of())), "two groups share a slot");
		assertEquals(List.of("screen gems:crate: a group is incomplete or its name is used twice"),
			problems(10, crate(List.of(new ContentList.Group("key", 1, 3)), List.of())));
		assertEquals(List.of("screen gems:crate: shift-click: items.0 is not a slot"),
			problems(10, crate(List.of(new ContentList.Group("items", 1, 6)), List.of(new ContentList.Route("player", List.of("items.0"), "forward")))),
			"a grid's slot is reached through the grid");
	}

	private static String ranges(List<ShiftClicks.Moves> moves) {
		StringBuilder out = new StringBuilder();
		for (ShiftClicks.Moves m : moves) {
			out.append(m.from()).append("..").append(m.fromEnd()).append(" ->");
			m.targets().forEach(t -> out.append(' ').append(t[0]).append("..").append(t[1]));
			out.append(m.backward() ? " backward; " : "; ");
		}
		return out.toString();
	}

	/** Bug M6: the same ranges as the server's menus.rs builds (screen slots 0 and 1, inventory 2..29, hotbar 29..38; "player" as a target is 2..38, as vanilla). */
	@Test
	void shiftClicksFollowTheServersRoutes() {
		assertEquals("2..29 -> 0..1 29..38; 29..38 -> 0..1 2..29; 1..2 -> 2..38 backward; ",
			ranges(ShiftClicks.of(polisher(ROUTES, true))), "with the fallback, each half goes to the input, then the other half");
		assertEquals("2..38 -> 0..1; 1..2 -> 2..38 backward; ", ranges(ShiftClicks.of(polisher(ROUTES, false))));
		assertEquals("2..29 -> 29..38; 29..38 -> 2..29; ", ranges(ShiftClicks.of(polisher(List.of(), true))), "vanilla's fallback alone");
	}
}
