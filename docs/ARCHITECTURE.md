# AltLink Architecture Documentation

## Overview
AltLink implements a shared-profile account linking system for Minecraft Paper/Bukkit servers. The core architecture revolves around a single canonical profile UUID that all linked accounts reference, rather than creating independent profiles and copying data between them.

## Data Flow

### Profile Hierarchy
1. **Account UUID**: Each player connecting to the server has a unique UUID.
2. **Profile UUID**: The canonical identity that multiple accounts can share.
3. **Link Relationship**: A many-to-one mapping from account UUIDs to profile UUIDs.

### Data Storage
- **SQLite Database (`altlink.db`)**: Persistent storage for all link relationships and player data.
- **In-Memory Maps**: `accountToProfile` and `profileToAccounts` for fast lookups during server runtime.

### Key Data Structures

```java
// Maps a player's account UUID to their canonical profile UUID
private final Map<UUID, UUID> accountToProfile = new HashMap<>();

// Maps a profile UUID to all accounts linked to that profile
private final Map<UUID, Set<UUID>> profileToAccounts = new HashMap<>();
```

### Player Data Persistence
Player data is stored in the `player_data` table with the following schema:
- `profile_uuid` (PRIMARY KEY): The canonical profile
- `inventory_data`: Serialized inventory contents
- `location_world`, `location_x`, `location_y`, `location_z`: Player location
- `location_yaw`, `location_pitch`: Rotation data
- `gamemode`: SURVIVAL, CREATIVE, ADVENTURE, or SPECTATOR
- `experience`, `level`, `progress`: Experience data
- `health`, `food_level`, `saturation`, `exhaustion`: Health and hunger
- `last_save_timestamp`: When data was last saved

### Join Restriction Mechanism
The join restriction uses a two-phase check:

1. **Phase 1**: When a player joins, check if their account UUID is in `accountToProfile`.
2. **Phase 2**: If linked, check `profileToAccounts` for any other account linked to the same profile that is currently online (`isOnline()`).
3. **Phase 3**: If a linked account is online, cancel the join event and kick the player with the restriction message.

### Synchronization Strategy
- **On Player Join**: Load shared profile data from database and apply to the joining player.
- **On Player Quit**: Save current player data to the shared profile in the database.
- **On Link**: Save link relationships to database and sync data between newly linked accounts.
- **On Unlink**: Remove link from database, preserve data for remaining accounts.

## Thread Safety
- All database operations use prepared statements with proper connection handling.
- In-memory maps are accessed during event handlers which run on the server's main thread.
- The join restriction check is performed synchronously before the player can interact with the world.

## Compatibility Considerations
- Uses Paper 26.3 API (`paper-api:26.3.build.166-beta`).
- Compatible with Java 25 (JDK 25).
- Designed to work with Paper's native player-data persistence system.
- Avoids NMS reflection where possible; uses Bukkit/Paper APIs directly.