package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * The content list in a bundle (`weld/content.json`): every modded block and item, in the server's
 * registration order, so registering them in this order gives the server's ids. Written by Weld's
 * `weld_api` (bundle.rs).
 */
public record ContentList(
	int bundle_format, String minecraft, int vanilla_blocks, int vanilla_states, int vanilla_items, List<Entry> entries,
	List<Tab> tabs) {

	/**
	 * The bundle formats this Weld Client reads: every one from {@code MIN_BUNDLE_FORMAT} to
	 * {@code BUNDLE_FORMAT}, so the newest Weld Client works on every server for its Minecraft versions.
	 * Formats only add fields (a missing one means the old way). {@code MIN_BUNDLE_FORMAT} rises only when
	 * this jar drops its oldest Minecraft version: to the oldest format a server for the oldest one left
	 * can send (docs/design/phase2.md, "Bundle formats").
	 */
	public static final int MIN_BUNDLE_FORMAT = 1;
	public static final int BUNDLE_FORMAT = 4;
	/** A tab's name longer than this is refused: a cap against a hostile list. */
	static final int MAX_TAB_NAME = 64;
	/** More entries than any real server needs: a cap against a hostile list. */
	static final int MAX_ENTRIES = 4096;

	/**
	 * A block's own settings, as the server has them (format 2): the client predicts breaking and sliding
	 * with these, so a copy of `copy_of`'s would break blocks the server refuses (ghost blocks).
	 */
	public record BlockSettings(float destroy_time, float explosion_resistance, float friction, boolean requires_tool) {
		boolean usable() {
			return Float.isFinite(destroy_time) && Float.isFinite(explosion_resistance) && Float.isFinite(friction);
		}
	}

	/**
	 * A block's own light (format 3): a level for every state, and rules [property, value, level] for the
	 * states where a property has a value; the last rule that matches wins ({@link Settings#light}).
	 */
	public record Light(int base, List<List<String>> when) {}

	/**
	 * A mod's creative tab (format 4): the item drawn on it, its name, and the mod's items in the server's
	 * registration order.
	 */
	public record Tab(String mod, String icon, String name, List<String> items) {
		/** The tab's key: {@code <mod>:tab}. */
		Identifier key() {
			return Identifier.fromNamespaceAndPath(mod, "tab");
		}
	}

	/**
	 * @param components format 3: an item's components beyond its copy's, by id, each in vanilla's network
	 *                   form as base64 ({@code null}: removed)
	 * @param light      format 3: a block's own light
	 */
	public record Entry(String kind, String id, String copy_of, String looks_like, String name, BlockSettings block,
		Map<String, String> components, Light light) {
		boolean isBlock() {
			return kind.equals("block");
		}

		boolean isItem() {
			return kind.equals("item") || kind.equals("block_item");
		}

		Identifier identifier() {
			return Identifier.parse(id);
		}
	}

	/** Parses a content list; checks nothing yet (see {@link #problems}). */
	static ContentList parse(String json) {
		ContentList list;
		try {
			list = new Gson().fromJson(json, ContentList.class);
		} catch (JsonParseException e) {
			throw new IllegalArgumentException("the content list isn't valid JSON: " + e.getMessage(), e);
		}
		if (list == null || list.entries() == null || list.minecraft() == null) {
			throw new IllegalArgumentException("the content list is incomplete");
		}
		return list;
	}

	/** This game's version, as servers name it. */
	static String gameVersion() {
		return SharedConstants.getCurrentVersion().name();
	}

	/**
	 * Everything wrong with this list for this game, before anything is registered (a server is not
	 * trusted): the format and game version, the names, and what the entries copy. Empty when it's usable.
	 */
	List<String> problems() {
		List<String> problems = new ArrayList<>();
		if (bundle_format > BUNDLE_FORMAT) {
			problems.add("its bundle format is " + bundle_format + ", this Weld Client reads up to " + BUNDLE_FORMAT + ": update Weld Client");
			return problems;
		}
		if (bundle_format < MIN_BUNDLE_FORMAT) {
			problems.add("its bundle format is " + bundle_format + ", older than this Weld Client reads (" + MIN_BUNDLE_FORMAT + "): the server needs a newer Weld");
			return problems;
		}
		if (!minecraft.equals(gameVersion())) {
			problems.add("it's for Minecraft " + minecraft + ", this game is " + gameVersion());
			return problems;
		}
		if (entries.size() > MAX_ENTRIES) {
			problems.add("it has " + entries.size() + " entries, more than " + MAX_ENTRIES);
			return problems;
		}
		Set<String> blocks = new HashSet<>();
		Set<String> items = new HashSet<>();
		for (Entry e : entries) {
			if (e == null || e.kind() == null || e.id() == null || e.copy_of() == null || e.looks_like() == null || e.name() == null) {
				problems.add("an entry is incomplete");
				continue;
			}
			Identifier id = Identifier.tryParse(e.id());
			if (id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
				problems.add(e.id() + ": not a mod's own name");
				continue;
			}
			Identifier copyOf = Identifier.tryParse(e.copy_of());
			Identifier looksLike = Identifier.tryParse(e.looks_like());
			switch (e.kind()) {
				case "block" -> {
					if (!blocks.add(e.id())) {
						problems.add(e.id() + ": listed twice");
					}
					if (!isVanilla(copyOf) || !BuiltInRegistries.BLOCK.containsKey(copyOf)) {
						problems.add(e.id() + ": copies " + e.copy_of() + ", which isn't a vanilla block");
					}
					if (!isVanilla(looksLike) || !BuiltInRegistries.BLOCK.containsKey(looksLike)) {
						problems.add(e.id() + ": looks like " + e.looks_like() + ", which isn't a vanilla block");
					}
					// Format 1 has none (the copy's settings are kept); from format 2 they're required.
					if (e.block() == null ? bundle_format >= 2 : !e.block().usable()) {
						problems.add(e.id() + ": its block settings are missing or not numbers");
					}
					if (e.light() != null && copyOf != null && BuiltInRegistries.BLOCK.containsKey(copyOf)) {
						lightProblems(e, BuiltInRegistries.BLOCK.getValue(copyOf).getStateDefinition().getProperties(), problems);
					}
					if (e.components() != null) {
						problems.add(e.id() + ": a block with item components");
					}
				}
				case "item", "block_item" -> {
					if (!items.add(e.id())) {
						problems.add(e.id() + ": listed twice");
					}
					if (e.kind().equals("block_item") && !blocks.contains(e.id())) {
						problems.add(e.id() + ": the item of a block that isn't listed before it");
					}
					if (!isVanilla(copyOf) || !BuiltInRegistries.ITEM.containsKey(copyOf)) {
						problems.add(e.id() + ": copies " + e.copy_of() + ", which isn't a vanilla item");
					}
					if (!isVanilla(looksLike) || !BuiltInRegistries.ITEM.containsKey(looksLike)) {
						problems.add(e.id() + ": looks like " + e.looks_like() + ", which isn't a vanilla item");
					}
					if (e.components() != null) {
						componentProblems(e, problems);
					}
					if (e.light() != null) {
						problems.add(e.id() + ": an item with light");
					}
				}
				default -> problems.add(e.id() + ": unknown kind " + e.kind());
			}
		}
		if (tabs != null) {
			problems.addAll(tabProblems(bundle_format, tabs, items, id -> {
				Identifier i = Identifier.tryParse(id);
				return isVanilla(i) && BuiltInRegistries.ITEM.containsKey(i);
			}));
		}
		return problems;
	}

	/**
	 * Creative tabs (format 4, bug T1): one per mod, named, each item one the list registers, the icon one
	 * of those or a vanilla item.
	 */
	static List<String> tabProblems(int format, List<Tab> tabs, Set<String> items, Predicate<String> vanillaItem) {
		List<String> problems = new ArrayList<>();
		if (format < 4) {
			problems.add("creative tabs in a format " + format + " bundle");
			return problems;
		}
		Set<String> mods = new HashSet<>();
		for (Tab t : tabs) {
			if (t == null || t.mod() == null || t.icon() == null || t.name() == null || t.items() == null) {
				problems.add("a creative tab is incomplete");
				continue;
			}
			String which = "the creative tab of " + t.mod();
			if (Identifier.tryParse(t.mod() + ":tab") == null || t.mod().equals(Identifier.DEFAULT_NAMESPACE)) {
				problems.add(which + ": not a mod's name");
				continue;
			}
			if (!mods.add(t.mod())) {
				problems.add(which + ": listed twice");
			}
			if (t.name().isBlank() || t.name().length() > MAX_TAB_NAME) {
				problems.add(which + ": its name is empty or longer than " + MAX_TAB_NAME);
			}
			if (t.items().isEmpty()) {
				problems.add(which + ": it has no items");
			}
			for (String item : t.items()) {
				if (!items.contains(item)) {
					problems.add(which + ": " + item + " isn't an item the server registers");
				}
			}
			if (!items.contains(t.icon()) && !vanillaItem.test(t.icon())) {
				problems.add(which + ": its icon " + t.icon() + " isn't an item");
			}
		}
		return problems;
	}

	/** An item's components (format 3): only those Weld Client takes, each a value it can read later. */
	private void componentProblems(Entry e, List<String> problems) {
		if (bundle_format < 3) {
			problems.add(e.id() + ": components in a format " + bundle_format + " bundle");
			return;
		}
		for (Map.Entry<String, String> c : e.components().entrySet()) {
			Identifier key = Identifier.tryParse(c.getKey());
			if (!Settings.ALLOWED_COMPONENTS.contains(c.getKey()) || key == null || !BuiltInRegistries.DATA_COMPONENT_TYPE.containsKey(key)) {
				problems.add(e.id() + ": changes component " + c.getKey() + ", which this Weld Client doesn't take");
				continue;
			}
			try {
				Settings.decode(c.getValue());
			} catch (IllegalArgumentException x) {
				problems.add(e.id() + ": component " + c.getKey() + " isn't base64");
			}
		}
	}

	/** A block's light (format 3): levels 0 to 15, and rules naming a property and value its copy has. */
	private void lightProblems(Entry e, java.util.Collection<Property<?>> properties, List<String> problems) {
		Light light = e.light();
		if (bundle_format < 3) {
			problems.add(e.id() + ": light in a format " + bundle_format + " bundle");
			return;
		}
		if (light.base() < 0 || light.base() > 15 || light.when() == null) {
			problems.add(e.id() + ": its light is not 0 to 15");
			return;
		}
		for (List<String> rule : light.when()) {
			if (rule == null || rule.size() != 3 || rule.contains(null) || Settings.level(rule.get(2)) < 0) {
				problems.add(e.id() + ": a light rule isn't [property, value, level 0 to 15]");
				continue;
			}
			Property<?> property = properties.stream().filter(p -> p.getName().equals(rule.get(0))).findFirst().orElse(null);
			if (property == null || property.getValue(rule.get(1)).isEmpty()) {
				problems.add(e.id() + ": its light depends on " + rule.get(0) + "=" + rule.get(1) + ", which " + e.copy_of() + " doesn't have");
			}
		}
	}

	private static boolean isVanilla(Identifier id) {
		return id != null && id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE);
	}

	List<Entry> blocks() {
		return entries.stream().filter(Entry::isBlock).toList();
	}

	List<Entry> items() {
		return entries.stream().filter(Entry::isItem).toList();
	}
}
