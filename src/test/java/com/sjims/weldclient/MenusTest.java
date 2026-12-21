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
			List.of(new ContentList.Button("polish", 52, 60, 72, 20, "Polish")));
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
			List.of(new ContentList.Button("b", 90, 90, 20, 20, "x".repeat(65))));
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
			List.of(0, 0), List.of(), null, List.of(), false, List.of(), List.of())));
		assertEquals(List.of("screen gems:polisher: slot input accepts gems:ruby, which isn't an item"),
			ContentList.menuProblems(5, List.of(polisher(ROUTES, true)), Set.of()), "an item the list doesn't register");
		List<ContentList.MenuSlot> many = new ArrayList<>();
		for (int i = 0; i < 300; i++) {
			many.add(new ContentList.MenuSlot("s" + i, 1, 1, "any", null));
		}
		assertEquals(List.of("screen gems:many: too many parts"), problems(5, new ContentList.Menu("gems:many", 256, 256, null, List.of(0, 0),
			many, null, List.of(), false, List.of(), List.of())));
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
