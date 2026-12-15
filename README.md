# AltLink

**AltLink** is a Minecraft Paper/Bukkit plugin that links two or more usernames into one shared identity. Linked accounts share the same player data, and only one of them can be online at a time.

## Features

- **Shared player data** — inventory, armor and tool durability, enchantments, NBT, XP, health, hunger, gamemode and location.
- **Durability & item metadata are preserved** — items are stored as full serialized `ItemStack`s, not `MATERIAL:amount`, so tools and armor no longer reset on rejoin.
- **Tamed pets & horses sync** — wolves, cats, parrots, horses, llamas and other tamed entities owned by any linked account are handed to the account that is currently online. Unloaded chunks are handled when they load.
- **One-account-at-a-time enforcement** — a second account on the same profile is kicked while the first is online.
- **Persistent SQLite storage** — links are written the moment they change, so they survive restarts and crashes.
- **Bedrock / Geyser / Floodgate friendly** — `.` and `_` name prefixes are both supported and can be configured; no need to change the Floodgate prefix.
- **Full commands, permissions, reload** — link, unlink, info, list, reload, help.
- **Multi-account profiles** — more than two accounts can share one profile.

## Requirements

- Paper (or a compatible fork) with an API version matching the one in `plugin.yml`
- Java 21+ (the project targets Java 25)
- Geyser/Floodgate is optional

## Building

```bash
./gradlew build
# or, if Gradle is installed:
gradle build
```

The plugin JAR is written to `build/libs/AltLink-1.0.0.jar`. It is a shaded JAR containing the SQLite JDBC driver; Paper API is `compileOnly` and is provided by the server.

The SQLite driver ships native libraries for all supported platforms, which is why the JAR is around 14 MB.

## Installation

1. Put `AltLink-1.0.0.jar` in your server's `plugins/` directory.
2. Start the server.
3. Run `/altlink help` in game.
4. Optionally edit `plugins/AltLink/config.yml` and run `/altlink reload`.

The database is created automatically at `plugins/AltLink/altlink.db`.

## Commands

| Command | Description | Permission |
|---|---|---|
| `/altlink link <username>` | Link another account to your profile | `altlink.link` |
| `/altlink unlink <username>` | Remove an account from your profile | `altlink.unlink` |
| `/altlink info` | Show your profile and linked accounts | `altlink.info` |
| `/altlink list` | List your linked accounts and online state | `altlink.list` |
| `/altlink reload` | Reload `config.yml` | `altlink.reload` |
| `/altlink help` | Show available commands | `altlink.help` |

## Permissions

All permissions default to `op`.

| Permission | Description |
|---|---|
| `altlink.use` | Base access to `/altlink` |
| `altlink.link` | Link accounts |
| `altlink.unlink` | Unlink accounts |
| `altlink.info` | View profile info |
| `altlink.list` | List linked accounts |
| `altlink.reload` | Reload configuration |
| `altlink.help` | View help |

## Bedrock names and prefixes

Floodgate commonly exposes Bedrock players as `.Name` or `_Name`. AltLink normalizes both when matching and resolves the actual account UUID on join, so linking works regardless of the configured prefix. Prefixes are configurable:

```yaml
bedrock:
  prefixes:
    - "."
    - "_"
```

## How sharing works

- The first account to link becomes the canonical profile (its UUID is used as the profile ID).
- Linking saves the sender's current inventory/state as the baseline, then both accounts are written to `links`.
- On join, a linked account loads the shared profile data and receives ownership of the profile's tamed pets.
- On quit, the account's current state is saved back to the profile.

## Notes

- Links are persisted per account on link/unlink, so an unclean shutdown does not lose them.
- Existing databases are migrated automatically. Inventory data written by older versions (the `MATERIAL:amount` format) is still read, then upgraded on the next save.
- Only one linked account may be online at a time per profile.
