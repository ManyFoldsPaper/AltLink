# AltLink Installation Guide

## Prerequisites
- Minecraft server running Paper version 26.3
- Java Development Kit 25 (or compatible)
- Gradle 9.8.0 (for building from source)

## Installation Steps

### Method 1: Pre-built JAR
1. Download the latest `AltLink-1.0.0.jar` from `/home/rayyan/AITOOLS/AltLink/build/libs/`
2. Place the jar file in your Paper server's `plugins/` directory
3. Start the server
4. The plugin will automatically generate:
   - `plugins/AltLink/config.yml`
   - `plugins/AltLink/altlink.db` (SQLite database)
5. Stop the server and configure `config.yml` as desired
6. Restart the server

### Method 2: Build from Source
1. Ensure you have Gradle 9.8.0 installed
2. Ensure you have JDK 25 installed
3. Clone/download the AltLink project
4. Run `gradle build` to compile the plugin
5. The JAR will be at `build/libs/AltLink-1.0.0.jar`
6. Follow steps 2-5 from Method 1

## Configuration
Edit `plugins/AltLink/config.yml` to customize:

```yaml
prefix: "§6[AltLink]§r "
messages:
  join-restriction: "§cYou cannot join using this account because another linked account is already online."
  successful-link: "§aYou are now linked to §6%target%§a."
  successful-unlink: "§aYou have unlinked §6%target%§a."
  permission-error: "§cYou do not have permission to use this command."
configuration:
  max-accounts-per-profile: 64
  auto-backup: true
  debug-logging: false
database:
  backup-on-modifications: true
```

## Verification
After installation, verify the plugin is working by:
1. `/altlink help` - Should display available commands
2. `/altlink info` - Should show your account information
3. Check the console for the enable message: `§aAltLink v1.0.0 has been enabled!`

## Uninstallation
1. Stop the server
2. Remove `plugins/AltLink.jar`
3. (Optional) Remove `plugins/AltLink/config.yml` and `plugins/AltLink/altlink.db` if you want a clean removal