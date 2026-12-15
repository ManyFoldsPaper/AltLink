package com.rayyan.altlink;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.AnimalTamer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * AltLink - Minecraft Paper/Bukkit account linking plugin.
 *
 * <p>Two or more usernames can be linked to one shared profile. Only one account
 * of a profile may be online at a time. All relationships are persisted in
 * SQLite the moment they change, so a server crash cannot lose them.</p>
 */
public class AltLinkPlugin extends JavaPlugin implements Listener {

    // Configuration
    private String prefix;
    private String joinRestrictionMessage;
    private String successfulLinkMessage;
    private String successfulUnlinkMessage;
    private String permissionErrorMessage;

    // Prefixes used by Geyser/Floodgate for Bedrock names. Matching ignores
    // these so "." / "_" prefixed names resolve to the same account.
    private List<String> bedrockPrefixes = Arrays.asList(".", "_");

    // Database
    private Connection dbConnection;
    private String dbUrl;

    // In-memory data structures
    // Maps linked account UUIDs to their canonical profile UUID
    private final Map<UUID, UUID> accountToProfile = new HashMap<>();
    // Maps profile UUID to the set of account UUIDs linked to it
    private final Map<UUID, Set<UUID>> profileToAccounts = new HashMap<>();
    // Last known username for every account we have seen or linked
    private final Map<UUID, String> knownNames = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadConfig();
        initDatabase();
        loadNamesFromDatabase();
        loadLinksFromDatabase();
        getServer().getPluginManager().registerEvents(this, this);

        getLogger().info("AltLink v" + getDescription().getVersion() + " enabled ("
                + accountToProfile.size() + " linked account(s) loaded).");
    }

    @Override
    public void onDisable() {
        saveAllLinksToDatabase();
        closeDatabase();
        getLogger().info("AltLink disabled.");
    }

    private void loadConfig() {
        prefix = getConfig().getString("prefix", "§6[AltLink]§r ");
        joinRestrictionMessage = getConfig().getString("messages.join-restriction",
                "§cYou cannot join using this account because another linked account is already online.");
        successfulLinkMessage = getConfig().getString("messages.successful-link",
                "§aYou are now linked to §6%target%§a.");
        successfulUnlinkMessage = getConfig().getString("messages.successful-unlink",
                "§aYou have unlinked §6%target%§a.");
        permissionErrorMessage = getConfig().getString("messages.permission-error",
                "§cYou do not have permission to use this command.");

        if (prefix == null) prefix = "§6[AltLink]§r ";
        if (joinRestrictionMessage == null)
            joinRestrictionMessage = "§cYou cannot join using this account because another linked account is already online.";
        if (successfulLinkMessage == null) successfulLinkMessage = "§aYou are now linked to §6%target%§a.";
        if (successfulUnlinkMessage == null) successfulUnlinkMessage = "§aYou have unlinked §6%target%§a.";
        if (permissionErrorMessage == null) permissionErrorMessage = "§cYou do not have permission to use this command.";

        List<String> configuredPrefixes = getConfig().getStringList("bedrock.prefixes");
        if (configuredPrefixes == null || configuredPrefixes.isEmpty()) {
            configuredPrefixes = Arrays.asList(".", "_");
        }
        List<String> cleaned = new ArrayList<>();
        for (String value : configuredPrefixes) {
            if (value != null && !value.isEmpty()) {
                cleaned.add(value);
            }
        }
        bedrockPrefixes = cleaned.isEmpty() ? Arrays.asList(".", "_") : cleaned;
    }

    // ---------------------------------------------------------------------
    // Database
    // ---------------------------------------------------------------------

    private void initDatabase() {
        dbUrl = "jdbc:sqlite:" + getDataFolder() + "/altlink.db";

        try {
            // Ensure the sqlite driver is registered even in shaded environments.
            try {
                Class.forName("org.sqlite.JDBC");
            } catch (ClassNotFoundException ignored) {
                // DriverManager may still find it via the service loader.
            }

            dbConnection = DriverManager.getConnection(dbUrl);
            try (Statement stmt = dbConnection.createStatement()) {
                stmt.execute("PRAGMA foreign_keys = ON");
                stmt.execute("PRAGMA journal_mode = WAL");
            }
            createTables();
            getLogger().info("Database initialized: " + dbUrl);
        } catch (SQLException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to initialize database!", e);
        }
    }

    /**
     * Create every table with its own statement. sqlite-jdbc only executes the
     * first statement of a multi-statement string, which used to leave the
     * links and player_data tables missing entirely.
     */
    private void createTables() throws SQLException {
        execute("CREATE TABLE IF NOT EXISTS accounts (" +
                "uuid TEXT PRIMARY KEY, " +
                "username TEXT NOT NULL, " +
                "is_online INTEGER NOT NULL DEFAULT 0)");

        // One row per account. An account can belong to only one profile.
        execute("CREATE TABLE IF NOT EXISTS links (" +
                "account_uuid TEXT PRIMARY KEY, " +
                "profile_uuid TEXT NOT NULL)");

        execute("CREATE TABLE IF NOT EXISTS player_data (" +
                "profile_uuid TEXT PRIMARY KEY, " +
                "inventory_data TEXT NOT NULL, " +
                "location_world TEXT, " +
                "location_x REAL, " +
                "location_y REAL, " +
                "location_z REAL, " +
                "location_yaw REAL, " +
                "location_pitch REAL, " +
                "gamemode TEXT, " +
                "experience INTEGER, " +
                "level INTEGER, " +
                "progress REAL, " +
                "health REAL, " +
                "food_level INTEGER, " +
                "saturation REAL, " +
                "exhaustion REAL, " +
                "last_save_timestamp INTEGER)");

        execute("CREATE TABLE IF NOT EXISTS metadata (" +
                "profile_uuid TEXT NOT NULL, " +
                "key TEXT NOT NULL, " +
                "value TEXT NOT NULL, " +
                "PRIMARY KEY (profile_uuid, key))");

        execute("CREATE INDEX IF NOT EXISTS idx_links_profile ON links(profile_uuid)");
    }

    private void execute(String sql) throws SQLException {
        try (Statement stmt = dbConnection.createStatement()) {
            stmt.execute(sql);
        }
    }

    private void loadNamesFromDatabase() {
        if (dbConnection == null) return;
        try (Statement stmt = dbConnection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT uuid, username FROM accounts")) {
            while (rs.next()) {
                try {
                    knownNames.put(UUID.fromString(rs.getString("uuid")), rs.getString("username"));
                } catch (IllegalArgumentException ignored) {
                    // Ignore malformed rows instead of aborting the whole load.
                }
            }
        } catch (SQLException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to load account names!", e);
        }
    }

    private void loadLinksFromDatabase() {
        if (dbConnection == null) return;
        accountToProfile.clear();
        profileToAccounts.clear();

        try (Statement stmt = dbConnection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT account_uuid, profile_uuid FROM links")) {
            while (rs.next()) {
                try {
                    UUID accountUuid = UUID.fromString(rs.getString("account_uuid"));
                    UUID profileUuid = UUID.fromString(rs.getString("profile_uuid"));
                    accountToProfile.put(accountUuid, profileUuid);
                } catch (IllegalArgumentException ignored) {
                    // Ignore malformed rows.
                }
            }
            rebuildProfileIndex();
        } catch (SQLException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to load links from database!", e);
        }
    }

    private void rebuildProfileIndex() {
        profileToAccounts.clear();
        for (Map.Entry<UUID, UUID> entry : accountToProfile.entrySet()) {
            profileToAccounts.computeIfAbsent(entry.getValue(), k -> new HashSet<>())
                    .add(entry.getKey());
        }
    }

    /**
     * Persist a single link immediately. Deletes any previous profile for the
     * account first so the "one account, one profile" rule is enforced in the DB.
     */
    private void saveLinkToDatabase(UUID accountUuid, UUID profileUuid) {
        if (dbConnection == null) return;
        String deleteSql = "DELETE FROM links WHERE account_uuid = ?";
        String insertSql = "INSERT INTO links (account_uuid, profile_uuid) VALUES (?, ?)";
        try {
            dbConnection.setAutoCommit(false);
            try (PreparedStatement del = dbConnection.prepareStatement(deleteSql);
                 PreparedStatement ins = dbConnection.prepareStatement(insertSql)) {
                del.setString(1, accountUuid.toString());
                del.executeUpdate();

                ins.setString(1, accountUuid.toString());
                ins.setString(2, profileUuid.toString());
                ins.executeUpdate();
            }
            dbConnection.commit();
        } catch (SQLException e) {
            rollback();
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to save link to database!", e);
        } finally {
            resetAutoCommit();
        }
    }

    private void deleteLinkFromDatabase(UUID accountUuid) {
        if (dbConnection == null) return;
        try (PreparedStatement pstmt = dbConnection.prepareStatement(
                "DELETE FROM links WHERE account_uuid = ?")) {
            pstmt.setString(1, accountUuid.toString());
            pstmt.executeUpdate();
        } catch (SQLException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to delete link from database!", e);
        }
    }

    private void saveAllLinksToDatabase() {
        if (dbConnection == null) return;
        try {
            dbConnection.setAutoCommit(false);
            try (Statement stmt = dbConnection.createStatement()) {
                stmt.executeUpdate("DELETE FROM links");
            }
            try (PreparedStatement pstmt = dbConnection.prepareStatement(
                    "INSERT INTO links (account_uuid, profile_uuid) VALUES (?, ?)")) {
                for (Map.Entry<UUID, UUID> entry : accountToProfile.entrySet()) {
                    pstmt.setString(1, entry.getKey().toString());
                    pstmt.setString(2, entry.getValue().toString());
                    pstmt.addBatch();
                }
                pstmt.executeBatch();
            }
            dbConnection.commit();
        } catch (SQLException e) {
            rollback();
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to save links to database!", e);
        } finally {
            resetAutoCommit();
        }
    }

    private void rollback() {
        try {
            dbConnection.rollback();
        } catch (SQLException ignored) {
        }
    }

    private void resetAutoCommit() {
        try {
            dbConnection.setAutoCommit(true);
        } catch (SQLException ignored) {
        }
    }

    private void closeDatabase() {
        if (dbConnection != null) {
            try {
                dbConnection.close();
            } catch (SQLException e) {
                getLogger().log(java.util.logging.Level.SEVERE, "Failed to close database connection!", e);
            }
            dbConnection = null;
        }
    }

    private void recordName(UUID uuid, String username) {
        if (uuid == null || username == null || username.isEmpty()) return;
        knownNames.put(uuid, username);
        if (dbConnection == null) return;
        try (PreparedStatement pstmt = dbConnection.prepareStatement(
                "INSERT INTO accounts (uuid, username) VALUES (?, ?) " +
                        "ON CONFLICT(uuid) DO UPDATE SET username = excluded.username")) {
            pstmt.setString(1, uuid.toString());
            pstmt.setString(2, username);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to store account name!", e);
        }
    }

    // ---------------------------------------------------------------------
    // Command handling
    // ---------------------------------------------------------------------

    @Override
    public boolean onCommand(org.bukkit.command.CommandSender sender, org.bukkit.command.Command cmd,
                             String label, String[] args) {
        return handleAltLinkCommand(sender, args);
    }

    private boolean hasPermission(org.bukkit.command.CommandSender sender, String permission) {
        if (sender instanceof Player) {
            return sender.hasPermission(permission);
        }
        return true; // Console has every permission.
    }

    private boolean handleAltLinkCommand(org.bukkit.command.CommandSender sender, String[] args) {
        if (!hasPermission(sender, "altlink.use")) {
            sender.sendMessage(permissionErrorMessage);
            return true;
        }

        if (args.length == 0) {
            return handleHelpCommand(sender);
        }

        String subcommand = args[0].toLowerCase(Locale.ROOT);
        switch (subcommand) {
            case "link":
                if (!hasPermission(sender, "altlink.link")) {
                    sender.sendMessage(permissionErrorMessage);
                    return true;
                }
                return handleLinkCommand(sender, args);
            case "unlink":
                if (!hasPermission(sender, "altlink.unlink")) {
                    sender.sendMessage(permissionErrorMessage);
                    return true;
                }
                return handleUnlinkCommand(sender, args);
            case "info":
                if (!hasPermission(sender, "altlink.info")) {
                    sender.sendMessage(permissionErrorMessage);
                    return true;
                }
                return handleInfoCommand(sender);
            case "list":
                if (!hasPermission(sender, "altlink.list")) {
                    sender.sendMessage(permissionErrorMessage);
                    return true;
                }
                return handleListCommand(sender);
            case "reload":
                if (!hasPermission(sender, "altlink.reload")) {
                    sender.sendMessage(permissionErrorMessage);
                    return true;
                }
                return handleReloadCommand(sender);
            case "help":
                return handleHelpCommand(sender);
            default:
                sender.sendMessage(prefix + "§cUnknown subcommand: §6" + subcommand);
                sender.sendMessage(prefix + "§7Use /altlink help for available commands.");
                return true;
        }
    }

    private boolean handleLinkCommand(org.bukkit.command.CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(prefix + "§cOnly players can link accounts.");
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(prefix + "§cUsage: /altlink link <username>");
            return true;
        }

        Player player = (Player) sender;
        UUID senderUuid = player.getUniqueId();
        String rawTarget = args[1].trim();

        recordName(senderUuid, player.getName());

        UUID targetUuid = resolveAccount(rawTarget);
        if (targetUuid == null) {
            sender.sendMessage(prefix + "§cCould not find an account named §6" + rawTarget + "§c.");
            return true;
        }
        if (targetUuid.equals(senderUuid)) {
            sender.sendMessage(prefix + "§cYou cannot link an account to itself.");
            return true;
        }

        String targetName = getAccountName(targetUuid);
        if (targetName == null) targetName = rawTarget;

        UUID senderProfile = accountToProfile.get(senderUuid);
        UUID targetProfile = accountToProfile.get(targetUuid);

        if (senderProfile != null && targetProfile != null && senderProfile.equals(targetProfile)) {
            sender.sendMessage(prefix + "§cThat account is already linked to your profile.");
            return true;
        }
        if (targetProfile != null) {
            sender.sendMessage(prefix + "§cThe account §6" + targetName
                    + " §cis already linked to another profile and cannot be linked to yours.");
            return true;
        }

        // The sender's own UUID is the stable canonical profile for the group.
        UUID profileUuid = senderProfile != null ? senderProfile : senderUuid;

        // Save the sender's current state as the baseline that the new account inherits.
        savePlayerDataToDatabase(profileUuid, senderUuid);

        accountToProfile.put(senderUuid, profileUuid);
        accountToProfile.put(targetUuid, profileUuid);
        rebuildProfileIndex();

        recordName(targetUuid, targetName);
        saveLinkToDatabase(senderUuid, profileUuid);
        saveLinkToDatabase(targetUuid, profileUuid);

        // The sender is online now, so hand them any pets the target already owns.
        syncTamedEntities(player, profileUuid);

        sender.sendMessage(prefix + successfulLinkMessage.replace("%target%", targetName));

        Player targetPlayer = Bukkit.getPlayer(targetUuid);
        if (targetPlayer != null) {
            targetPlayer.sendMessage(prefix + "§aYour account has been linked to §6"
                    + player.getName() + "§a.");
        }

        getLogger().info("Linked " + player.getName() + " (" + senderUuid + ") with "
                + targetName + " (" + targetUuid + ") under profile " + profileUuid + ".");
        return true;
    }

    private boolean handleUnlinkCommand(org.bukkit.command.CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(prefix + "§cOnly players can unlink accounts.");
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(prefix + "§cUsage: /altlink unlink <username>");
            return true;
        }

        Player player = (Player) sender;
        UUID senderUuid = player.getUniqueId();
        UUID senderProfile = accountToProfile.get(senderUuid);
        if (senderProfile == null) {
            sender.sendMessage(prefix + "§cYou are not currently linked to any account.");
            return true;
        }

        String rawTarget = args[1].trim();
        UUID targetUuid = resolveAccount(rawTarget);
        if (targetUuid == null || !senderProfile.equals(accountToProfile.get(targetUuid))) {
            sender.sendMessage(prefix + "§cThe account §6" + rawTarget + " §cis not linked to your profile.");
            return true;
        }
        if (targetUuid.equals(senderUuid)) {
            sender.sendMessage(prefix + "§cYou cannot unlink yourself. Unlink the other account instead.");
            return true;
        }

        String targetName = getAccountName(targetUuid);
        if (targetName == null) targetName = rawTarget;

        accountToProfile.remove(targetUuid);
        rebuildProfileIndex();
        deleteLinkFromDatabase(targetUuid);

        sender.sendMessage(prefix + successfulUnlinkMessage.replace("%target%", targetName));

        Player targetPlayer = Bukkit.getPlayer(targetUuid);
        if (targetPlayer != null) {
            targetPlayer.sendMessage(prefix + "§aYou have been unlinked from §6" + player.getName() + "§a.");
        }

        getLogger().info("Unlinked " + targetName + " (" + targetUuid + ") from " + player.getName()
                + " (" + senderUuid + ").");
        return true;
    }

    private boolean handleInfoCommand(org.bukkit.command.CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(prefix + "§cThis command can only be used by players.");
            return true;
        }
        Player player = (Player) sender;
        UUID senderUuid = player.getUniqueId();

        StringBuilder info = new StringBuilder();
        info.append(prefix).append("§6AltLink Info§r\n");
        info.append("§7-----------------------------\n");
        info.append("§7Current account: §6").append(player.getName())
                .append("§r (§6").append(senderUuid).append("§r)\n");

        UUID profileUuid = accountToProfile.get(senderUuid);
        if (profileUuid == null) {
            info.append("§7No linked accounts.\n");
        } else {
            info.append("§7Canonical profile: §6").append(profileUuid).append("§r\n");
            info.append("§7Linked accounts: §r");
            boolean first = true;
            for (UUID linkedUuid : profileToAccounts.getOrDefault(profileUuid, new HashSet<>())) {
                if (!first) info.append(", ");
                first = false;
                info.append("§6").append(displayName(linkedUuid)).append("§r");
            }
            info.append("\n");

            boolean hasOnlineLinked = false;
            for (UUID linkedUuid : profileToAccounts.getOrDefault(profileUuid, new HashSet<>())) {
                if (linkedUuid.equals(senderUuid)) continue;
                Player other = Bukkit.getPlayer(linkedUuid);
                if (other != null && other.isOnline()) {
                    hasOnlineLinked = true;
                    break;
                }
            }
            info.append("§7Another linked account online: §").append(hasOnlineLinked ? "cyes" : "ano").append("\n");
        }

        info.append("§7-----------------------------");
        sender.sendMessage(info.toString());
        return true;
    }

    private boolean handleListCommand(org.bukkit.command.CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(prefix + "§cThis command can only be used by players.");
            return true;
        }
        Player player = (Player) sender;
        UUID senderUuid = player.getUniqueId();
        UUID profileUuid = accountToProfile.get(senderUuid);

        if (profileUuid == null) {
            sender.sendMessage(prefix + "§7You have no linked accounts.");
            return true;
        }

        sender.sendMessage(prefix + "§6Linked accounts for §r" + player.getName() + "§6:");
        for (UUID linkedUuid : profileToAccounts.getOrDefault(profileUuid, new HashSet<>())) {
            Player online = Bukkit.getPlayer(linkedUuid);
            boolean isOnline = online != null && online.isOnline();
            String status = isOnline ? "§7(§oonline§r§7)" : "§7(§ioffline§r§7)";
            sender.sendMessage("§7- §6" + displayName(linkedUuid) + " " + status);
        }
        return true;
    }

    private boolean handleReloadCommand(org.bukkit.command.CommandSender sender) {
        reloadConfig();
        loadConfig();
        sender.sendMessage(prefix + "§aConfiguration reloaded.");
        return true;
    }

    private boolean handleHelpCommand(org.bukkit.command.CommandSender sender) {
        sender.sendMessage(prefix + "§6AltLink §7- Available Commands:");
        sender.sendMessage(prefix + "§7/altlink link <username> - Link your account to another username");
        sender.sendMessage(prefix + "§7/altlink unlink <username> - Unlink an account");
        sender.sendMessage(prefix + "§7/altlink info - Show your account information");
        sender.sendMessage(prefix + "§7/altlink list - List your linked accounts");
        sender.sendMessage(prefix + "§7/altlink reload - Reload configuration");
        sender.sendMessage(prefix + "§7/altlink help - Show this help message");
        return true;
    }

    // ---------------------------------------------------------------------
    // Name / account resolution
    // ---------------------------------------------------------------------

    /** Lower-cases and strips configured Geyser/Floodgate prefixes for comparison. */
    private String normalize(String name) {
        if (name == null) return "";
        String n = name.toLowerCase(Locale.ROOT).trim();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String prefix : bedrockPrefixes) {
                if (!prefix.isEmpty() && n.startsWith(prefix)) {
                    n = n.substring(prefix.length());
                    changed = true;
                    break;
                }
            }
        }
        // A leading dot is always treated as a Bedrock marker too.
        while (n.startsWith(".")) {
            n = n.substring(1);
        }
        return n;
    }

    /**
     * Resolve a typed username to a UUID. Prefers names we already know so that
     * Bedrock (Geyser) names and their leading dot map to the same account.
     */
    private UUID resolveAccount(String name) {
        if (name == null || name.isEmpty()) return null;

        // Online player with this exact name.
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();

        String wanted = normalize(name);
        for (Map.Entry<UUID, String> entry : knownNames.entrySet()) {
            if (normalize(entry.getValue()).equals(wanted)) {
                return entry.getKey();
            }
        }

        OfflinePlayer offline = Bukkit.getOfflinePlayer(name);
        return offline.getUniqueId();
    }

    /** Best available display name for an account. */
    private String getAccountName(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();

        String known = knownNames.get(uuid);
        if (known != null && !known.isBlank()) return known;

        OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
        String name = offline.getName();
        if (name != null && !name.isBlank()) return name;

        return uuid.toString();
    }

    /** Display name that also survives unknown offline players. */
    private String displayName(UUID uuid) {
        String name = getAccountName(uuid);
        return name != null ? name : uuid.toString();
    }

    // ---------------------------------------------------------------------
    // Player data
    // ---------------------------------------------------------------------

    private void loadAndApplyPlayerData(UUID profileUuid, UUID playerUuid) {
        if (dbConnection == null) return;
        String sql = "SELECT * FROM player_data WHERE profile_uuid = ?";
        try (PreparedStatement pstmt = dbConnection.prepareStatement(sql)) {
            pstmt.setString(1, profileUuid.toString());
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    applyPlayerDataFromResultSet(rs, playerUuid);
                } else {
                    // First time this profile is used: keep the player's current state.
                    savePlayerDataToDatabase(profileUuid, playerUuid);
                }
            }
        } catch (SQLException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to load and apply player data!", e);
        }
    }

    private void applyPlayerDataFromResultSet(ResultSet rs, UUID playerUuid) throws SQLException {
        Player targetPlayer = Bukkit.getPlayer(playerUuid);
        if (targetPlayer == null) return;

        String worldName = rs.getString("location_world");
        double x = rs.getDouble("location_x");
        double y = rs.getDouble("location_y");
        double z = rs.getDouble("location_z");
        float yaw = rs.getFloat("location_yaw");
        float pitch = rs.getFloat("location_pitch");

        if (worldName != null && !worldName.isEmpty()) {
            org.bukkit.World world = Bukkit.getWorld(worldName);
            if (world != null) {
                targetPlayer.teleport(new Location(world, x, y, z, yaw, pitch));
            }
        }

        String gamemode = rs.getString("gamemode");
        if (gamemode != null) {
            try {
                targetPlayer.setGameMode(GameMode.valueOf(gamemode.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
            }
        }

        targetPlayer.setExp((float) rs.getDouble("progress"));
        targetPlayer.setLevel(rs.getInt("level"));
        targetPlayer.setTotalExperience(rs.getInt("experience"));

        double health = rs.getDouble("health");
        if (health > 0) {
            targetPlayer.setHealth(Math.min(health, targetPlayer.getMaxHealth()));
        }
        targetPlayer.setFoodLevel(rs.getInt("food_level"));
        targetPlayer.setSaturation((float) rs.getDouble("saturation"));
        targetPlayer.setExhaustion((float) rs.getDouble("exhaustion"));

        String inventoryData = rs.getString("inventory_data");
        if (inventoryData != null && !inventoryData.isEmpty()) {
            applyInventory(targetPlayer, inventoryData);
        }
    }

    private void applyInventory(Player player, String data) {
        if (data.startsWith("v2:")) {
            applyInventoryV2(player, data.substring(3));
            return;
        }
        applyLegacyInventory(player, data);
    }

    /** Full ItemStack serialization: keeps durability, enchantments, lore, NBT, etc. */
    private void applyInventoryV2(Player player, String base64) {
        try {
            byte[] raw = Base64.getDecoder().decode(base64);
            try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(raw))) {
                int count = in.readInt();
                ItemStack[] items = new ItemStack[count];
                for (int i = 0; i < count; i++) {
                    Object obj = in.readObject();
                    items[i] = obj instanceof ItemStack ? (ItemStack) obj : null;
                }
                Inventory inventory = player.getInventory();
                if (items.length != inventory.getSize()) {
                    ItemStack[] resized = new ItemStack[inventory.getSize()];
                    System.arraycopy(items, 0, resized, 0, Math.min(items.length, resized.length));
                    items = resized;
                }
                inventory.setContents(items);
            }
        } catch (IOException | ClassNotFoundException | IllegalArgumentException e) {
            getLogger().log(java.util.logging.Level.WARNING, "Failed to deserialize inventory (v2)!", e);
        }
    }

    /** Legacy material:amount format (no durability). Kept for old databases. */
    private void applyLegacyInventory(Player player, String data) {
        String[] slots = data.split("\\|", -1);
        Inventory inventory = player.getInventory();
        ItemStack[] contents = new ItemStack[inventory.getSize()];
        int limit = Math.min(slots.length, contents.length);
        for (int i = 0; i < limit; i++) {
            String slot = slots[i];
            if (slot == null || slot.isEmpty() || slot.equals("null")) {
                contents[i] = null;
                continue;
            }
            int sep = slot.indexOf(':');
            String materialName = sep >= 0 ? slot.substring(0, sep) : slot;
            int amount = 1;
            if (sep >= 0) {
                try {
                    amount = Integer.parseInt(slot.substring(sep + 1));
                } catch (NumberFormatException ignored) {
                }
            }
            Material material = Material.matchMaterial(materialName);
            if (material != null && material != Material.AIR) {
                contents[i] = new ItemStack(material, Math.max(1, amount));
            }
        }
        inventory.setContents(contents);
    }

    private void savePlayerDataToDatabase(UUID profileUuid, UUID playerUuid) {
        if (dbConnection == null) return;

        Player player = Bukkit.getPlayer(playerUuid);
        if (player == null) return;

        Location loc = player.getLocation();
        String worldName = loc.getWorld() != null ? loc.getWorld().getName() : "";

        String sql = "INSERT OR REPLACE INTO player_data " +
                "(profile_uuid, inventory_data, location_world, location_x, location_y, location_z, " +
                "location_yaw, location_pitch, gamemode, experience, level, progress, health, " +
                "food_level, saturation, exhaustion, last_save_timestamp) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (PreparedStatement pstmt = dbConnection.prepareStatement(sql)) {
            pstmt.setString(1, profileUuid.toString());
            pstmt.setString(2, serializeInventory(player.getInventory()));
            pstmt.setString(3, worldName);
            pstmt.setDouble(4, loc.getX());
            pstmt.setDouble(5, loc.getY());
            pstmt.setDouble(6, loc.getZ());
            pstmt.setFloat(7, loc.getYaw());
            pstmt.setFloat(8, loc.getPitch());
            pstmt.setString(9, player.getGameMode().name().toLowerCase(Locale.ROOT));
            pstmt.setInt(10, player.getTotalExperience());
            pstmt.setInt(11, player.getLevel());
            pstmt.setDouble(12, player.getExp());
            pstmt.setDouble(13, player.getHealth());
            pstmt.setInt(14, player.getFoodLevel());
            pstmt.setDouble(15, player.getSaturation());
            pstmt.setDouble(16, player.getExhaustion());
            pstmt.setLong(17, System.currentTimeMillis());
            pstmt.executeUpdate();
        } catch (SQLException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to save player data to database!", e);
        }
    }

    private String serializeInventory(Inventory inventory) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (BukkitObjectOutputStream out = new BukkitObjectOutputStream(bytes)) {
                ItemStack[] contents = inventory.getContents();
                out.writeInt(contents.length);
                for (ItemStack item : contents) {
                    out.writeObject(item);
                }
            }
            return "v2:" + Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (IOException e) {
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to serialize inventory!", e);
            return "";
        }
    }

    // ---------------------------------------------------------------------
    // Tamed pets / horses
    // ---------------------------------------------------------------------

    /**
     * Give every tamed entity (wolves, cats, parrots, horses, llamas, ...)
     * that belongs to another account of this profile to the joining account.
     * Entity ownership is what Minecraft persists, so this is durable.
     */
    private void syncTamedEntities(Player newOwner, UUID profileUuid) {
        int transferred = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (transferTamedEntity(entity, newOwner, profileUuid)) {
                    transferred++;
                }
            }
        }
        if (transferred > 0) {
            getLogger().info("Transferred " + transferred + " tamed pet(s) to "
                    + newOwner.getName() + " for profile " + profileUuid + ".");
        }
    }

    private boolean transferTamedEntity(Entity entity, Player newOwner, UUID profileUuid) {
        if (!(entity instanceof Tameable)) return false;
        Tameable tameable = (Tameable) entity;
        if (!tameable.isTamed()) return false;

        AnimalTamer owner = tameable.getOwner();
        if (owner == null) return false;

        UUID ownerUuid = owner.getUniqueId();
        if (ownerUuid.equals(newOwner.getUniqueId())) return false;

        Set<UUID> accounts = profileToAccounts.get(profileUuid);
        if (accounts == null || !accounts.contains(ownerUuid)) return false;

        tameable.setOwner(newOwner);
        return true;
    }

    /**
     * Pets in unloaded chunks are not covered by the join scan. When such a
     * chunk loads, hand the pet to whichever linked account is online now.
     */
    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        for (Entity entity : event.getChunk().getEntities()) {
            if (!(entity instanceof Tameable)) continue;
            Tameable tameable = (Tameable) entity;
            if (!tameable.isTamed() || tameable.getOwner() == null) continue;

            UUID ownerUuid = tameable.getOwner().getUniqueId();
            UUID profileUuid = accountToProfile.get(ownerUuid);
            if (profileUuid == null) continue;

            for (UUID accountUuid : profileToAccounts.getOrDefault(profileUuid, new HashSet<>())) {
                if (accountUuid.equals(ownerUuid)) continue;
                Player online = Bukkit.getPlayer(accountUuid);
                if (online != null && online.isOnline()) {
                    tameable.setOwner(online);
                    break;
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Events
    // ---------------------------------------------------------------------

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID playerUuid = player.getUniqueId();

        recordName(playerUuid, player.getName());

        // If this UUID is not linked but a linked account shares the same name
        // (common with Geyser/Floodgate UUID changes), adopt that link.
        if (!accountToProfile.containsKey(playerUuid)) {
            UUID sameName = findLinkedAccountByName(player.getName(), playerUuid);
            if (sameName != null) {
                UUID profile = accountToProfile.get(sameName);
                accountToProfile.remove(sameName);
                accountToProfile.put(playerUuid, profile);
                deleteLinkFromDatabase(sameName);
                saveLinkToDatabase(playerUuid, profile);
                rebuildProfileIndex();
                getLogger().info("Re-bound link for " + player.getName() + " from " + sameName
                        + " to " + playerUuid + " by username.");
            }
        }

        UUID profileUuid = accountToProfile.get(playerUuid);
        if (profileUuid == null) {
            return; // Unlinked players are untouched.
        }

        // One account at a time: kick if another account on this profile is online.
        for (UUID linkedUuid : profileToAccounts.getOrDefault(profileUuid, new HashSet<>())) {
            if (linkedUuid.equals(playerUuid)) continue;
            Player other = Bukkit.getPlayer(linkedUuid);
            if (other != null && other.isOnline()) {
                event.setJoinMessage(null);
                player.kickPlayer(joinRestrictionMessage);
                other.sendMessage(prefix + "§c" + player.getName()
                        + " §7tried to join while you are online. Please leave the server to allow them to join.");
                return;
            }
        }

        loadAndApplyPlayerData(profileUuid, playerUuid);
        syncTamedEntities(player, profileUuid);
    }

    private UUID findLinkedAccountByName(String name, UUID exclude) {
        String wanted = normalize(name);
        for (Map.Entry<UUID, UUID> entry : accountToProfile.entrySet()) {
            if (entry.getKey().equals(exclude)) continue;
            String known = knownNames.get(entry.getKey());
            if (known != null && normalize(known).equals(wanted)) {
                return entry.getKey();
            }
        }
        return null;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID playerUuid = player.getUniqueId();

        recordName(playerUuid, player.getName());

        UUID profileUuid = accountToProfile.get(playerUuid);
        if (profileUuid != null) {
            savePlayerDataToDatabase(profileUuid, playerUuid);
        }
        // Links were already written at link time; no fragile full rewrite needed here.
    }
}
