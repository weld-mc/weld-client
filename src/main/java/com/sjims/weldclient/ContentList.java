package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * The content list in a bundle (`weld/content.json`): every modded block and item, in the server's
 * registration order, so registering them in this order gives the server's ids. Written by Weld's
 * `weld_api` (bundle.rs).
 */
public record ContentList(
	int bundle_format, String minecraft, int vanilla_blocks, int vanilla_states, int vanilla_items, List<Entry> entries,
	List<Tab> tabs, int vanilla_menu_types, List<Menu> menus, List<Hud> hud, List<Key> keys, List<Code> code,
	int vanilla_block_entity_types, int vanilla_sound_events, List<Sound> sounds,
	int vanilla_particle_types, List<ParticleKind> particles,
	int vanilla_attributes, List<AttributeKind> attributes, List<AttributeRange> attribute_ranges,
	int vanilla_effects, List<EffectKind> effects, int vanilla_potions, List<PotionKind> potions,
	int vanilla_entity_types, List<MobKind> mobs, Worn worn, List<String> vanilla_kept) {

	/**
	 * The bundle formats this Weld Client reads: every one from {@code MIN_BUNDLE_FORMAT} to
	 * {@code BUNDLE_FORMAT}, so the newest Weld Client works on every server for its Minecraft versions.
	 * Formats only add fields (a missing one means the old way). {@code MIN_BUNDLE_FORMAT} rises only when
	 * this jar drops its oldest Minecraft version: to the oldest format a server for the oldest one left
	 * can send (docs/design/phase2.md, "Bundle formats").
	 */
	public static final int MIN_BUNDLE_FORMAT = 1;
	public static final int BUNDLE_FORMAT = 20;
	/** A tab's name longer than this is refused: a cap against a hostile list. */
	static final int MAX_TAB_NAME = 64;
	/** More entries than any real server needs: a cap against a hostile list. */
	static final int MAX_ENTRIES = 4096;

	/**
	 * A block's own settings, as the server has them (format 2): the client predicts breaking and sliding
	 * with these, so a copy of `copy_of`'s would break blocks the server refuses (ghost blocks). {@code used}
	 * (format 8; absent: false): it has a mod's right-click hook, so the client takes the click as on a crafting
	 * table instead of predicting the held block's placement. {@code immovable} (format 9; absent: false): it keeps
	 * items or numbers, so pistons can't move it. {@code holds_items} (format 10; absent: false): its item holds what was
	 * in it, as a shulker box, so it can't go inside another such block or a bundle. {@code shows} (format 11; absent:
	 * nothing): the items it shows, in the order the server sends them. {@code sounds} (format 12; absent: the copy's).
	 */
	public record BlockSettings(float destroy_time, float explosion_resistance, float friction, boolean requires_tool, boolean used,
		boolean immovable, boolean holds_items, List<Shown> shows, BlockSounds sounds) {
		boolean usable() {
			return Float.isFinite(destroy_time) && Float.isFinite(explosion_resistance) && Float.isFinite(friction)
				&& (shows == null || shows.size() <= MAX_SHOWN && shows.stream().allMatch(s -> s != null && s.usable()));
		}
	}

	/** A mod's sound (format 12), played by number after vanilla's; {@code range} in blocks when it's fixed. */
	public record Sound(String id, Float range) {
		Identifier identifier() {
			return Identifier.parse(id);
		}
	}

	/** A block's sounds (format 12), by name: vanilla's or one of {@code sounds}. */
	public record BlockSounds(@SerializedName("break") String broken, String step, String place, String hit, String fall, float volume, float pitch) {
		List<String> all() {
			return java.util.Arrays.asList(broken, step, place, hit, fall);
		}
	}

	/**
	 * A mod's particle (format 13), sent by number after vanilla's. {@code size} in blocks, {@code lasts} in ticks,
	 * {@code gravity} as the game has it (below 0 it rises), {@code tint} 0xRRGGBB.
	 */
	public record ParticleKind(String id, float size, int lasts, float gravity, boolean glows, boolean fades, int tint,
		boolean collides, boolean always_shown) {
		Identifier identifier() {
			return Identifier.parse(id);
		}
	}

	/** A mod's attribute (format 14), by number after vanilla's: this game needs it for items' tooltips. */
	public record AttributeKind(String id, @SerializedName("default") double start, double min, double max) {
		Identifier identifier() {
			return Identifier.parse(id);
		}

		boolean usable() {
			return Double.isFinite(start) && Double.isFinite(min) && Double.isFinite(max) && min <= start && start <= max;
		}
	}

	/** One of vanilla's attributes with another range (format 14). */
	public record AttributeRange(String id, double min, double max) {
		boolean usable() {
			return Double.isFinite(min) && Double.isFinite(max) && min <= max;
		}
	}

	/** How an effect changes an attribute (format 15): {@code amount} for each level, {@code how} as vanilla writes it. */
	public record EffectChange(String attribute, String id, String how, double amount) {
		boolean usable(Predicate<String> knownAttribute) {
			return attribute != null && knownAttribute.test(attribute) && id != null && Identifier.tryParse(id) != null
				&& HOWS.contains(how) && Double.isFinite(amount);
		}
	}

	/** Vanilla's names of the ways to change an attribute. */
	static final List<String> HOWS = List.of("add_value", "add_multiplied_base", "add_multiplied_total");
	static final List<String> EFFECT_KINDS = List.of("beneficial", "harmful", "neutral");

	/** A mod's effect (format 15), by number after vanilla's. {@code color} 0xRRGGBB; {@code instant}: it doesn't last. */
	public record EffectKind(String id, String kind, int color, boolean instant, List<EffectChange> changes) {
		Identifier identifier() {
			return Identifier.parse(id);
		}

		boolean usable(Predicate<String> knownAttribute) {
			return EFFECT_KINDS.contains(kind) && color >= 0 && color <= 0xFFFFFF && changes != null && changes.size() <= MAX_GIVEN
				&& changes.stream().allMatch(c -> c != null && c.usable(knownAttribute));
		}
	}

	/** What a potion gives: {@code ticks} -1 for good, {@code level} from 1. */
	public record Given(String effect, int ticks, int level) {
		boolean usable(Predicate<String> knownEffect) {
			return effect != null && knownEffect.test(effect) && (ticks == -1 || ticks > 0) && level >= 1 && level <= 256;
		}
	}

	/** A mod's potion (format 15), by number after vanilla's; {@code name} ends its text keys. */
	public record PotionKind(String id, String name, List<Given> effects) {
		Identifier identifier() {
			return Identifier.parse(id);
		}
	}

	/** What a mob starts with (format 17). */
	public record MobAttribute(String id, double value) {}

	/** One box of a part, in pixels from the part's pivot; {@code uv}: its place in the picture, unfolded as the game does. */
	public record MobBox(float[] from, float[] size, float[] uv, float inflate, boolean mirror) {
		boolean usable() {
			return numbers(from, 3) && numbers(size, 3) && size[0] >= 0 && size[1] >= 0 && size[2] >= 0 && numbers(uv, 2)
				&& Math.abs(inflate) <= MAX_PIXELS;
		}
	}

	/** One part: {@code at} from its parent's pivot (none: the model's), {@code turned} in radians. */
	public record MobPart(String name, String parent, float[] at, float[] turned, List<MobBox> boxes) {
		boolean usable() {
			return name != null && !name.isEmpty() && name.length() <= 80 && numbers(at, 3) && numbers(turned, 3) && boxes != null
				&& boxes.stream().allMatch(b -> b != null && b.usable());
		}
	}

	/** How a mob looks: its picture's size, and its parts, each after its parent. */
	public record MobModel(int texture_width, int texture_height, List<MobPart> parts) {
		boolean usable() {
			if (texture_width < 1 || texture_width > MAX_PIXELS || texture_height < 1 || texture_height > MAX_PIXELS
				|| parts == null || parts.isEmpty() || parts.size() > MAX_PARTS) {
				return false;
			}
			Set<String> names = new HashSet<>();
			int boxes = 0;
			for (MobPart p : parts) {
				if (p == null || !p.usable() || (p.parent() != null && !names.contains(p.parent())) || !names.add(p.name())) {
					return false;
				}
				boxes += p.boxes().size();
			}
			return boxes <= MAX_BOXES;
		}
	}

	private static boolean numbers(float[] list, int count) {
		if (list == null || list.length != count) {
			return false;
		}
		for (float n : list) {
			if (!(Math.abs(n) <= MAX_PIXELS)) {
				return false;
			}
		}
		return true;
	}

	/** A moment of a {@link MobMove}: its value coming there, and going from there if that's another; {@code smooth}: a curve to it. */
	public record MobKey(float at, float[] to, float[] then, boolean smooth) {
		boolean usable() {
			return at >= 0 && at <= MAX_SECONDS && numbers(to, 3) && (then == null || numbers(then, 3));
		}
	}

	/** What one part does in one way: "rotation" in degrees, "position" in pixels with up as up, or "scale". */
	public record MobMove(String part, String channel, List<MobKey> keys) {
		boolean usable(MobModel model) {
			if (part == null || !CHANNELS.contains(channel) || keys == null || keys.isEmpty() || keys.size() > MAX_KEYFRAMES
				|| model.parts().stream().noneMatch(p -> p.name().equals(part))) {
				return false;
			}
			float last = 0;
			for (MobKey k : keys) {
				if (k == null || !k.usable() || k.at() < last) {
					return false;
				}
				last = k.at();
			}
			return true;
		}
	}

	/**
	 * One of a mob's animations. By name: "idle" always, "walk" with its steps, "attack" and "death" when it does; any other one
	 * when the server says so. {@code holds}: it stays as it ends.
	 */
	public record MobAnimation(String name, float seconds, boolean loops, boolean holds, List<MobMove> moves) {
		boolean usable(MobModel model) {
			return name != null && name.length() <= 64 && seconds > 0 && seconds <= MAX_SECONDS && moves != null && moves.size() <= MAX_PARTS * 3
				&& moves.stream().allMatch(m -> m != null && m.usable(model));
		}
	}

	/**
	 * How a mob is ridden (format 20): {@code speed} times its own, or null when its riders only sit there; whether they fly it; its seats, each
	 * how high above its feet and how far before its middle.
	 */
	public record MobRide(Double speed, boolean flies, List<List<Float>> seats) {
		boolean usable() {
			return (speed == null || speed > 0 && speed <= 10) && seats != null && seats.size() <= 8
				&& seats.stream().allMatch(s -> s != null && s.size() == 2 && s.stream().allMatch(n -> n != null && Math.abs(n) <= MAX_MOB_SIZE));
		}
	}

	static final List<String> CHANNELS = List.of("rotation", "position", "scale");

	/**
	 * A mod's mob (format 17), by number after vanilla's entity types: {@code kind} "creature", "animal" or "monster", sizes in blocks.
	 * Without a {@code model} it's a box of its size. {@code used}: a click on it runs the mod's code on the server.
	 * {@code food}: the items an animal eats. {@code ride}: how it's ridden (format 20), or null.
	 */
	public record MobKind(String id, String kind, float width, float height, float eyes, boolean fire_immune, List<MobAttribute> attributes,
		MobModel model, List<MobAnimation> animations, boolean used, List<String> food, MobRide ride) {
		Identifier identifier() {
			return Identifier.parse(id);
		}

		boolean usable(Predicate<String> knownAttribute) {
			Set<Identifier> names = new HashSet<>();
			return MOB_KINDS.contains(kind) && size(width) && size(height) && eyes >= 0 && eyes <= MAX_MOB_SIZE
				&& (model == null || model.usable()) && animationsUsable() && foodUsable() && (ride == null || ride.usable()) && attributes != null && attributes.size() <= MAX_ATTRIBUTES
				&& attributes.stream().allMatch(a -> a != null && a.id() != null && knownAttribute.test(a.id()) && Double.isFinite(a.value())
					&& names.add(Identifier.parse(a.id())));
		}

		/** Messages name them by number, so there's a cap; without a model there's nothing to move. */
		private boolean animationsUsable() {
			return animations == null || (model != null && animations.size() <= MAX_ANIMATIONS && animations.stream().allMatch(a -> a != null && a.usable(model)));
		}

		private boolean foodUsable() {
			return food == null || (kind.equals("animal") && food.size() <= MAX_FOOD && food.stream().allMatch(f -> f != null && Identifier.tryParse(f) != null));
		}

		private static boolean size(float blocks) {
			return blocks > 0 && blocks <= MAX_MOB_SIZE;
		}
	}

	static final List<String> MOB_KINDS = List.of("creature", "animal", "monster");
	/** Caps against a hostile list, as the server's (mobs.rs). */
	static final int MAX_FOOD = 4096, MAX_MOBS = 4096, MAX_MOB_SIZE = 32, MAX_PARTS = 512, MAX_BOXES = 2048, MAX_PIXELS = 4096, MAX_ANIMATIONS = 128, MAX_KEYFRAMES = 8192, MAX_SECONDS = 600;

	/** The most effects and potions, and what one of them changes or gives. */
	static final int MAX_EFFECTS = 4096;
	static final int MAX_GIVEN = 64;

	/** The most attributes. */
	static final int MAX_ATTRIBUTES = 4096;

	/** The most particle kinds. */
	static final int MAX_PARTICLES = 4096;

	/** The most sounds: a cap against a hostile list. */
	static final int MAX_SOUNDS = 4096;

	/** The most items one block shows: a cap against a hostile list, the server's own. */
	static final int MAX_SHOWN = 32;

	/**
	 * One item a block shows (format 11): the point it rests on, from the block's lower north-west corner, in blocks; how
	 * big it is; lying down or standing; turning or still.
	 */
	public record Shown(float x, float y, float z, float size, boolean flat, boolean spins) {
		boolean usable() {
			return near(x) && near(y) && near(z) && size > 0 && size <= 4;
		}

		private static boolean near(float at) {
			return at >= -2 && at <= 3;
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
	 * A mod screen (format 5), as Weld's `reg.menu` describes it. Positions are where items are drawn, as in
	 * vanilla's menus (a slot's 18-pixel square starts one pixel up and left).
	 *
	 * @param background a texture drawn at the screen's corner, or null for a plain panel
	 * @param title      where the title is drawn
	 * @param player_inventory where the player's inventory's first item is drawn, or null for none
	 * @param fallback   shift-clicks between the inventory and the hotbar where no route says otherwise
	 * @param groups     grids of slots (format 10; absent: none), which routes name as one
	 * @param no_containers whether its slots refuse shulker boxes and the like (format 10; absent: false)
	 */
	public record Menu(String id, int width, int height, String background, List<Integer> title, List<MenuSlot> slots,
		List<Integer> player_inventory, List<Route> routes, boolean fallback, List<Progress> progress, List<Button> buttons,
		List<Group> groups, boolean no_containers) {
		public Menu {
			groups = groups == null ? List.of() : groups;
		}

		/** Slots the menu has: the screen's, then the inventory's 27 and the hotbar's 9 (bug M2). */
		int slotCount() {
			return slots.size() + (player_inventory == null ? 0 : 36);
		}

		Identifier identifier() {
			return Identifier.parse(id);
		}
	}

	/**
	 * The extra slots (format 18; null for none). Their screen is the menu {@code weld:worn}, whose slots are these, each {@code count}
	 * times, in this order.
	 */
	public record Worn(List<WornSlot> slots, List<WornItem> items) {}

	/**
	 * @param name "ring", or "example_gems:socket" for a mod's own
	 * @param icon the mod's texture for an empty one, or null for Weld Client's
	 * @param tag  items in it go in too
	 */
	public record WornSlot(String name, String display, String icon, int count, String tag) {}

	/**
	 * An item that goes in a slot, and what it does there.
	 *
	 * @param drawn format 20: where it's drawn on who wears it (absent: nowhere)
	 * @param wings format 20: the equipment asset it's drawn as, folded or spread as an elytra
	 */
	public record WornItem(String item, String slot, boolean only_one, boolean glides, List<WornModifier> modifiers, List<WornEffect> effects,
		List<Drawn> drawn, String wings) {}

	/**
	 * An item's model on a part of the body.
	 *
	 * @param part   "head", "torso", "right_arm", "left_arm", "right_leg" or "left_leg"
	 * @param x      from the part's joint, in blocks: to the player's right, {@code y} up, {@code z} forward
	 * @param turned degrees around its own x, y and z
	 */
	public record Drawn(String part, float x, float y, float z, float size, float[] turned) {
		boolean usable() {
			return part != null && turned != null && turned.length == 3 && Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z)
				&& Float.isFinite(size) && size > 0 && size <= 4 && Float.isFinite(turned[0]) && Float.isFinite(turned[1]) && Float.isFinite(turned[2]);
		}
	}

	/** @param how "add_value", "add_multiplied_base" or "add_multiplied_total" */
	public record WornModifier(String attribute, String how, double amount) {
		net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation operation() {
			for (var o : net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.values()) {
				if (o.getSerializedName().equals(how)) {
					return o;
				}
			}
			return null;
		}
	}

	/** @param level from 1, as players count */
	public record WornEffect(String effect, int level) {}

	/** @param accepts "any", "nothing", "item" or "tag" ({@code accepts_id} names which) */
	public record MenuSlot(String name, int x, int y, String accepts, String accepts_id) {}

	/** A grid: {@code count} slots from the one at {@code first}, filled by shift-clicks as one range. */
	public record Group(String name, int first, int count) {}

	/** Shift-click from a slot, a group (or "player") to the first of these that takes anything. */
	public record Route(String from, List<String> to, String fill) {}

	/** A bar filled by a data value from 0 to {@code max}, growing {@code towards} "right", "left", "up" or "down". */
	public record Progress(String name, int x, int y, int width, int height, String sprite, int max, String towards) {}

	/** A button; a press is sent by its place in the list. */
	public record Button(String name, int x, int y, int width, int height, String label) {}

	/**
	 * A HUD element (format 6): a bar or an icon drawn from a GUI sprite, or a line of text, placed from an
	 * anchor. The server's {@code weld:hud} payloads number them in this order.
	 */
	public record Hud(String id, String kind, String sprite, Integer max_chars, String anchor, int x, int y) {}

	/**
	 * A key (format 6), in the Controls screen under its mod's category. The server's {@code weld:key}
	 * payloads number them in this order.
	 *
	 * @param defaultKey vanilla's name for its default key ({@code key.keyboard.k})
	 * @param category   its mod's display name
	 */
	public record Key(String id, String name, @SerializedName("default") String defaultKey, String category) {}

	/** The nine anchors a HUD element is placed from. */
	static final Set<String> ANCHORS = Set.of("top_left", "top_center", "top_right", "center_left", "center",
		"center_right", "bottom_left", "bottom_center", "bottom_right");
	/** Caps against a hostile list, as the server's (hud.rs, keys.rs). */
	static final int MAX_HUD = 256, MAX_TEXT = 256, MAX_OFFSET = 4096, MAX_KEYS = 256, MAX_KEY_NAME = 64;

	/**
	 * A mod's client part (format 7, Weld design client.md 8f): its module is {@code weld/code/<mod>.wasm}; the
	 * name, version and source are shown when the player is asked to run it, and the hash keys their answer.
	 */
	public record Code(String mod, String name, String version, String source, String sha256, long size) {}

	/** At most this many client parts, this large each and in all (8f's budget). */
	static final int MAX_CODE = 64, MAX_CODE_TEXT = 256;
	static final long MAX_CODE_SIZE = 8L * 1024 * 1024, MAX_CODE_TOTAL = 32L * 1024 * 1024;

	/** "player": the whole inventory, in routes. */
	static final String PLAYER = "player";
	/** Caps against a hostile list, as the server's (menus.rs). */
	static final int MAX_MENU_SIZE = 256, MAX_BUTTONS = 64, MAX_MENU_PARTS = 256, MAX_LABEL = 64, MAX_MENUS = 256;

	/**
	 * @param components format 3: an item's components beyond its copy's, by id, each in vanilla's network
	 *                   form as base64 ({@code null}: removed)
	 * @param light      format 3: a block's own light
	 * @param mob        format 17: whom a "spawn_egg" makes, a mob of the list
	 * @param places     format 20: the block an "item" places that isn't named after it, one listed before it
	 * @param thrown     format 20: a right-click throws it, on the server
	 * @param holds_items format 20: an "item" that holds an inventory, so it can't go inside another such, a shulker box or a bundle
	 */
	public record Entry(String kind, String id, String copy_of, String looks_like, String name, BlockSettings block,
		Map<String, String> components, Light light, String mob, OwnBlock.Own own, String places, boolean thrown, boolean holds_items) {
		boolean isBlock() {
			return kind.equals("block");
		}

		boolean isItem() {
			return kind.equals("item") || kind.equals("block_item") || kind.equals("spawn_egg");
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
		// Before anything is registered, so only vanilla's are known.
		if (vanilla_kept != null) {
			for (String id : vanilla_kept) {
				Identifier key = id == null ? null : Identifier.tryParse(id);
				if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) {
					problems.add("it keeps something in \"" + id + "\", which is no block here");
				}
			}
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
					String wrong = e.own() == null ? null : bundle_format < 20 ? "states in a format " + bundle_format + " bundle" : e.own().problem();
					if (wrong != null) {
						problems.add(e.id() + ": " + wrong);
					} else if (e.light() != null && copyOf != null && BuiltInRegistries.BLOCK.containsKey(copyOf)) {
						lightProblems(e, e.own() != null ? e.own().states().stream().<Property<?>>map(OwnBlock.State::property).toList()
							: BuiltInRegistries.BLOCK.getValue(copyOf).getStateDefinition().getProperties(), problems);
					}
					if (e.components() != null) {
						problems.add(e.id() + ": a block with item components");
					}
				}
				case "item", "block_item", "spawn_egg" -> {
					if (!items.add(e.id())) {
						problems.add(e.id() + ": listed twice");
					}
					if (e.kind().equals("block_item") && !blocks.contains(e.id())) {
						problems.add(e.id() + ": the item of a block that isn't listed before it");
					}
					if (e.places() != null && !(e.kind().equals("item") && blocks.contains(e.places()))) {
						problems.add(e.id() + ": places a block that isn't listed before it");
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
					if (e.kind().equals("spawn_egg") && (mobs == null || mobs.stream().noneMatch(m -> m != null && m.id() != null && m.id().equals(e.mob())))) {
						problems.add(e.id() + ": the egg of a mob that isn't listed");
					}
				}
				default -> problems.add(e.id() + ": unknown kind " + e.kind());
			}
		}
		problems.addAll(soundProblems(name -> {
			Identifier id = Identifier.tryParse(name);
			return id != null && BuiltInRegistries.SOUND_EVENT.containsKey(id);
		}));
		problems.addAll(particleProblems());
		problems.addAll(attributeProblems(name -> {
			Identifier id = Identifier.tryParse(name);
			return id != null && BuiltInRegistries.ATTRIBUTE.getValue(id) instanceof RangedAttribute a ? a.getDefaultValue() : null;
		}));
		problems.addAll(effectProblems(name -> vanillaHas(BuiltInRegistries.ATTRIBUTE, name), name -> vanillaHas(BuiltInRegistries.MOB_EFFECT, name)));
		problems.addAll(mobProblems(name -> vanillaHas(BuiltInRegistries.ATTRIBUTE, name)));
		if (menus != null) {
			problems.addAll(menuProblems(bundle_format, menus, items));
		}
		if (worn != null) {
			problems.addAll(wornProblems(items));
		}
		if (hud != null) {
			problems.addAll(hudProblems(bundle_format, hud));
		}
		if (keys != null) {
			problems.addAll(keyProblems(bundle_format, keys, Keys::knownKey));
		}
		if (code != null) {
			problems.addAll(codeProblems(bundle_format, code));
		}
		if (tabs != null) {
			problems.addAll(tabProblems(bundle_format, tabs, items, id -> {
				Identifier i = Identifier.tryParse(id);
				return isVanilla(i) && BuiltInRegistries.ITEM.containsKey(i);
			}));
		}
		return problems;
	}

	/** Particles (format 13): each a mod's own name, once, with numbers the game can draw. */
	List<String> particleProblems() {
		List<String> problems = new ArrayList<>();
		if (particles == null) {
			return problems;
		}
		if (bundle_format < 13) {
			problems.add("particles in a format " + bundle_format + " bundle");
		}
		if (particles.size() > MAX_PARTICLES) {
			problems.add("it has " + particles.size() + " kinds of particle, more than " + MAX_PARTICLES);
			return problems;
		}
		Set<String> known = new HashSet<>();
		for (ParticleKind p : particles) {
			Identifier id = p == null || p.id() == null ? null : Identifier.tryParse(p.id());
			if (id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
				problems.add((p == null ? "a particle" : "particle " + p.id()) + ": not a mod's own name");
			} else if (!known.add(p.id())) {
				problems.add("particle " + p.id() + ": listed twice");
			} else if (!(p.size() > 0 && p.size() <= 16) || p.lasts() < 1 || p.lasts() > 12_000 || !(Math.abs(p.gravity()) <= 10)) {
				problems.add("particle " + p.id() + ": a size, time or gravity the game can't draw");
			}
		}
		return problems;
	}

	/** The extra slots (format 18): each once, as many as their screen has places, and items that are listed or vanilla's. */
	List<String> wornProblems(Set<String> items) {
		List<String> problems = new ArrayList<>();
		if (bundle_format < 18) {
			problems.add("extra slots in a format " + bundle_format + " bundle");
		}
		if (worn.slots() == null || worn.items() == null || worn.slots().isEmpty() || worn.items().size() > MAX_ENTRIES) {
			problems.add("its extra slots are incomplete");
			return problems;
		}
		int places = 0;
		Set<String> known = new HashSet<>();
		for (WornSlot s : worn.slots()) {
			if (s == null || s.name() == null || s.display() == null || s.tag() == null || Identifier.tryParse(s.tag()) == null
				|| s.icon() != null && Identifier.tryParse(s.icon()) == null || s.count() < 1 || s.count() > 27 || !known.add(s.name())
				|| Identifier.tryParse(s.name()) == null || s.display().length() > MAX_TAB_NAME) {
				problems.add("an extra slot is incomplete or listed twice");
				return problems;
			}
			places += s.count();
		}
		Menu screen = menus == null ? null : menus.stream().filter(m -> m != null && WornThings.MENU.equals(m.id())).findFirst().orElse(null);
		if (screen == null || screen.slots() == null || screen.slots().size() != places) {
			problems.add("the extra slots have no screen of their size");
		}
		for (WornItem i : worn.items()) {
			Identifier id = i == null || i.item() == null ? null : Identifier.tryParse(i.item());
			if (id == null || !known.contains(i.slot()) || i.modifiers() == null || i.effects() == null
				|| !(items.contains(i.item()) || isVanilla(id) && BuiltInRegistries.ITEM.containsKey(id))
				|| i.modifiers().stream().anyMatch(m -> m == null || m.attribute() == null || Identifier.tryParse(m.attribute()) == null
					|| m.operation() == null || !Double.isFinite(m.amount()))
				|| i.effects().stream().anyMatch(e -> e == null || e.effect() == null || Identifier.tryParse(e.effect()) == null
					|| e.level() < 1 || e.level() > 256)) {
				problems.add("something to wear" + (id == null ? "" : ", " + id + ",") + " is incomplete or isn't an item");
			}
		}
		return problems;
	}

	private static boolean vanillaHas(net.minecraft.core.Registry<?> registry, String name) {
		Identifier id = Identifier.tryParse(name);
		return id != null && registry.containsKey(id);
	}

	/** Attributes (format 14): each a mod's own name, once, with its start in its range; a changed range is one of vanilla's. */
	List<String> attributeProblems(Function<String, Double> vanilla) {
		List<String> problems = new ArrayList<>();
		if (attributes == null && attribute_ranges == null) {
			return problems;
		}
		if (bundle_format < 14) {
			problems.add("attributes in a format " + bundle_format + " bundle");
		}
		List<AttributeKind> made = attributes == null ? List.of() : attributes;
		List<AttributeRange> ranges = attribute_ranges == null ? List.of() : attribute_ranges;
		if (made.size() > MAX_ATTRIBUTES || ranges.size() > MAX_ATTRIBUTES) {
			problems.add("it has more than " + MAX_ATTRIBUTES + " attributes");
			return problems;
		}
		Set<String> known = new HashSet<>();
		for (AttributeKind a : made) {
			Identifier id = a == null || a.id() == null ? null : Identifier.tryParse(a.id());
			if (id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
				problems.add((a == null ? "an attribute" : "attribute " + a.id()) + ": not a mod's own name");
			} else if (!known.add(a.id())) {
				problems.add("attribute " + a.id() + ": listed twice");
			} else if (!a.usable()) {
				problems.add("attribute " + a.id() + ": a range or start that isn't one");
			}
		}
		for (AttributeRange r : ranges) {
			Double own = r == null || r.id() == null ? null : vanilla.apply(r.id());
			if (own == null || !r.usable() || own < r.min() || own > r.max()) {
				problems.add((r == null ? "an attribute's range" : "the range of " + r.id()) + ": not one this game can use");
			}
		}
		return problems;
	}

	/** Effects and potions (format 15): each a mod's own name, once; what they name is vanilla's or listed. */
	List<String> effectProblems(Predicate<String> vanillaAttribute, Predicate<String> vanillaEffect) {
		List<String> problems = new ArrayList<>();
		if (effects == null && potions == null) {
			return problems;
		}
		if (bundle_format < 15) {
			problems.add("effects in a format " + bundle_format + " bundle");
		}
		List<EffectKind> made = effects == null ? List.of() : effects;
		List<PotionKind> bottled = potions == null ? List.of() : potions;
		if (made.size() > MAX_EFFECTS || bottled.size() > MAX_EFFECTS) {
			problems.add("it has more than " + MAX_EFFECTS + " effects or potions");
			return problems;
		}
		Set<String> ownAttributes = new HashSet<>();
		if (attributes != null) {
			attributes.stream().filter(a -> a != null && a.id() != null).forEach(a -> ownAttributes.add(a.id()));
		}
		Predicate<String> knownAttribute = name -> ownAttributes.contains(name) || vanillaAttribute.test(name);
		Set<String> known = new HashSet<>();
		for (EffectKind e : made) {
			if (notOwn(e == null ? null : e.id())) {
				problems.add((e == null ? "an effect" : "effect " + e.id()) + ": not a mod's own name");
			} else if (!known.add(e.id())) {
				problems.add("effect " + e.id() + ": listed twice");
			} else if (!e.usable(knownAttribute)) {
				problems.add("effect " + e.id() + ": a kind, colour or change this game can't use");
			}
		}
		Set<String> names = new HashSet<>();
		for (PotionKind p : bottled) {
			if (notOwn(p == null ? null : p.id())) {
				problems.add((p == null ? "a potion" : "potion " + p.id()) + ": not a mod's own name");
			} else if (!names.add(p.id())) {
				problems.add("potion " + p.id() + ": listed twice");
			} else if (p.name() == null || p.name().isEmpty() || p.name().length() > 256 || p.effects() == null || p.effects().size() > MAX_GIVEN
				|| !p.effects().stream().allMatch(g -> g != null && g.usable(name -> known.contains(name) || vanillaEffect.test(name)))) {
				problems.add("potion " + p.id() + ": a name or effect this game can't use");
			}
		}
		return problems;
	}

	/** Mobs (format 17): each a mod's own name, once; their attributes are vanilla's or listed. */
	List<String> mobProblems(Predicate<String> vanillaAttribute) {
		List<String> problems = new ArrayList<>();
		if (mobs == null) {
			return problems;
		}
		if (bundle_format < 17) {
			problems.add("mobs in a format " + bundle_format + " bundle");
		}
		if (mobs.size() > MAX_MOBS) {
			problems.add("it has more than " + MAX_MOBS + " mobs");
			return problems;
		}
		Set<String> own = new HashSet<>();
		if (attributes != null) {
			attributes.stream().filter(a -> a != null && a.id() != null).forEach(a -> own.add(a.id()));
		}
		Set<String> names = new HashSet<>();
		for (MobKind m : mobs) {
			if (notOwn(m == null ? null : m.id())) {
				problems.add((m == null ? "a mob" : "mob " + m.id()) + ": not a mod's own name");
			} else if (!names.add(m.id())) {
				problems.add("mob " + m.id() + ": listed twice");
			} else if (!m.usable(name -> own.contains(name) || vanillaAttribute.test(name))) {
				problems.add("mob " + m.id() + ": a kind, size, attribute, model or animation this game can't use");
			}
		}
		return problems;
	}

	/** Whether this isn't the name of something a mod added. */
	private static boolean notOwn(String name) {
		Identifier id = name == null ? null : Identifier.tryParse(name);
		return id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE);
	}

	/** Sounds (format 12): each a mod's own name, once; a block's are vanilla's or among them. */
	List<String> soundProblems(Predicate<String> vanillaSound) {
		List<String> problems = new ArrayList<>();
		Set<String> known = new HashSet<>();
		if (sounds != null) {
			if (bundle_format < 12) {
				problems.add("sounds in a format " + bundle_format + " bundle");
			}
			if (sounds.size() > MAX_SOUNDS) {
				problems.add("it has " + sounds.size() + " sounds, more than " + MAX_SOUNDS);
				return problems;
			}
			for (Sound s : sounds) {
				Identifier id = s == null || s.id() == null ? null : Identifier.tryParse(s.id());
				if (id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
					problems.add((s == null ? "a sound" : "sound " + s.id()) + ": not a mod's own name");
				} else if (!known.add(s.id())) {
					problems.add("sound " + s.id() + ": listed twice");
				} else if (s.range() != null && !(s.range() > 0 && s.range() <= 512)) {
					problems.add("sound " + s.id() + ": its range is " + s.range());
				}
			}
		}
		for (Entry e : entries) {
			BlockSounds own = e == null || e.block() == null ? null : e.block().sounds();
			if (own == null) {
				continue;
			}
			if (!(Float.isFinite(own.volume()) && own.volume() >= 0 && Float.isFinite(own.pitch()) && own.pitch() >= 0)) {
				problems.add(e.id() + ": its sounds' volume or pitch isn't a number");
			}
			for (String name : own.all()) {
				if (name == null || !known.contains(name) && !vanillaSound.test(name)) {
					problems.add(e.id() + ": sounds like " + name + ", which isn't a sound");
				}
			}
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

	/** HUD elements (format 6, bugs H3, H4): each a known kind with what it needs, placed within the caps. */
	static List<String> hudProblems(int format, List<Hud> huds) {
		List<String> problems = new ArrayList<>();
		if (format < 6) {
			problems.add("HUD elements in a format " + format + " bundle");
			return problems;
		}
		if (huds.size() > MAX_HUD) {
			problems.add("it has " + huds.size() + " HUD elements, more than " + MAX_HUD);
			return problems;
		}
		Set<String> ids = new HashSet<>();
		for (Hud h : huds) {
			if (h == null || h.id() == null || h.kind() == null || h.anchor() == null) {
				problems.add("a HUD element is incomplete");
				continue;
			}
			String which = "HUD element " + h.id();
			Identifier id = Identifier.tryParse(h.id());
			if (id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
				problems.add(h.id() + ": not a mod's own name");
				continue;
			}
			if (!ids.add(h.id())) {
				problems.add(which + ": listed twice");
			}
			if (!ANCHORS.contains(h.anchor())) {
				problems.add(which + ": anchor \"" + h.anchor() + "\" isn't one this Weld Client knows");
			}
			if (Math.abs(h.x()) > MAX_OFFSET || Math.abs(h.y()) > MAX_OFFSET) {
				problems.add(which + ": placed more than " + MAX_OFFSET + " pixels from its anchor");
			}
			switch (h.kind()) {
				case "bar", "icon" -> {
					if (h.sprite() == null || Identifier.tryParse(h.sprite()) == null) {
						problems.add(which + ": its sprite isn't a sprite name");
					}
				}
				case "text" -> {
					if (h.max_chars() == null || h.max_chars() < 1 || h.max_chars() > MAX_TEXT) {
						problems.add(which + ": its length is not 1 to " + MAX_TEXT);
					}
				}
				default -> problems.add(which + ": kind \"" + h.kind() + "\" isn't one this Weld Client knows");
			}
		}
		return problems;
	}

	/**
	 * Client parts (format 7): one per mod, each with a name, a version, an https source or none, a SHA-256 and a size
	 * within the caps. (The module itself is checked when it's compiled, 8f-3.)
	 */
	static List<String> codeProblems(int format, List<Code> code) {
		List<String> problems = new ArrayList<>();
		if (format < 7) {
			problems.add("client code in a format " + format + " bundle");
			return problems;
		}
		if (code.size() > MAX_CODE) {
			problems.add("it has " + code.size() + " client parts, more than " + MAX_CODE);
			return problems;
		}
		Set<String> mods = new HashSet<>();
		long total = 0;
		for (Code c : code) {
			if (c == null || c.mod() == null || c.name() == null || c.version() == null || c.source() == null || c.sha256() == null) {
				problems.add("a client part is incomplete");
				continue;
			}
			String which = "client part of " + c.mod();
			if (!c.mod().matches("[a-z0-9_]{1,64}") || !mods.add(c.mod())) {
				problems.add(which + ": not a mod id, or listed twice");
			}
			if (c.name().isBlank() || c.name().length() > MAX_CODE_TEXT || c.version().length() > MAX_CODE_TEXT) {
				problems.add(which + ": its name is empty, or its name or version too long");
			}
			if (!c.source().isEmpty() && (!c.source().startsWith("https://") || c.source().length() > MAX_CODE_TEXT || c.source().chars().anyMatch(Character::isWhitespace))) {
				problems.add(which + ": its source isn't an https:// link");
			}
			if (!c.sha256().matches("[0-9a-f]{64}")) {
				problems.add(which + ": its hash isn't a SHA-256");
			}
			if (c.size() <= 0 || c.size() > MAX_CODE_SIZE) {
				problems.add(which + ": " + c.size() + " bytes, not 1 to " + MAX_CODE_SIZE);
			}
			total += Math.max(0, c.size());
		}
		if (total > MAX_CODE_TOTAL) {
			problems.add("its client parts add up to " + total + " bytes, more than " + MAX_CODE_TOTAL);
		}
		return problems;
	}

	/** Keys (format 6, bug K5): named, in a named category, each default a key vanilla knows. */
	static List<String> keyProblems(int format, List<Key> keys, Predicate<String> knownKey) {
		List<String> problems = new ArrayList<>();
		if (format < 6) {
			problems.add("keys in a format " + format + " bundle");
			return problems;
		}
		if (keys.size() > MAX_KEYS) {
			problems.add("it has " + keys.size() + " keys, more than " + MAX_KEYS);
			return problems;
		}
		Set<String> ids = new HashSet<>();
		for (Key k : keys) {
			if (k == null || k.id() == null || k.name() == null || k.defaultKey() == null || k.category() == null) {
				problems.add("a key is incomplete");
				continue;
			}
			Identifier id = Identifier.tryParse(k.id());
			if (id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
				problems.add(k.id() + ": not a mod's own name");
				continue;
			}
			String which = "key " + k.id();
			if (!ids.add(k.id())) {
				problems.add(which + ": listed twice");
			}
			if (k.name().isBlank() || k.name().length() > MAX_KEY_NAME || k.category().isBlank() || k.category().length() > MAX_KEY_NAME) {
				problems.add(which + ": its name or category is empty or longer than " + MAX_KEY_NAME);
			}
			if (!knownKey.test(k.defaultKey())) {
				problems.add(which + ": its default " + k.defaultKey() + " isn't a key this game knows");
			}
		}
		return problems;
	}

	/**
	 * Mod screens (format 5, bug M5): drawable (inside the screen, within the caps), each part named once,
	 * routes between parts that exist; what a slot accepts must be an item the list registers or a vanilla
	 * one, or a tag. The server checks the same before it starts; a server is not trusted.
	 */
	static List<String> menuProblems(int format, List<Menu> menus, Set<String> items) {
		List<String> problems = new ArrayList<>();
		if (format < 5) {
			problems.add("mod screens in a format " + format + " bundle");
			return problems;
		}
		if (menus.size() > MAX_MENUS) {
			problems.add("it has " + menus.size() + " mod screens, more than " + MAX_MENUS);
			return problems;
		}
		Set<String> ids = new HashSet<>();
		for (Menu m : menus) {
			if (m == null || m.id() == null || m.title() == null || m.title().size() != 2 || hasNull(m.title()) || m.slots() == null
				|| m.routes() == null || m.progress() == null || m.buttons() == null
				|| (m.player_inventory() != null && (m.player_inventory().size() != 2 || hasNull(m.player_inventory())))) {
				problems.add("a mod screen is incomplete");
				continue;
			}
			Identifier id = Identifier.tryParse(m.id());
			if (id == null || id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
				problems.add(m.id() + ": not a mod's own name");
				continue;
			}
			String which = "screen " + m.id();
			if (!ids.add(m.id())) {
				problems.add(which + ": listed twice");
			}
			if (m.width() < 1 || m.height() < 1 || m.width() > MAX_MENU_SIZE || m.height() > MAX_MENU_SIZE) {
				problems.add(which + ": its size is not 1 to " + MAX_MENU_SIZE);
				continue;
			}
			if (m.slots().size() + m.progress().size() + m.buttons().size() > MAX_MENU_PARTS || m.buttons().size() > MAX_BUTTONS) {
				problems.add(which + ": too many parts");
				continue;
			}
			if (m.background() != null && Identifier.tryParse(m.background()) == null) {
				problems.add(which + ": its background isn't a texture name");
			}
			Set<String> names = new HashSet<>();
			Set<String> slotNames = new HashSet<>();
			for (MenuSlot s : m.slots()) {
				if (s == null || s.name() == null || s.accepts() == null || !names.add(s.name()) || s.name().equals(PLAYER)) {
					problems.add(which + ": a slot is incomplete or its name is used twice");
					continue;
				}
				slotNames.add(s.name());
				if (!inside(m, s.x() - 1, s.y() - 1, 18, 18)) {
					problems.add(which + ": slot " + s.name() + " is outside the screen");
				}
				switch (s.accepts()) {
					case "any", "nothing" -> {}
					case "item" -> {
						Identifier item = s.accepts_id() == null ? null : Identifier.tryParse(s.accepts_id());
						if (item == null || !(items.contains(s.accepts_id())
							|| isVanilla(item) && BuiltInRegistries.ITEM.containsKey(item))) {
							problems.add(which + ": slot " + s.name() + " accepts " + s.accepts_id() + ", which isn't an item");
						}
					}
					case "tag" -> {
						if (s.accepts_id() == null || Identifier.tryParse(s.accepts_id()) == null) {
							problems.add(which + ": slot " + s.name() + " accepts a tag that isn't a name");
						}
					}
					default -> problems.add(which + ": slot " + s.name() + " accepts \"" + s.accepts() + "\", which this Weld Client doesn't know");
				}
			}
			if (format < 10 && !(m.groups().isEmpty() && !m.no_containers())) {
				problems.add(which + ": slot groups in a format " + format + " bundle");
			}
			// A group's slots are only reached through it: two routes can't share one.
			int free = 0;
			for (Group g : m.groups()) {
				if (g == null || g.name() == null || !names.add(g.name()) || g.name().equals(PLAYER)) {
					problems.add(which + ": a group is incomplete or its name is used twice");
					continue;
				}
				if (g.count() < 1 || g.first() < free || g.count() > m.slots().size() - g.first()) {
					problems.add(which + ": group " + g.name() + " isn't slots of its own");
					continue;
				}
				free = g.first() + g.count();
				for (MenuSlot s : m.slots().subList(g.first(), free)) {
					if (s != null) {
						slotNames.remove(s.name());
					}
				}
				slotNames.add(g.name());
			}
			if (m.player_inventory() != null && !inside(m, m.player_inventory().get(0) - 1, m.player_inventory().get(1) - 1, 162, 76)) {
				problems.add(which + ": the player's inventory is outside the screen");
			}
			for (Progress p : m.progress()) {
				if (p == null || p.name() == null || p.sprite() == null || p.towards() == null || !names.add(p.name())) {
					problems.add(which + ": a progress bar is incomplete or its name is used twice");
					continue;
				}
				if (!inside(m, p.x(), p.y(), p.width(), p.height()) || p.width() < 1 || p.height() < 1) {
					problems.add(which + ": progress " + p.name() + " is outside the screen");
				}
				if (Identifier.tryParse(p.sprite()) == null || p.max() < 1 || p.max() > Short.MAX_VALUE
					|| !List.of("right", "left", "up", "down").contains(p.towards())) {
					problems.add(which + ": progress " + p.name() + " has a bad sprite, max or direction");
				}
			}
			for (Button b : m.buttons()) {
				if (b == null || b.name() == null || !names.add(b.name())) {
					problems.add(which + ": a button is incomplete or its name is used twice");
					continue;
				}
				if (!inside(m, b.x(), b.y(), b.width(), b.height()) || b.width() < 1 || b.height() < 1) {
					problems.add(which + ": button " + b.name() + " is outside the screen");
				}
				if (b.label() != null && b.label().length() > MAX_LABEL) {
					problems.add(which + ": button " + b.name() + "'s label is longer than " + MAX_LABEL);
				}
			}
			Set<String> sources = new HashSet<>();
			for (Route r : m.routes()) {
				if (r == null || r.from() == null || r.to() == null || hasNull(r.to()) || r.to().isEmpty()
					|| !List.of("forward", "backward").contains(r.fill())) {
					problems.add(which + ": a shift-click route is incomplete");
					continue;
				}
				boolean playerOk = m.player_inventory() != null;
				for (String part : concat(r.from(), r.to())) {
					if (!(slotNames.contains(part) || part.equals(PLAYER) && playerOk)) {
						problems.add(which + ": shift-click: " + part + " is not a slot");
					}
				}
				if (r.to().contains(r.from())) {
					problems.add(which + ": shift-click: " + r.from() + " goes to itself");
				}
				if (!sources.add(r.from())) {
					problems.add(which + ": shift-click: two routes from " + r.from());
				}
			}
			if (m.fallback() && m.player_inventory() == null) {
				problems.add(which + ": a hotbar fallback without an inventory");
			}
		}
		return problems;
	}

	private static boolean hasNull(List<?> list) {
		return list.stream().anyMatch(java.util.Objects::isNull);
	}

	private static boolean inside(Menu m, int x, int y, int w, int h) {
		return x >= 0 && y >= 0 && x + w <= m.width() && y + h <= m.height();
	}

	private static List<String> concat(String first, List<String> rest) {
		List<String> all = new ArrayList<>(rest);
		all.add(first);
		return all;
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
