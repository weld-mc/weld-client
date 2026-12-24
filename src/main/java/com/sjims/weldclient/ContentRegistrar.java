package com.sjims.weldclient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.sjims.weldclient.mixin.BlockSoundAccessor;
import com.sjims.weldclient.mixin.PropertiesAccessor;
import com.sjims.weldclient.mixin.RangedAttributeAccessor;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.effect.InstantaneousMobEffect;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.PushReaction;

/**
 * Registers a bundle's blocks and items at startup, in the server's order, so they get the server's
 * ids. All or nothing: every check runs first (registries can't remove an entry, so a failure halfway
 * would leave wrong ids behind).
 */
final class ContentRegistrar {
	/** The kinds of block that can show items (ShownItems has a class for each). */
	static final Set<Class<? extends Block>> SHOWING = Set.of(Block.class, DropExperienceBlock.class, RedstoneLampBlock.class);

	/** Vanilla's counts in this game, measured before anything is registered. */
	record Counts(int blocks, int states, int items, int menus, int blockEntityTypes, int sounds, int particles, int attributes, int effects, int potions, int entityTypes) {
		static Counts now() {
			return new Counts(BuiltInRegistries.BLOCK.size(), Block.BLOCK_STATE_REGISTRY.size(), BuiltInRegistries.ITEM.size(),
				BuiltInRegistries.MENU.size(), BuiltInRegistries.BLOCK_ENTITY_TYPE.size(), BuiltInRegistries.SOUND_EVENT.size(), BuiltInRegistries.PARTICLE_TYPE.size(), BuiltInRegistries.ATTRIBUTE.size(),
				BuiltInRegistries.MOB_EFFECT.size(), BuiltInRegistries.POTION.size(), BuiltInRegistries.ENTITY_TYPE.size());
		}
	}

	private ContentRegistrar() {}

	/** Whether these entries can be registered in this game, with the server's ids. */
	static List<String> problems(ContentList content, Counts vanilla) {
		List<String> problems = new ArrayList<>();
		if (vanilla.blocks() != content.vanilla_blocks() || vanilla.states() != content.vanilla_states()
			|| vanilla.items() != content.vanilla_items()) {
			TreeSet<String> others = new TreeSet<>();
			BuiltInRegistries.BLOCK.keySet().forEach(id -> addIfModded(others, id));
			BuiltInRegistries.ITEM.keySet().forEach(id -> addIfModded(others, id));
			problems.add(others.isEmpty()
				? "the server's vanilla content differs from this game's, so the ids wouldn't match"
				: "another mod added blocks or items first (" + String.join(", ", others) + "), so the ids wouldn't match");
		}
		// Format 5: mod screens' menu types follow vanilla's, by number (bug M1).
		if (content.menus() != null && !content.menus().isEmpty() && vanilla.menus() != content.vanilla_menu_types()) {
			problems.add("the server counts " + content.vanilla_menu_types() + " vanilla screens, this game " + vanilla.menus()
				+ " (another mod added screens first?), so mod screens would open the wrong menu");
		}
		// Format 11: the same for the block entity type of the blocks that show items (bug F17).
		if (showsItems(content) && vanilla.blockEntityTypes() != content.vanilla_block_entity_types()) {
			problems.add("the server counts " + content.vanilla_block_entity_types() + " vanilla kinds of block entity, this game "
				+ vanilla.blockEntityTypes() + " (another mod added some first?), so blocks that show items would disconnect you");
		}
		// Format 12: and for sounds (bug G1).
		if (content.sounds() != null && vanilla.sounds() != content.vanilla_sound_events()) {
			problems.add("the server counts " + content.vanilla_sound_events() + " vanilla sounds, this game " + vanilla.sounds()
				+ " (another mod added some first?), so you would hear the wrong ones");
		}
		// Format 13: and for particles.
		if (content.particles() != null && vanilla.particles() != content.vanilla_particle_types()) {
			problems.add("the server counts " + content.vanilla_particle_types() + " vanilla particles, this game " + vanilla.particles()
				+ " (another mod added some first?), so particles would disconnect you");
		}
		// Format 14: and for attributes.
		if (content.attributes() != null && vanilla.attributes() != content.vanilla_attributes()) {
			problems.add("the server counts " + content.vanilla_attributes() + " vanilla attributes, this game " + vanilla.attributes()
				+ " (another mod added some first?), so items would show the wrong ones");
		}
		// Format 15: and for effects and potions.
		if (content.effects() != null && vanilla.effects() != content.vanilla_effects()) {
			problems.add("the server counts " + content.vanilla_effects() + " vanilla effects, this game " + vanilla.effects()
				+ " (another mod added some first?), so effects would disconnect you");
		}
		if (content.potions() != null && vanilla.potions() != content.vanilla_potions()) {
			problems.add("the server counts " + content.vanilla_potions() + " vanilla potions, this game " + vanilla.potions()
				+ " (another mod added some first?), so potions would be the wrong ones");
		}
		// Format 17: and for kinds of mobs.
		if (content.mobs() != null && vanilla.entityTypes() != content.vanilla_entity_types()) {
			problems.add("the server counts " + content.vanilla_entity_types() + " vanilla kinds of entity, this game " + vanilla.entityTypes()
				+ " (another mod added some first?), so mobs would be the wrong ones");
		}
		for (ContentList.Entry e : content.blocks()) {
			Block source = BuiltInRegistries.BLOCK.getValue(Identifier.parse(e.copy_of()));
			String why = BlockCopies.problem(source);
			if (why == null && e.own() == null && shows(e.block()) && !SHOWING.contains(source.getClass())) {
				why = "a " + source.getClass().getSimpleName() + " can't show items";
			}
			if (why != null) {
				problems.add(e.id() + " copies " + e.copy_of() + ": " + why);
			}
		}
		return problems;
	}

	/** Whether a block shows items, so the game needs {@code weld:block}. */
	private static boolean showsItems(ContentList content) {
		return content.blocks().stream().anyMatch(e -> shows(e.block()));
	}

	private static boolean shows(ContentList.BlockSettings own) {
		return own != null && own.shows() != null && !own.shows().isEmpty();
	}

	private static void addIfModded(TreeSet<String> namespaces, Identifier id) {
		if (!id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
			namespaces.add(id.getNamespace());
		}
	}

	/** The language key of a mod's attribute, as the server writes it. */
	static String attributeText(Identifier id) {
		return "attribute.name." + id.getNamespace() + "." + id.getPath().replace('/', '.');
	}

	/** A mod's effect: what it does runs on the server; this game shows it, and its changes in potions' tooltips. */
	private static MobEffect effect(ContentList.EffectKind e) {
		MobEffectCategory category = switch (e.kind()) {
			case "beneficial" -> MobEffectCategory.BENEFICIAL;
			case "harmful" -> MobEffectCategory.HARMFUL;
			default -> MobEffectCategory.NEUTRAL;
		};
		MobEffect effect = e.instant() ? new InstantaneousMobEffect(category, e.color()) : new ModEffect(category, e.color());
		for (ContentList.EffectChange c : e.changes()) {
			AttributeModifier.Operation how = AttributeModifier.Operation.values()[ContentList.HOWS.indexOf(c.how())];
			effect.addAttributeModifier(holder(BuiltInRegistries.ATTRIBUTE, c.attribute()), Identifier.parse(c.id()), c.amount(), how);
		}
		return effect;
	}

	/** Vanilla's, whose constructor only its own kinds can call. */
	private static final class ModEffect extends MobEffect {
		ModEffect(MobEffectCategory category, int color) {
			super(category, color);
		}
	}

	private static <T> Holder<T> holder(Registry<T> registry, String name) {
		return registry.wrapAsHolder(registry.getValue(Identifier.parse(name)));
	}

	/** Registers every entry, in order. Call only after {@link #problems} found none. */
	static void register(ContentList content) {
		// Format 12: sounds first, as blocks are made with theirs.
		if (content.sounds() != null) {
			for (ContentList.Sound s : content.sounds()) {
				Registry.register(BuiltInRegistries.SOUND_EVENT, s.identifier(), new SoundEvent(s.identifier(), Optional.ofNullable(s.range())));
			}
		}
		if (content.particles() != null) {
			WeldParticles.register(content.particles());
		}
		if (content.attributes() != null) {
			for (ContentList.AttributeKind a : content.attributes()) {
				Registry.register(BuiltInRegistries.ATTRIBUTE, a.identifier(),
					new RangedAttribute(attributeText(a.identifier()), a.start(), a.min(), a.max()));
			}
		}
		// The game works a value out again from the server's changes, so it must stop where the server does.
		if (content.attribute_ranges() != null) {
			for (ContentList.AttributeRange r : content.attribute_ranges()) {
				RangedAttributeAccessor own = (RangedAttributeAccessor) BuiltInRegistries.ATTRIBUTE.getValue(Identifier.parse(r.id()));
				own.weld$setMinValue(r.min());
				own.weld$setMaxValue(r.max());
			}
		}
		// Format 15: after the attributes they change, and before the items that may give them.
		if (content.effects() != null) {
			for (ContentList.EffectKind e : content.effects()) {
				Registry.register(BuiltInRegistries.MOB_EFFECT, e.identifier(), effect(e));
			}
		}
		if (content.potions() != null) {
			for (ContentList.PotionKind p : content.potions()) {
				MobEffectInstance[] gives = p.effects().stream()
					.map(g -> new MobEffectInstance(holder(BuiltInRegistries.MOB_EFFECT, g.effect()), g.ticks(), g.level() - 1))
					.toArray(MobEffectInstance[]::new);
				Registry.register(BuiltInRegistries.POTION, p.identifier(), new Potion(p.name(), gives));
			}
		}
		// Format 17: after the attributes they start with, and before the items, as their eggs name them.
		if (content.mobs() != null) {
			WeldMobs.register(content.mobs());
		}
		if (content.vanilla_kept() != null) {
			content.vanilla_kept().forEach(id -> UsedBlocks.keep(BuiltInRegistries.BLOCK.getValue(Identifier.parse(id))));
		}
		// Blocks whose item holds what was in them: their items come later in the list.
		Set<Block> holding = new HashSet<>();
		for (ContentList.Entry e : content.entries()) {
			Identifier id = e.identifier();
			switch (e.kind()) {
				case "block" -> {
					Block source = BuiltInRegistries.BLOCK.getValue(Identifier.parse(e.copy_of()));
					ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, id);
					// The source's settings, then the block's own as the server has them (breaking, sliding);
					// a format 1 bundle has none, so the copy's stay.
					BlockBehaviour.Properties properties = BlockBehaviour.Properties.ofFullCopy(source).setId(key);
					ContentList.BlockSettings own = e.block();
					if (own != null) {
						properties.strength(own.destroy_time(), own.explosion_resistance()).friction(own.friction());
						((PropertiesAccessor) properties).weld$setRequiresCorrectToolForDrops(own.requires_tool());
						// Format 9: the client works out piston moves itself, so it must know what won't move.
						if (own.immovable()) {
							properties.pushReaction(PushReaction.IMMOVEABLE);
						}
						if (own.sounds() != null) {
							properties.sound(soundType(own.sounds()));
						}
					}
					// Format 3: its own light, else the copy's (copied above, per state).
					ContentList.Light light = e.light();
					if (e.own() != null) {
						// The copy's colour and light may ask for a state it has and this block doesn't (wheat's age).
						int glow = source.defaultBlockState().getLightEmission();
						properties.mapColor(source.defaultMapColor()).lightLevel(state -> glow);
					}
					if (light != null) {
						properties.lightLevel(state -> Settings.light(light, name -> valueName(state, name)));
					}
					// Format 20: states and a shape of its own.
					Block block = e.own() != null ? OwnBlock.make(e.own(), properties, shows(own)) : shows(own) ? ShownItems.block(source.getClass(), properties) : BlockCopies.make(source, properties, id);
					if (shows(own)) {
						ShownItems.add(block, own.shows());
					}
					BlockCopies.remember(block, source);
					if (own != null && own.sounds() != null) {
						((BlockSoundAccessor) block).weld$setSoundType(soundType(own.sounds()));
					}
					// Format 8: a block with a mod's right-click hook takes the click (UsedBlocks).
					if (own != null && own.used()) {
						UsedBlocks.add(block);
					}
					if (own != null && own.holds_items()) {
						holding.add(block);
					}
					// Fabric's registry module numbers the new block's states after the ones before it.
					Registry.register(BuiltInRegistries.BLOCK, key, block);
				}
				case "block_item" -> {
					Block block = BuiltInRegistries.BLOCK.getValue(id);
					ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id);
					Item.Properties properties = new Item.Properties().setId(key).useBlockDescriptionPrefix();
					BlockItem item = holding.contains(block) ? new HoldingBlockItem(block, properties) : BlockCopies.item(BlockCopies.made().get(block), block, properties);
					Registry.register(BuiltInRegistries.ITEM, key, item);
					item.registerBlocks(Item.BY_BLOCK, item);
					copyComponents(key, item, e);
				}
				case "item" -> {
					ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id);
					Item.Properties properties = new Item.Properties().setId(key);
					// Seeds and the like: named after itself, not after its block.
					Block placed = e.places() == null ? null : BuiltInRegistries.BLOCK.getValue(Identifier.parse(e.places()));
					Item item = e.holds_items() ? new HoldingItem(properties) : placed == null ? new Item(properties) : new BlockItem(placed, properties.useItemDescriptionPrefix());
					Registry.register(BuiltInRegistries.ITEM, key, item);
					if (e.thrown()) {
						ThrownItems.add(item);
					}
					if (item instanceof BlockItem planted) {
						planted.registerBlocks(Item.BY_BLOCK, item);
					}
					copyComponents(key, item, e);
				}
				case "spawn_egg" -> {
					ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id);
					EntityType<?> mob = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(e.mob()));
					Item item = new SpawnEggItem(new Item.Properties().setId(key));
					Registry.register(BuiltInRegistries.ITEM, key, item);
					copyComponents(key, item, e);
					// After the copy's, which names the copy's own mob.
					BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.add(key,
						(builder, provider, k) -> builder.set(DataComponents.ENTITY_DATA, TypedEntityData.of(mob, new CompoundTag())));
				}
				default -> throw new IllegalStateException("unknown kind " + e.kind());
			}
		}
		ShownItems.registerType();
		if (ShownItems.type() != null) {
			BlockEntityRenderers.register(ShownItems.type(), ShownItemsRenderer::new);
		}
		// Format 4: each mod's creative tab. Fabric's tab module adds pages, so they never take a vanilla
		// tab's place (bug T3).
		if (content.tabs() != null) {
			for (ContentList.Tab t : content.tabs()) {
				List<Item> items = t.items().stream().map(i -> BuiltInRegistries.ITEM.getValue(Identifier.parse(i))).toList();
				Item icon = BuiltInRegistries.ITEM.getValue(Identifier.parse(t.icon()));
				CreativeModeTab tab = FabricCreativeModeTab.builder()
					.title(Component.literal(t.name()))
					.icon(() -> new ItemStack(icon))
					.displayItems((parameters, output) -> items.forEach(output::accept))
					.build();
				Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, ResourceKey.create(Registries.CREATIVE_MODE_TAB, t.key()), tab);
			}
		}
		// Format 5: a menu type per mod screen, in the server's order, each drawn by WeldScreen.
		if (content.menus() != null) {
			for (ContentList.Menu m : content.menus()) {
				registerMenu(m);
			}
		}
	}

	/** A block's own sounds; {@link ContentList#problems} checked their names. */
	private static SoundType soundType(ContentList.BlockSounds s) {
		return new SoundType(s.volume(), s.pitch(), sound(s.broken()), sound(s.step()), sound(s.place()), sound(s.hit()), sound(s.fall()));
	}

	private static SoundEvent sound(String name) {
		return BuiltInRegistries.SOUND_EVENT.getValue(Identifier.parse(name));
	}

	private static void registerMenu(ContentList.Menu layout) {
		@SuppressWarnings("unchecked")
		MenuType<WeldMenu>[] type = new MenuType[1];
		type[0] = new MenuType<>((id, inventory) -> new WeldMenu(type[0], id, inventory, layout), FeatureFlags.VANILLA_SET);
		Registry.register(BuiltInRegistries.MENU, layout.identifier(), type[0]);
		MenuScreens.register(type[0], WeldScreen::new);
	}

	/** The copy's components, when the copy is an item (a block's copy may be a block without one). */
	private static void copyComponents(ResourceKey<Item> key, Item item, ContentList.Entry e) {
		Identifier source = Identifier.parse(e.copy_of());
		if (BuiltInRegistries.ITEM.containsKey(source)) {
			ComponentCopy.copy(key, item, ResourceKey.create(Registries.ITEM, source), e.components());
		}
	}

	/** A state's value of the property named {@code name}, as text; null when it has no such property. */
	private static String valueName(BlockState state, String name) {
		for (Property<?> p : state.getProperties()) {
			if (p.getName().equals(name)) {
				return valueName(state, p);
			}
		}
		return null;
	}

	private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
		return property.getName(state.getValue(property));
	}

	/**
	 * After the game has loaded: whether every entry has the server's id (the n-th modded block is
	 * vanilla's count + n, its states follow on, and so on). A mod that registered after Weld Client
	 * doesn't change these; one that registered before it does.
	 *
	 * @return the first wrong id, or null when they all match
	 */
	static String idProblem(ContentList content) {
		int block = content.vanilla_blocks();
		int state = content.vanilla_states();
		for (ContentList.Entry e : content.blocks()) {
			Block b = BuiltInRegistries.BLOCK.getValue(e.identifier());
			if (BuiltInRegistries.BLOCK.getId(b) != block) {
				return e.id() + " has block id " + BuiltInRegistries.BLOCK.getId(b) + ", the server's is " + block;
			}
			for (BlockState s : b.getStateDefinition().getPossibleStates()) {
				if (Block.BLOCK_STATE_REGISTRY.getId(s) != state) {
					return s + " has state id " + Block.BLOCK_STATE_REGISTRY.getId(s) + ", the server's is " + state;
				}
				state++;
			}
			block++;
		}
		int item = content.vanilla_items();
		for (ContentList.Entry e : content.items()) {
			int actual = BuiltInRegistries.ITEM.getId(BuiltInRegistries.ITEM.getValue(e.identifier()));
			if (actual != item) {
				return e.id() + " has item id " + actual + ", the server's is " + item;
			}
			item++;
		}
		if (showsItems(content)) {
			int actual = BuiltInRegistries.BLOCK_ENTITY_TYPE.getId(ShownItems.type());
			if (actual != content.vanilla_block_entity_types()) {
				return ShownItems.TYPE_ID + " has block entity type id " + actual + ", the server's is " + content.vanilla_block_entity_types();
			}
		}
		if (content.sounds() != null) {
			int sound = content.vanilla_sound_events();
			for (ContentList.Sound s : content.sounds()) {
				int actual = BuiltInRegistries.SOUND_EVENT.getId(BuiltInRegistries.SOUND_EVENT.getValue(s.identifier()));
				if (actual != sound) {
					return s.id() + " has sound id " + actual + ", the server's is " + sound;
				}
				sound++;
			}
		}
		if (content.particles() != null) {
			int particle = content.vanilla_particle_types();
			for (ContentList.ParticleKind p : content.particles()) {
				int actual = BuiltInRegistries.PARTICLE_TYPE.getId(BuiltInRegistries.PARTICLE_TYPE.getValue(p.identifier()));
				if (actual != particle) {
					return p.id() + " has particle id " + actual + ", the server's is " + particle;
				}
				particle++;
			}
		}
		if (content.attributes() != null) {
			int attribute = content.vanilla_attributes();
			for (ContentList.AttributeKind a : content.attributes()) {
				int actual = BuiltInRegistries.ATTRIBUTE.getId(BuiltInRegistries.ATTRIBUTE.getValue(a.identifier()));
				if (actual != attribute) {
					return a.id() + " has attribute id " + actual + ", the server's is " + attribute;
				}
				attribute++;
			}
		}
		if (content.effects() != null) {
			int effect = content.vanilla_effects();
			for (ContentList.EffectKind e : content.effects()) {
				int actual = BuiltInRegistries.MOB_EFFECT.getId(BuiltInRegistries.MOB_EFFECT.getValue(e.identifier()));
				if (actual != effect) {
					return e.id() + " has effect id " + actual + ", the server's is " + effect;
				}
				effect++;
			}
		}
		if (content.potions() != null) {
			int potion = content.vanilla_potions();
			for (ContentList.PotionKind p : content.potions()) {
				int actual = BuiltInRegistries.POTION.getId(BuiltInRegistries.POTION.getValue(p.identifier()));
				if (actual != potion) {
					return p.id() + " has potion id " + actual + ", the server's is " + potion;
				}
				potion++;
			}
		}
		if (content.mobs() != null) {
			int type = content.vanilla_entity_types();
			for (ContentList.MobKind m : content.mobs()) {
				int actual = BuiltInRegistries.ENTITY_TYPE.getId(BuiltInRegistries.ENTITY_TYPE.getValue(m.identifier()));
				if (actual != type) {
					return m.id() + " has entity type id " + actual + ", the server's is " + type;
				}
				type++;
			}
		}
		if (content.menus() != null) {
			int menu = content.vanilla_menu_types();
			for (ContentList.Menu m : content.menus()) {
				int actual = BuiltInRegistries.MENU.getId(BuiltInRegistries.MENU.getValue(m.identifier()));
				if (actual != menu) {
					return m.id() + " has menu id " + actual + ", the server's is " + menu;
				}
				menu++;
			}
		}
		return null;
	}

	/** An item that holds an inventory (format 20), as a shulker box's. */
	private static final class HoldingItem extends Item {
		HoldingItem(Item.Properties properties) {
			super(properties);
		}

		@Override
		public boolean canFitInsideContainerItems() {
			return false;
		}
	}

	/** The item of a block that holds its items (format 10): as a shulker box's, it can't go inside another or a bundle. */
	private static final class HoldingBlockItem extends BlockItem {
		HoldingBlockItem(Block block, Item.Properties properties) {
			super(block, properties);
		}

		@Override
		public boolean canFitInsideContainerItems() {
			return false;
		}
	}
}
