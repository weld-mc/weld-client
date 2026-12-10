# Weld Client

The client side of [Weld](https://github.com/weld-mc/weld): a Fabric mod that lets Minecraft know the blocks
and items of a server built with Weld, so the server can send their real ids and players see the real thing.
In Weld's design it's "the companion" (`docs/design/phase2.md` §3, "Weld Client v1", in the Weld repo).

**Status: v1 in development** (Minecraft 26.3, Fabric). Tested against a woven SteelMC server.

![Weld Client v1 joined to a woven SteelMC server](docs/v1-joined-steelmc.jpg)

## How it works

1. **Joining a Weld server**, the server sends `weld:hello` (its content bundle's SHA-256) and a ping. Weld Client
   answers before the ping's pong: *Ready*, *Need* (send it), *Cached* (have it) or *Mismatch* (why it can't be used).
   A client without Weld Client answers only the ping, and the server tells it where to get Weld Client.
2. **The first time**, the server sends its **content bundle**: a zip with the content list (every modded block and
   item, in the server's order) and the mods' models, textures and names. Weld Client checks it, stores it and asks
   for a restart. Blocks can only be added while the game starts.
3. **At startup**, Weld Client checks the bundle and registers its blocks and items in the server's order, all or
   nothing, so both sides use the same ids. The bundle becomes an always-on resource pack; what a mod doesn't ship
   (models, item definitions, names) is generated from each entry's vanilla look-alike.
4. **Once the game has loaded**, the start counts as clean and the bundle becomes the active one. A start that
   doesn't finish twice (a crash, a hang) sets the bundle aside, so a broken bundle can never stop Minecraft from
   starting; a server offering it again is told why instead of sending it again.

A server is not trusted: a bundle may only hold `pack.mcmeta`, `weld/` and the mods' own `assets/` (never
`assets/minecraft/`), its entries may only copy vanilla blocks and items of kinds Weld Client knows, and it's
never unpacked (the game reads the zip).

Files, in `config/weld-client/`: `bundles/<sha256>.zip` (the most recently used kept), `state.json` (active,
pending, set aside) and `starting` (the start marker).

## Building and running

Needs Java 25 (Minecraft 26.x). Set `JAVA_HOME` to a Java 25 JDK, then:

```
./gradlew build                                                       # the mod jar in build/libs
./gradlew runClient                                                   # a development client
./gradlew runClient --args="--quickPlayMultiplayer localhost:25566"   # and join a server straight away
```

For a development client to join, the server needs `online_mode = false` and `encryption = false`.

## What the spike found (2026-12-10)

- Fabric API's `fabric-registry-sync-v0` is needed: vanilla's registries are locked before mods start. It numbers a
  new block's states itself; registering them again shifts them.
- Adding blocks while the game runs is refused ("This registry can't create intrusive holders"), so a server's
  content is installed before the game starts: by a launcher, or downloaded and then a restart.

## Licence

MIT or Apache-2.0, at your option.
