package me.perch;

import me.perch.listeners.TrackerListener;
import me.perch.listeners.ConvertOldTrackersListener;
import me.perch.manager.ConfigManager;
import me.perch.manager.TrackerManager;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.node.NodeAddEvent;
import net.luckperms.api.event.node.NodeRemoveEvent;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class Trackers extends JavaPlugin {

    private static Trackers instance;
    private TrackerManager trackerManager;
    private ConfigManager configManager;
    private TrackerListener trackerListener;
    private final List<EventSubscription<?>> lpSubscriptions = new ArrayList<>();

    private void migrateLegacyDataFolder(String legacyName) {
        java.io.File oldDir = new java.io.File(getDataFolder().getParentFile(), legacyName);
        java.io.File newDir = getDataFolder();
        if (!oldDir.isDirectory()) return;
        if (!newDir.exists()) newDir.mkdirs();
        int copied = 0;
        try (java.util.stream.Stream<java.nio.file.Path> stream = java.nio.file.Files.walk(oldDir.toPath())) {
            for (java.nio.file.Path src : stream.toList()) {
                java.nio.file.Path rel = oldDir.toPath().relativize(src);
                if (rel.toString().isEmpty()) continue;
                String name = src.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (name.endsWith(".tar.gz") || name.endsWith(".zip")) continue;
                java.nio.file.Path dst = newDir.toPath().resolve(rel);
                if (java.nio.file.Files.isDirectory(src)) {
                    if (!java.nio.file.Files.exists(dst)) java.nio.file.Files.createDirectories(dst);
                } else if (!java.nio.file.Files.exists(dst)) {
                    if (dst.getParent() != null) java.nio.file.Files.createDirectories(dst.getParent());
                    java.nio.file.Files.copy(src, dst);
                    copied++;
                }
            }
        } catch (java.io.IOException e) {
            getLogger().warning("Failed migrating data from " + legacyName + ": " + e.getMessage());
        }
        if (copied > 0) {
            getLogger().info("Migrated " + copied + " file(s) from " + legacyName + " to " + getName() + ".");
        }
    }

    @Override
    public void onEnable() {
        instance = this;
        migrateLegacyDataFolder("PerchTrackers");

        saveDefaultConfig();

        this.configManager = new ConfigManager(this);
        this.trackerManager = new TrackerManager(this);

        TrackerCommand trackerCmd = new TrackerCommand(this);
        getCommand("trackers").setExecutor(trackerCmd);
        getCommand("trackers").setTabCompleter(trackerCmd);

        this.trackerListener = new TrackerListener(this);
        getServer().getPluginManager().registerEvents(this.trackerListener, this);

        getServer().getPluginManager().registerEvents(new ConvertOldTrackersListener(this), this);

        hookLuckPermsCustomTagEvents();

        getLogger().info("EvergreenTrackers enabled and listeners registered!");
    }

    @Override
    public void onDisable() {
        for (EventSubscription<?> sub : lpSubscriptions) {
            try {
                sub.close();
            } catch (Throwable ignored) {}
        }
        lpSubscriptions.clear();
    }

    private void hookLuckPermsCustomTagEvents() {
        if (!getServer().getPluginManager().isPluginEnabled("LuckPerms")) return;
        try {
            LuckPerms lp = LuckPermsProvider.get();
            lpSubscriptions.add(lp.getEventBus().subscribe(this, NodeAddEvent.class, e -> {
                if (e.isUser() && isCustomTagNode(e.getNode())) {
                    scheduleCustomTagSync(((User) e.getTarget()).getUniqueId());
                }
            }));
            lpSubscriptions.add(lp.getEventBus().subscribe(this, NodeRemoveEvent.class, e -> {
                if (e.isUser() && isCustomTagNode(e.getNode())) {
                    scheduleCustomTagSync(((User) e.getTarget()).getUniqueId());
                }
            }));
        } catch (Throwable t) {
            getLogger().warning("Could not hook LuckPerms events for custom tag tracker: " + t.getMessage());
        }
    }

    private static boolean isCustomTagNode(Node node) {
        return node != null && node.getKey().toLowerCase(Locale.ROOT).startsWith("custom.");
    }

    private void scheduleCustomTagSync(UUID uuid) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline() && trackerListener != null) {
                trackerListener.syncCustomTagsForPlayer(player);
            }
        }, 2L);
    }

    public static Trackers getInstance() {
        return instance;
    }

    public TrackerManager getTrackerManager() {
        return trackerManager;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public TrackerListener getTrackerListener() {
        return trackerListener;
    }
}