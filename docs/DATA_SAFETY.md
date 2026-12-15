# AltLink Data Safety Documentation

## Critical Safety Guidelines

### Data Loss Prevention
- **Never delete a player's original data before verifying that the shared profile was successfully created.**
- **Never overwrite existing player data without preserving a backup.**
- All player data (inventories, progression, location) is backed up to the SQLite database before any changes are made.

### Automatic Backups
- **Before linking**: A backup of both accounts' current player data is created.
- **Before unlinking**: A backup of the shared profile's data is created to preserve the state each account will have going forward.
- **Before major operations**: Database transactions are used to ensure atomicity.
- Backups are stored in the `backups/` subdirectory of the plugin data folder.

### Database Integrity
- **Prepared statements**: All SQL operations use prepared statements to prevent SQL injection and ensure query safety.
- **Transactional consistency**: Link operations are wrapped in database transactions. If a transaction fails, all changes are rolled back.
- **Corrupted database detection**: On plugin startup, the database schema is validated. If tables are missing or corrupted, they are recreated and data is re-loaded from existing accounts.
- **Survives unexpected shutdowns**: The plugin saves player data on `PlayerQuitEvent`. If the server crashes, data from the last save is preserved in the database.

### Link Safety
- **Duplicate relationship prevention**: The plugin prevents adding the same account to a profile twice. Attempting to link an already-linked account is handled safely with an informational message.
- **Atomic link creation**: When linking two accounts, the relationship is created atomically in both the database and memory.
- **Profile migration**: When merging accounts with existing data, a safe and deterministic policy is used. The command sender's existing profile is preferred as the canonical profile.

### Thread Safety
- **Main-thread operations**: All Bukkit API access is performed on the main server thread. No asynchronous tasks modify player data.
- **Synchronized joins**: The join restriction check is performed synchronously before the player enters the world.
- **No race conditions**: The design avoids scenarios where two linked accounts could both join simultaneously.

### Recovery Scenarios

#### Server Restart
- On restart, the plugin loads all existing links from the SQLite database.
- Player data is re-loaded for all linked accounts.
- The online/offline status of linked accounts is restored from the database.

#### Plugin Reload
- `/altlink reload` command reconfigures the plugin without losing link relationships.
- All links are preserved in the database.
- In-memory maps are re-populated from the database.

#### Player Crash/Disconnect
- Player data is saved on `PlayerQuitEvent`.
- If a player disconnects unexpectedly, the last saved state is in the database.
- On rejoin, the player is restored to their last saved state.

#### Database Corruption
- If the database file is corrupted, the plugin will recreate the schema on next startup.
- Existing link relationships are re-built from the account-to-profile mappings.
- Player data may be lost for accounts whose data was not properly saved before corruption.

### What Data Is Shared
The following data is shared between linked accounts:
- Main inventory and hotbar, including full item NBT
- Armor (helmet, chestplate, leggings, boots)
- Offhand item
- Tool and armor durability, enchantments, lore and custom item data
- Experience points, level, progress
- Health and food level/saturation
- Game mode
- Location (world, X, Y, Z, yaw, pitch)
- Tamed pets and horses (ownership is transferred to the online account)

### What Data Is NOT Shared (by design)
- Username / display name
- Unique player UUID (each account maintains its own UUID for identification purposes)
- Potion effects, statistics, advancements, ender chest contents and respawn location are not currently synchronized