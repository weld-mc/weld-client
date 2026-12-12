package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/**
 * The content list in a bundle (`weld/content.json`): every modded block and item, in the server's
 * registration order, so registering them in this order gives the server's ids. Written by Weld's
 * `weld_api` (bundle.rs).
 */
public record ContentList(
	int bundle_format, String minecraft, int vanilla_blocks, int vanilla_states, int vanilla_items, List<Entry> entries) {

	/**
	 * The bundle formats this Weld Client reads: every one from {@code MIN_BUNDLE_FORMAT} to
	 * {@code BUNDLE_FORMAT}, so the newest Weld Client works on every server for its Minecraft versions.
	 * Formats only add fields (a missing one means the old way). {@code MIN_BUNDLE_FORMAT} rises only when
	 * this jar drops its oldest Minecraft version: to the oldest format a server for the oldest one left
	 * can send (docs/design/phase2.md, "Bundle formats").
	 */
	public static final int MIN_BUNDLE_FORMAT = 1;
	public static final int BUNDLE_FORMAT = 2;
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

	public record Entry(String kind, String id, String copy_of, String looks_like, String name, BlockSettings block) {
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
				}
				default -> problems.add(e.id() + ": unknown kind " + e.kind());
			}
		}
		return problems;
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
