# Changelog

Weld Client's versions. Each step of Weld that changes Weld Client bumps the patch version and gets a `vX.Y.Z` tag.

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
