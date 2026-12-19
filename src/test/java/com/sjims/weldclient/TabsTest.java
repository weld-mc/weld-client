package com.sjims.weldclient;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Creative tabs (Weld's client.md 8b, bug T1): a wrong tab refuses the whole bundle. */
class TabsTest {
	private static final Set<String> ITEMS = Set.of("gems:ruby", "gems:ruby_lamp");

	private static List<String> problems(int format, ContentList.Tab... tabs) {
		return ContentList.tabProblems(format, List.of(tabs), ITEMS, "minecraft:emerald"::equals);
	}

	@Test
	void aGoodTabHasNoProblems() {
		assertEquals(List.of(), problems(4, new ContentList.Tab("gems", "gems:ruby", "Gems", List.of("gems:ruby", "gems:ruby_lamp"))));
		assertEquals(List.of(), problems(4, new ContentList.Tab("gems", "minecraft:emerald", "Gems", List.of("gems:ruby"))), "a vanilla icon");
	}

	@Test
	void unknownItemsAndIconsAreRefused() {
		assertEquals(
			List.of("the creative tab of gems: gems:sapphire isn't an item the server registers", "the creative tab of gems: its icon minecraft:air2 isn't an item"),
			problems(4, new ContentList.Tab("gems", "minecraft:air2", "Gems", List.of("gems:ruby", "gems:sapphire"))));
	}

	@Test
	void badNamesEmptyTabsAndRepeatsAreRefused() {
		ContentList.Tab good = new ContentList.Tab("gems", "gems:ruby", "Gems", List.of("gems:ruby"));
		assertEquals(List.of("the creative tab of gems: listed twice"), problems(4, good, good));
		assertEquals(List.of("the creative tab of gems: its name is empty or longer than 64", "the creative tab of gems: it has no items"),
			problems(4, new ContentList.Tab("gems", "gems:ruby", " ", List.of())));
		assertEquals(List.of("the creative tab of Gems!: not a mod's name"), problems(4, new ContentList.Tab("Gems!", "gems:ruby", "Gems", List.of("gems:ruby"))));
		assertEquals(List.of("the creative tab of minecraft: not a mod's name"), problems(4, new ContentList.Tab("minecraft", "gems:ruby", "Gems", List.of("gems:ruby"))));
		assertEquals(List.of("a creative tab is incomplete"), problems(4, new ContentList.Tab("gems", null, "Gems", List.of())));
		assertEquals(List.of("creative tabs in a format 3 bundle"), problems(3, good));
	}
}
