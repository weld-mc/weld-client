# Changelog

Weld Client's versions. Each step of Weld that changes Weld Client bumps the patch version and gets a `vX.Y.Z` tag.

## 0.1.1

- Bundle format 2: each block's own breaking and sliding settings (hardness, blast resistance, friction, needs the
  right tool) are applied over its copy of `copy_of`. Before, the copy's settings made the client break blocks the
  server refused (ghost blocks).
- Reads every bundle format from 1 to 2, so the newest Weld Client works on every server for its Minecraft version.
- Remembers each server's latest bundle; when a server moves to a new one, the old one is deleted once nothing needs it.

## 0.1.0

- Weld Client v1: the handshake, content bundles (downloaded, checked, cached by hash), safe startup (a bundle that
  fails to start twice is set aside), the content pack below resource packs.
