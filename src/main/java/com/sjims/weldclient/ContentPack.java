package com.sjims.weldclient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackMetadataResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.RepositorySource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * The active bundle as an always-on resource pack (Weld design, phase2 §3, "Weld Client v1"). It serves
 * the bundle's own files and generates what a mod doesn't ship, from the look-alike's vanilla files:
 *
 * <ul>
 * <li>a blockstate: the look-alike's own file when its properties match the modded block's; otherwise
 * every state shows the look-alike's default state;</li>
 * <li>an item definition: the look-alike's;</li>
 * <li>names: from the content list, under the bundle's own names, key by key.</li>
 * </ul>
 *
 * The bundle is never unpacked: its files are read from the zip.
 */
final class ContentPack implements PackResources {
	static final String ID = "weld_client/content";
	/** Weld Client's own pictures and names, which are in its jar: Fabric's part that serves those isn't used. */
	private static final String OWN = "weld_client";

	private final PackLocationInfo location;
	private final ZipFile zip;
	private final ContentList content;
	/** Generated files, made on first use (blocks and vanilla's resources are ready by then). */
	private Map<String, byte[]> generated;

	private ContentPack(PackLocationInfo location, Path bundle, ContentList content) throws IOException {
		this.location = location;
		this.zip = new ZipFile(bundle.toFile());
		this.content = content;
	}

	/**
	 * The pack source added to the client's resource packs: one required pack, or none. It's fixed at the bottom,
	 * under every pack the player or server adds, as Fabric does with mods' assets: any resource pack can retexture
	 * modded content by shipping the same path. (Vanilla's pack isn't fixed, so this one lands just under it; they
	 * share no files, since a bundle can't hold {@code assets/minecraft/}.)
	 */
	static RepositorySource source() {
		return (Consumer<Pack> out) -> {
			WeldClient.Started started = WeldClient.started();
			if (started == null) {
				return;
			}
			PackLocationInfo location = new PackLocationInfo(
				ID, Component.literal("Weld Client: server content"), PackSource.BUILT_IN, Optional.empty());
			Pack.ResourcesSupplier resources = new Pack.ResourcesSupplier() {
				@Override
				public PackMetadataResources openMetadata(PackLocationInfo info) {
					return open(info);
				}

				@Override
				public Stream<PackResources> openResources(PackLocationInfo info, Pack.Metadata metadata) {
					return Stream.of(open(info));
				}

				private PackResources open(PackLocationInfo info) {
					try {
						return new ContentPack(info, started.bundle(), started.content());
					} catch (IOException e) {
						throw new IllegalStateException("Can't open the content bundle " + started.bundle(), e);
					}
				}
			};
			Pack.Metadata metadata = new Pack.Metadata(
				Component.literal("Blocks and items of a server built with Weld"), PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of());
			out.accept(new Pack(location, resources, metadata, new PackSelectionConfig(true, Pack.Position.BOTTOM, true)));
		};
	}

	@Override
	public IoSupplier<InputStream> getResource(PackType type, Identifier id) {
		if (type != PackType.CLIENT_RESOURCES) {
			return null;
		}
		String path = "assets/" + id.getNamespace() + "/" + id.getPath();
		if (id.getNamespace().equals(OWN) && WornThings.FILES.contains(id.getPath())) {
			return () -> ContentPack.class.getResourceAsStream("/" + path);
		}
		ZipEntry entry = zip.getEntry(path);
		if (id.getPath().equals("lang/en_us.json")) {
			byte[] merged = mergedNames(id.getNamespace(), entry);
			return merged == null ? null : () -> new ByteArrayInputStream(merged);
		}
		if (entry != null) {
			return IoSupplier.create(zip, entry);
		}
		byte[] made = generated().get(path);
		return made == null ? null : () -> new ByteArrayInputStream(made);
	}

	@Override
	public void listResources(PackType type, String namespace, String prefix, ResourceOutput out) {
		if (type != PackType.CLIENT_RESOURCES) {
			return;
		}
		String start = "assets/" + namespace + "/" + prefix + "/";
		Set<String> seen = new HashSet<>();
		Enumeration<? extends ZipEntry> entries = zip.entries();
		while (entries.hasMoreElements()) {
			ZipEntry e = entries.nextElement();
			if (!e.isDirectory() && e.getName().startsWith(start) && seen.add(e.getName())) {
				out.accept(idOf(e.getName()), getResource(type, idOf(e.getName())));
			}
		}
		if (namespace.equals(OWN)) {
			WornThings.FILES.stream().filter(f -> f.startsWith(prefix + "/")).map(f -> Identifier.fromNamespaceAndPath(OWN, f))
				.forEach(id -> out.accept(id, getResource(type, id)));
		}
		for (String path : generated().keySet()) {
			if (path.startsWith(start) && seen.add(path)) {
				out.accept(idOf(path), getResource(type, idOf(path)));
			}
		}
	}

	private static Identifier idOf(String path) {
		String rest = path.substring("assets/".length());
		int slash = rest.indexOf('/');
		return Identifier.fromNamespaceAndPath(rest.substring(0, slash), rest.substring(slash + 1));
	}

	@Override
	public Set<String> getNamespaces(PackType type) {
		Set<String> namespaces = new HashSet<>();
		if (type == PackType.CLIENT_RESOURCES) {
			namespaces.add(OWN);
			content.entries().forEach(e -> namespaces.add(e.identifier().getNamespace()));
			// A mod with only sounds, effects or mobs has just its files.
			zip.stream().map(ZipEntry::getName).filter(name -> name.startsWith("assets/") && name.indexOf('/', "assets/".length()) > 0)
				.forEach(name -> namespaces.add(idOf(name).getNamespace()));
			// A mod with only keys still names them (format 6).
			if (content.keys() != null) {
				content.keys().forEach(k -> namespaces.add(Identifier.parse(k.id()).getNamespace()));
			}
		}
		return namespaces;
	}

	@Override
	public PackLocationInfo location() {
		return location;
	}

	@Override
	public IoSupplier<InputStream> getRootResource(String... path) {
		return null;
	}

	@Override
	public <T> T getMetadataSection(MetadataSectionType<T> type) {
		return null;
	}

	@Override
	public void close() {
		try {
			zip.close();
		} catch (IOException e) {
			WeldClient.LOG.warn("Can't close the content bundle", e);
		}
	}

	/** The content list's names (blocks, items, keys), with the bundle's own `en_us.json` (if any) over them, key by key. */
	private byte[] mergedNames(String namespace, ZipEntry own) {
		Map<String, String> names = new TreeMap<>();
		for (ContentList.Entry e : content.entries()) {
			Identifier id = e.identifier();
			if (!id.getNamespace().equals(namespace)) {
				continue;
			}
			switch (e.kind()) {
				case "block" -> names.put("block." + namespace + "." + id.getPath(), e.name());
				case "item", "spawn_egg" -> names.put("item." + namespace + "." + id.getPath(), e.name());
				default -> {}
			}
		}
		// Keys (format 6): each key's name, and its mod's category's.
		if (content.keys() != null) {
			for (ContentList.Key k : content.keys()) {
				Identifier id = Identifier.parse(k.id());
				if (id.getNamespace().equals(namespace)) {
					names.put(Keys.translationKey(id), k.name());
					names.put(Keys.categoryKey(namespace), k.category());
				}
			}
		}
		if (namespace.equals(OWN) && content.worn() != null) {
			names.put(Keys.WORN_NAME, "Extra slots");
		}
		if (own != null) {
			try (InputStream in = zip.getInputStream(own)) {
				JsonObject theirs = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
				theirs.entrySet().forEach(kv -> names.put(kv.getKey(), kv.getValue().getAsString()));
			} catch (IOException | RuntimeException ex) {
				WeldClient.LOG.warn("Can't read {}; using the generated names", own.getName(), ex);
			}
		}
		return names.isEmpty() ? null : new Gson().toJson(names).getBytes(StandardCharsets.UTF_8);
	}

	private synchronized Map<String, byte[]> generated() {
		if (generated == null) {
			generated = new LinkedHashMap<>();
			for (ContentList.Entry e : content.entries()) {
				try {
					generate(e);
				} catch (IOException | RuntimeException ex) {
					WeldClient.LOG.warn("Can't fill in the look of {} from {}", e.id(), e.looks_like(), ex);
				}
			}
		}
		return generated;
	}

	private void generate(ContentList.Entry e) throws IOException {
		Identifier id = e.identifier();
		Identifier looksLike = Identifier.parse(e.looks_like());
		if (e.isBlock()) {
			JsonObject vanilla = vanillaJson("blockstates/" + looksLike.getPath() + ".json");
			if (vanilla == null) {
				return;
			}
			Block block = BuiltInRegistries.BLOCK.getValue(id);
			Block look = BuiltInRegistries.BLOCK.getValue(looksLike);
			JsonObject made = sameProperties(block, look) ? vanilla : defaultStateOnly(vanilla, look.defaultBlockState());
			put("assets/" + id.getNamespace() + "/blockstates/" + id.getPath() + ".json", made);
		} else {
			JsonObject vanilla = vanillaJson("items/" + looksLike.getPath() + ".json");
			if (vanilla != null) {
				put("assets/" + id.getNamespace() + "/items/" + id.getPath() + ".json", vanilla);
			}
		}
	}

	private void put(String path, JsonElement json) {
		generated.put(path, new Gson().toJson(json).getBytes(StandardCharsets.UTF_8));
	}

	private static JsonObject vanillaJson(String path) throws IOException {
		IoSupplier<InputStream> resource = Minecraft.getInstance().getVanillaPackResources().fullResources()
			.getResource(PackType.CLIENT_RESOURCES, Identifier.withDefaultNamespace(path));
		if (resource == null) {
			WeldClient.LOG.warn("Vanilla has no {}", path);
			return null;
		}
		try (InputStream in = resource.get()) {
			return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
		}
	}

	/** Same property names with the same values: the look-alike's blockstate file fits as it is. */
	static boolean sameProperties(Block a, Block b) {
		return propertyNames(a.getStateDefinition().getProperties()).equals(propertyNames(b.getStateDefinition().getProperties()));
	}

	private static Map<String, List<String>> propertyNames(Collection<Property<?>> properties) {
		Map<String, List<String>> out = new HashMap<>();
		for (Property<?> p : properties) {
			out.put(p.getName(), valueNames(p));
		}
		return out;
	}

	private static <T extends Comparable<T>> List<String> valueNames(Property<T> p) {
		return p.getPossibleValues().stream().map(p::getName).toList();
	}

	/** Every state shows the look-alike's default state: its variant, or its matching multipart parts. */
	static JsonObject defaultStateOnly(JsonObject vanilla, BlockState state) {
		Map<String, String> values = new HashMap<>();
		for (Property<?> p : state.getProperties()) {
			values.put(p.getName(), valueName(state, p));
		}
		JsonObject out = new JsonObject();
		if (vanilla.has("variants")) {
			for (Map.Entry<String, JsonElement> v : vanilla.getAsJsonObject("variants").entrySet()) {
				if (variantMatches(v.getKey(), values)) {
					JsonObject variants = new JsonObject();
					variants.add("", v.getValue());
					out.add("variants", variants);
					return out;
				}
			}
		}
		if (vanilla.has("multipart")) {
			JsonArray parts = new JsonArray();
			for (JsonElement part : vanilla.getAsJsonArray("multipart")) {
				JsonObject p = part.getAsJsonObject();
				if (!p.has("when") || whenMatches(p.get("when").getAsJsonObject(), values)) {
					JsonObject kept = new JsonObject();
					kept.add("apply", p.get("apply"));
					parts.add(kept);
				}
			}
			out.add("multipart", parts);
		}
		return out;
	}

	private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> p) {
		return p.getName(state.getValue(p));
	}

	static boolean variantMatches(String key, Map<String, String> values) {
		if (key.isEmpty()) {
			return true;
		}
		for (String pair : key.split(",")) {
			String[] kv = pair.split("=", 2);
			if (kv.length != 2 || !kv[1].equals(values.get(kv[0]))) {
				return false;
			}
		}
		return true;
	}

	static boolean whenMatches(JsonObject when, Map<String, String> values) {
		if (when.has("OR")) {
			for (JsonElement c : when.getAsJsonArray("OR")) {
				if (whenMatches(c.getAsJsonObject(), values)) return true;
			}
			return false;
		}
		if (when.has("AND")) {
			for (JsonElement c : when.getAsJsonArray("AND")) {
				if (!whenMatches(c.getAsJsonObject(), values)) return false;
			}
			return true;
		}
		for (Map.Entry<String, JsonElement> c : when.entrySet()) {
			String expected = c.getValue().getAsString();
			boolean negate = expected.startsWith("!");
			boolean any = List.of((negate ? expected.substring(1) : expected).split("\\|")).contains(values.get(c.getKey()));
			if (any == negate) {
				return false;
			}
		}
		return true;
	}
}
