# Changelog

Weld Client's versions. Each step of Weld that changes Weld Client bumps the patch version and gets a `vX.Y.Z` tag.

## 0.1.15

- Bundle format 17: the server's mods can add mobs with models and animations of their own, and their spawn eggs.
- Fixed: the pictures, sounds and names of a mod that adds no block, item or key weren't found.
- Extra slots to wear things in (bundle format 18): their screen, with a picture in each empty slot; a small button for it in the
  inventory, and a key of your choice (Controls, Inventory); a right-click puts something on; tooltips say what an item does when worn.
- Bundle format 19: mods' blocks can be of any of vanilla's kinds: stairs, slabs, walls, doors, fences, buttons, leaves, flowers.
- Bundle format 20: mods' blocks can have states and a shape of their own: a chair with cushions, a lamp post two blocks high, rails that join.
- Mods' own tools, armour (with its look when worn) and food with effects (bundle format 20).
- Things worn in an extra slot can let you glide; mods' mobs can be ridden, steered and flown; mods' items can be thrown (bundle format 20).
- An item can place a block that has another name, as seeds do (bundle format 20).
- Who sleeps on a mod's block lies with their head to its front.

## 0.1.14

- Bundle format 16: a mod's item can be a music disc, an armor trim material or a banner pattern item.

## 0.1.13

- Bundle format 15: the server's mods can add effects, with their picture and colour, and potions of them.

## 0.1.12

- Bundle format 14: the server's mods can add attributes, which items' tooltips name, and widen the range of vanilla's
  (more hearts than 512); items can change attributes of whoever wears or holds them.

## 0.1.11

- Bundle format 12: the server's mods can add sounds, and blocks can have their own.
- Bundle format 13: the server's mods can add particles.

## 0.1.10

- Bundle format 11: blocks can show items that are in them (a pedestal, a cutting board): standing or lying, still or
  turning, at the size and place the mod gives.

## 0.1.9

- Bundle format 10: a mod's screen can have grids of slots, which shift-clicks fill as one range, as a chest's; and
  the item of a block that keeps its items when broken can't go inside another one or a bundle, as a shulker box.

## 0.1.8

- Bundle format 9: a modded block that keeps items or numbers can't be moved by pistons, as the server has it, so
  a piston against one no longer shows it moving for a moment.

## 0.1.7

- Bundle format 8: a modded block with a right-click hook (`on_used`) takes the click, as a crafting table does,
  so right-clicking it with a block in hand no longer plays that block's place sound while nothing is placed.
- Shift-clicking a mod screen's slot into the player's inventory treats all 36 slots as one range, as vanilla's
  chest and furnace: a backward route (the Ruby Polisher's output) fills the hotbar first, from the right.

## 0.1.6

- Bundle format 7: mods' client code (Weld step 8f), WebAssembly run in the game by Chicory 1.7.5 (bundled),
  compiled to JVM bytecode with no interpreter fallback.
- **Asks first**: before a server's mod code runs, a screen names the mods and their source links; yes is kept per
  server and per bundle, no isn't (the question comes back). Without a yes, the server's content isn't started.
- Checked when downloaded and at every start (the build's checks again, each function's signature, all or
  nothing, 256 MiB of memory in all); compiled code is cached in `code-cache/` and pruned with the bundles.
- Each mod's part runs on a thread of its own, fed the player's snapshot, its keys, screens, ticks and the
  server's messages (`weld:mod`, both ways). What it hands back is checked when it hands it. A watchdog on CPU
  time switches off a part that takes too long (50 ms a call, 200 ms a second, 2 s of wall-clock time); a part
  that crashes or misbehaves is switched off too, with a chat line and `weld:code_off` to the server.

## 0.1.5

- Bundle format 6: HUD elements and keys. Mods' HUD elements (bars, text, icons) are drawn through Fabric's HUD
  element registry from the server's `weld:hud` messages, read strictly. Mods' keys are registered at startup,
  each mod's in its own category in Controls, named from the bundle; held keys are sent to the server as they
  change (`weld:key`), and released when a respawn or a new dimension makes a new player.
- Key bindings are also kept in `config/weld-client/keys.json`, so joining a server with other content doesn't
  lose them. A mod key on one of vanilla's keys gets a warning in the log.
- Needs Fabric API's `fabric-rendering-v1`, `fabric-key-mapping-api-v1` and `fabric-lifecycle-events-v1` (all
  part of Fabric API).

## 0.1.4

- Bundle format 5: mod screens. A menu type per screen in the server's order (checked after loading, and refused
  when another mod added menu types first), drawn by one generic screen from the layout: the mod's background or
  a plain panel with slot squares, progress bars, buttons that send their press to the server. Slots take what
  the layout says, and shift-clicks follow the server's routes, so the client predicts what the server does.
- An access widener (`weld_client.classtweaker`) opens vanilla's `MenuType` constructor and `MenuScreens.register`.

## 0.1.3

- Bundle format 4: each mod's creative tab (its name, the item on it, its items in the server's order), registered
  through Fabric's creative tab module, which adds pages so tabs never collide. Needs Fabric API's
  `fabric-creative-tab-api-v1` (part of Fabric API).
- Tabs are checked when the bundle is read: every item one the bundle registers, the icon a real item.

## 0.1.2

- A modded item gets its `copy_of`'s components (stack size, food, tool, durability...): Weld Client replays the
  copy's component initializers for it. Before, every modded item was a plain 64-stack item on the client.
- Bundle format 3: the server's item settings (stack size, durability, food, fire resistance) are applied at join
  on top of the copy's, only for the Weld server the content came from; blocks get their own light per state.
  Everything new is checked when the bundle is read, against a list of components Weld Client takes.
- A server's component that fails to apply at join leaves with the mod and item named, and sets the bundle aside,
  instead of vanilla's generic packet error.
- JUnit tests (JUnit 5, tests only), including that Weld Client and Weld take the same components.

## 0.1.1

- Bundle format 2: each block's own breaking and sliding settings (hardness, blast resistance, friction, needs the
  right tool) are applied over its copy of `copy_of`. Before, the copy's settings made the client break blocks the
  server refused (ghost blocks).
- Reads every bundle format from 1 to 2, so the newest Weld Client works on every server for its Minecraft version.
- Remembers each server's latest bundle; when a server moves to a new one, the old one is deleted once nothing needs it.

## 0.1.0

- Weld Client v1: the handshake, content bundles (downloaded, checked, cached by hash), safe startup (a bundle that
  fails to start twice is set aside), the content pack below resource packs.
