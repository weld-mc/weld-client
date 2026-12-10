# Weld Client

The client side of [Weld](https://github.com/Sjims05/weld): a Fabric mod that lets Minecraft know the blocks
and items of a server built with Weld, so the server can send their real ids and players see the real thing.
In Weld's design it's "the companion" (`docs/design/phase2.md` §3 in the Weld repo).

**Status: spike** (2026-12-10). It registers a server's modded blocks and items at startup from a content list,
in the server's order, so both sides give them the same ids. Tested against a woven SteelMC server
(Minecraft 26.3): blocks, block states (a lamp's lit and unlit) and items match and show correctly.

![The spike joined to a woven SteelMC server](docs/spike-joined-steelmc.jpg)

## How it works

1. The server writes its content list: `weld steel world content <file>` (every modded block and item in
   registration order, plus vanilla's counts).
2. The list goes to `config/weld-client/content.json` (later: the launcher puts it there, before the game starts).
3. At startup Weld Client checks vanilla's counts match the server's (same game version), then registers each
   block (with the same class as its `copy_of`, so it has the same block states) and item.

Models, textures and names come from the mods' assets. In the spike they're static files for the example mod
(`src/main/resources/assets/example_gems`), pointing at the look-alikes' models.

## What the spike found

- **Fabric API is needed, two modules of it:** without `fabric-registry-sync-v0`, vanilla's registries are
  already locked when mods start; without `fabric-resource-loader-v1`, a mod's assets aren't loaded.
- Fabric's registry module numbers a new block's states itself; registering them again shifts them.
- **Adding blocks while the game runs is refused** ("This registry can't create intrusive holders"): the
  registries are locked after startup. Doing it anyway would mean unlocking them and rebuilding models, atlases
  and state tables at runtime. So a server's content is installed **before the game starts** (by the launcher),
  or downloaded and then the game restarts.

## Building and running

Needs Java 25 (Minecraft 26.x). Set `JAVA_HOME` to a Java 25 JDK, then:

```
./gradlew build                       # the mod jar in build/libs
./gradlew runClient                   # a development client (put a content list in run/config/weld-client/)
./gradlew runClient --args="--quickPlayMultiplayer localhost:25566"   # and join a server straight away
./gradlew runClient -Pspike.lateRegister                             # the "add a block while running" test
```

For a development client to join, the server needs `online_mode = false` and `encryption = false`.

## Licence

MIT or Apache-2.0, at your option.
