package me.perch.listeners;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import com.vexsoftware.votifier.model.VotifierEvent;
import io.papermc.paper.event.player.PlayerTradeEvent;
import me.perch.Trackers;
import me.perch.util.ItemUtil;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.PermissionNode;
import net.luckperms.api.query.QueryOptions;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.type.CaveVinesPlant;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.*;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.entity.Snowball;


import java.util.*;

public class TrackerListener implements Listener {

    private final Trackers plugin;
    private final Map<String, List<String>> eventTrackerCache = new HashMap<>();
    private final Set<Material> monitoredMaterials = new HashSet<>();
    private boolean wildCardMaterialActive = false;

    public TrackerListener(Trackers plugin) {
        this.plugin = plugin;
        refreshTrackerCache();
    }

    public void refreshTrackerCache() {
        eventTrackerCache.clear();
        monitoredMaterials.clear();
        wildCardMaterialActive = false;

        for (String id : plugin.getTrackerManager().getTrackerIds()) {
            YamlConfiguration config = plugin.getTrackerManager().getTrackerConfig(id);
            if (config == null) continue;

            String type = config.getString("type");
            if (type != null) {
                eventTrackerCache.computeIfAbsent(type.toUpperCase(), k -> new ArrayList<>()).add(id);
            }

            List<String> allowedItems = config.getStringList("allowed-items");
            if (allowedItems.contains("*")) {
                wildCardMaterialActive = true;
            } else {
                for (String matName : allowedItems) {
                    try {
                        if (matName.endsWith("*")) {
                            String prefix = matName.replace("*", "");
                            for (Material m : Material.values()) {
                                if (m.name().startsWith(prefix)) monitoredMaterials.add(m);
                            }
                        } else if (matName.startsWith("*")) {
                            String suffix = matName.replace("*", "");
                            for (Material m : Material.values()) {
                                if (m.name().endsWith(suffix)) monitoredMaterials.add(m);
                            }
                        } else {
                            monitoredMaterials.add(Material.valueOf(matName.toUpperCase()));
                        }
                    } catch (IllegalArgumentException ignored) {
                        plugin.getLogger().warning("Could not parse material: " + matName + ". Enabling safety mode.");
                        wildCardMaterialActive = true;
                    }
                }
            }
        }
    }

    private boolean isAllowed(String candidate, List<String> allowedList) {
        if (allowedList == null || allowedList.isEmpty()) return true;
        for (int i = 0; i < allowedList.size(); i++) {
            String allowed = allowedList.get(i);
            if (allowed.equals("*")) return true;
            if (allowed.startsWith("*")) {
                if (candidate.endsWith(allowed.substring(1))) return true;
            } else if (allowed.endsWith("*")) {
                if (candidate.startsWith(allowed.substring(0, allowed.length() - 1))) return true;
            } else {
                if (candidate.equalsIgnoreCase(allowed)) return true;
            }
        }
        return false;
    }

    private boolean isArmorItem(Material mat) {
        if (mat == null) return false;
        if (mat == Material.ELYTRA || mat == Material.TURTLE_HELMET || mat == Material.CARVED_PUMPKIN) return true;
        String name = mat.name();
        return name.endsWith("_HELMET")
                || name.endsWith("_CHESTPLATE")
                || name.endsWith("_LEGGINGS")
                || name.endsWith("_BOOTS");
    }

    private void checkTrackers(Player player, String eventType, String targetName, int amount, Block blockContext) {
        checkTrackers(player, eventType, targetName, amount, blockContext, player.getInventory().getItemInMainHand(), null);
    }

    private void checkTrackers(Player player, String eventType, String targetName, int amount, Block blockContext, ItemStack activeTool, Boolean overrideFullyGrown) {
        List<String> applicableTrackerIds = eventTrackerCache.get(eventType);
        if (applicableTrackerIds == null || applicableTrackerIds.isEmpty()) return;

        // Only track non-armor tools in the single active hand (prevents off-hand dual-wield and 6-piece held-armor exploits)
        if (activeTool != null && !activeTool.getType().isAir() && !isArmorItem(activeTool.getType())) {
            checkSingleItem(activeTool, applicableTrackerIds, targetName, amount, blockContext, overrideFullyGrown);
        }
        // Only track armor pieces when actually worn in armor slots
        for (ItemStack armor : player.getInventory().getArmorContents()) {
            checkSingleItem(armor, applicableTrackerIds, targetName, amount, blockContext, overrideFullyGrown);
        }
    }

    private void checkSingleItem(ItemStack item, List<String> possibleIds, String targetName, int amount, Block blockContext) {
        checkSingleItem(item, possibleIds, targetName, amount, blockContext, null);
    }

    private void checkSingleItem(ItemStack item, List<String> possibleIds, String targetName, int amount, Block blockContext, Boolean overrideFullyGrown) {
        if (item == null || item.getType() == Material.AIR) return;

        if (!wildCardMaterialActive && !monitoredMaterials.contains(item.getType())) {
            return;
        }

        if (!item.hasItemMeta()) return;

        for (String id : possibleIds) {
            if (!ItemUtil.hasTracker(item, id)) continue;

            YamlConfiguration config = plugin.getTrackerManager().getTrackerConfig(id);
            if (config == null) continue;

            if (!isAllowed(item.getType().name(), config.getStringList("allowed-items"))) continue;
            if (targetName != null && !isAllowed(targetName, config.getStringList("allowed-targets"))) continue;

            if (config.getBoolean("only-fully-grown", false)) {
                if (overrideFullyGrown != null) {
                    if (!overrideFullyGrown) continue;
                } else if (blockContext != null) {
                    Material type = blockContext.getType();
                    boolean isVerticalCrop = type == Material.SUGAR_CANE || type == Material.CACTUS ||
                            type == Material.BAMBOO || type == Material.KELP ||
                            type == Material.KELP_PLANT;

                    if (!isVerticalCrop && blockContext.getBlockData() instanceof Ageable ageable) {
                        if (ageable.getAge() != ageable.getMaximumAge()) continue;
                    }
                }
            }

            ItemUtil.increaseTracker(item, id, amount);
            ItemUtil.updateItemLore(item, id, config.getString("lore-format"));
        }
    }

    private static final Map<Material, Integer> MAX_HEIGHTS = Map.of(
            Material.SUGAR_CANE, 3,
            Material.CACTUS, 3,
            Material.BAMBOO, 16,
            Material.KELP, 26,
            Material.KELP_PLANT, 26
    );

    private int countBrokenFrom(Block start) {
        Material type = start.getType();

        // fallback
        int maxHeight = MAX_HEIGHTS.getOrDefault(type, Integer.MAX_VALUE);

        // only top block
        if (start.getRelative(0, 1, 0).getType() != type) {
            return 1;
        }

        int count = 1;
        Block up = start.getRelative(0, 1, 0);

        while (up.getType() == type && count < maxHeight) {
            count++;
            up = up.getRelative(0, 1, 0);
        }

        return count;
    }

    private int getMaxCrafts(CraftingInventory inv, Recipe recipe) {
        ItemStack[] matrix = inv.getMatrix();

        int max = Integer.MAX_VALUE;

        for (ItemStack item : matrix) {
            if (item == null || item.getType().isAir()) continue;
            max = Math.min(max, item.getAmount());
        }

        return max == Integer.MAX_VALUE ? 1 : max;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent e) {
        if (e.getClickedInventory() == null || e.getClickedInventory().getType() != InventoryType.PLAYER) return;
        if (e.getSlotType() == InventoryType.SlotType.RESULT || e.getSlotType() == InventoryType.SlotType.CRAFTING) return;
        if (e.getCursor() == null || e.getCurrentItem() == null) return;
        if (e.getCursor().getType() == Material.AIR || e.getCurrentItem().getType() == Material.AIR) return;

        ItemStack cursor = e.getCursor();
        ItemStack current = e.getCurrentItem();

        if (!(e.getWhoClicked() instanceof Player player)) return;

        if (!cursor.hasItemMeta()) return;

        if (plugin.getTrackerManager().isTrackerRemover(cursor)) {
            if (current.getAmount() != 1) return;
            e.setCancelled(true);

            boolean removedAny = removeAllTrackersFromItem(current, player);

            if (!removedAny) {
                player.sendMessage(plugin.getConfigManager().getPrefix() +
                        plugin.getConfigManager().getMessage("no_trackers_to_remove"));
                return;
            }

            cursor.setAmount(cursor.getAmount() - 1);
            e.setCurrentItem(current); // Explicitly set item back to fix slot desync

            player.sendMessage(plugin.getConfigManager().getPrefix() +
                    plugin.getConfigManager().getMessage("tracker_remover_used"));
            playApplicationEffects(player);

            // Force inventory update to fix client desyncs
            Bukkit.getScheduler().runTask(plugin, player::updateInventory);
            return;
        }

        if (!cursor.getItemMeta().getPersistentDataContainer().has(plugin.getTrackerManager().TRACKER_ID_KEY, PersistentDataType.STRING)) {
            return;
        }

        if (current.getAmount() != 1) {
            player.sendMessage(plugin.getConfigManager().getPrefix() +
                    plugin.getConfigManager().getMessage("invalid_item_type"));
            e.setCancelled(true);
            return;
        }

        if (current.hasItemMeta()) {
            var targetPdc = current.getItemMeta().getPersistentDataContainer();
            if (targetPdc.has(plugin.getTrackerManager().TRACKER_ID_KEY, PersistentDataType.STRING)
                    || plugin.getTrackerManager().isTrackerRemover(current)) {
                return;
            }
        }

        String trackerId = cursor.getItemMeta().getPersistentDataContainer().get(plugin.getTrackerManager().TRACKER_ID_KEY, PersistentDataType.STRING);
        YamlConfiguration config = plugin.getTrackerManager().getTrackerConfig(trackerId);

        if (config == null) {
            player.sendMessage(plugin.getConfigManager().getMessage("invalid_tracker"));
            return;
        }

        if (!isAllowed(current.getType().name(), config.getStringList("allowed-items"))) {
            player.sendMessage(plugin.getConfigManager().getPrefix() +
                    plugin.getConfigManager().getMessage("invalid_item_type"));
            return;
        }

        if (ItemUtil.hasTracker(current, trackerId)) {
            player.sendMessage(plugin.getConfigManager().getPrefix() +
                    plugin.getConfigManager().getMessage("tracker_already_applied"));
            return;
        }

        int initialValue = 0;
        String trackerType = config.getString("type", "");
        if ("CUSTOM_TAGS_OWNED".equalsIgnoreCase(trackerType)) {
            initialValue = countCustomTagsOwned(player);
        }

        ItemMeta toolMeta = current.getItemMeta();
        toolMeta.getPersistentDataContainer().set(ItemUtil.statKey(trackerId), PersistentDataType.INTEGER, initialValue);
        current.setItemMeta(toolMeta);

        ItemUtil.updateItemLore(current, trackerId, config.getString("lore-format"));

        e.setCancelled(true);
        cursor.setAmount(cursor.getAmount() - 1);
        e.setCurrentItem(current); // Explicitly set item back to fix slot desync

        player.sendMessage(plugin.getConfigManager().getPrefix() +
                plugin.getConfigManager().getMessage("tracker_applied"));

        playApplicationEffects(player);

        // Force inventory update to fix client desyncs in armor slots
        Bukkit.getScheduler().runTask(plugin, player::updateInventory);
    }

    private boolean removeAllTrackersFromItem(ItemStack item, Player player) {
        boolean removed = false;

        for (String id : new HashSet<>(plugin.getTrackerManager().getTrackerIds())) {
            if (!ItemUtil.hasTracker(item, id)) continue;

            YamlConfiguration config = plugin.getTrackerManager().getTrackerConfig(id);
            if (config == null) continue;

            if (!ItemUtil.isLegacyConverted(item, id)) {
                ItemStack returnedTracker = plugin.getTrackerManager().getTrackerItem(id);
                if (returnedTracker != null) {
                    HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(returnedTracker);
                    leftovers.values().forEach(leftover ->
                            player.getWorld().dropItemNaturally(player.getLocation(), leftover)
                    );
                }
            }

            ItemUtil.removeTracker(item, id, config.getString("lore-format"));
            removed = true;
        }

        return removed;
    }

    private Sound resolveSound(String rawName) {
        if (rawName == null || rawName.isBlank()) return Sound.ENTITY_PLAYER_LEVELUP;
        String trimmed = rawName.trim().toLowerCase(Locale.ROOT);
        NamespacedKey direct = NamespacedKey.fromString(trimmed);
        if (direct != null) {
            Sound s = Registry.SOUNDS.get(direct);
            if (s != null) return s;
        }
        String dotted = trimmed.replace('_', '.');
        Sound byDot = Registry.SOUNDS.get(NamespacedKey.minecraft(dotted));
        if (byDot != null) return byDot;
        for (Sound s : Registry.SOUNDS) {
            if (s.getKey().getKey().replace('.', '_').equalsIgnoreCase(trimmed)) {
                return s;
            }
        }
        return Sound.ENTITY_PLAYER_LEVELUP;
    }

    private void playApplicationEffects(Player player) {
        if (plugin.getConfig().getBoolean("application-effects.sound.enabled", true)) {
            try {
                String soundName = plugin.getConfig().getString("application-effects.sound.type", "ENTITY_PLAYER_LEVELUP");
                float volume = (float) plugin.getConfig().getDouble("application-effects.sound.volume", 1.0);
                float pitch = (float) plugin.getConfig().getDouble("application-effects.sound.pitch", 1.0);
                Sound sound = resolveSound(soundName);
                if (sound != null) {
                    player.playSound(player.getLocation(), sound, volume, pitch);
                }
            } catch (Exception ignored) {}
        }

        if (plugin.getConfig().getBoolean("application-effects.particle.enabled", true)) {
            try {
                String particleName = plugin.getConfig().getString("application-effects.particle.type", "HAPPY_VILLAGER");
                int count = plugin.getConfig().getInt("application-effects.particle.count", 15);
                player.spawnParticle(org.bukkit.Particle.valueOf(particleName.toUpperCase()), player.getLocation().add(0, 1, 0), count, 0.5, 0.5, 0.5, 0);
            } catch (Exception ignored) {}
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBowShoot(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player player) {
            checkTrackers(player, "SHOOT_BOW", null, 1, null, e.getBow(), null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSneakMove(PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();

        if (to == null || (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ())) {
            return;
        }

        if (e.getPlayer().isSneaking()) {
            checkTrackers(e.getPlayer(), "MOVE", null, 1, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeadshotAttempt(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof org.bukkit.entity.Projectile)) return;
        org.bukkit.entity.Projectile projectile = (org.bukkit.entity.Projectile) e.getDamager();

        if (!(projectile.getShooter() instanceof Player)) return;
        Player shooter = (Player) projectile.getShooter();

        if (!(e.getEntity() instanceof org.bukkit.entity.LivingEntity)) return;
        org.bukkit.entity.LivingEntity victim = (org.bukkit.entity.LivingEntity) e.getEntity();

        double projectileY = projectile.getLocation().getY();
        double eyeY = victim.getEyeLocation().getY();

        if (projectileY > (eyeY - 0.25) && projectileY < (eyeY + 0.5)) {
            if (projectile instanceof Trident trident) {
                List<String> trackerIds = eventTrackerCache.get("HEADSHOT");

                if (trackerIds != null && !trackerIds.isEmpty()) {
                    ItemStack tridentItem = trident.getItem();

                    checkSingleItem(
                            tridentItem,
                            trackerIds,
                            victim.getType().name(),
                            1,
                            null
                    );

                    // Ensures the modified tracker is retained when picked up
                    // or returned through Loyalty.
                    trident.setItem(tridentItem);
                }
            } else {
                checkTrackers(shooter, "HEADSHOT", victim.getType().name(), 1, null);
            }
        }
    }

    @EventHandler
    public void onVote(VotifierEvent e) {
        org.bukkit.entity.Player player = org.bukkit.Bukkit.getPlayer(e.getVote().getUsername());
        if (player != null && player.isOnline()) {
            checkTrackers(player, "VOTE", null, 1, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent e) {
        if (e.getPlayer().getGameMode() == GameMode.CREATIVE) return;

        Block block = e.getBlock();
        Material type = block.getType();

        int amount = 1;

        if (MAX_HEIGHTS.containsKey(type)) {
            amount = countBrokenFrom(block);
        }

        checkTrackers(e.getPlayer(), "BLOCK_BREAK", type.name(), amount, block);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteractBlock(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getClickedBlock() == null) return;

        Player player = e.getPlayer();
        Block block = e.getClickedBlock();
        Material type = block.getType();

        if (type == Material.SWEET_BERRY_BUSH) {
            if (!(block.getBlockData() instanceof Ageable ageable)) return;
            int beforeAge = ageable.getAge();
            if (beforeAge < 2) return;
            boolean wasFullyGrown = beforeAge == ageable.getMaximumAge();
            Location loc = block.getLocation();

            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                Block now = loc.getBlock();
                if (now.getType() != Material.SWEET_BERRY_BUSH) return;
                if (!(now.getBlockData() instanceof Ageable after)) return;
                if (after.getAge() < beforeAge) {
                    checkTrackers(player, "BLOCK_BREAK", type.name(), 1, null,
                            player.getInventory().getItemInMainHand(), wasFullyGrown);
                }
            });
        } else if (type == Material.CAVE_VINES || type == Material.CAVE_VINES_PLANT) {
            if (!(block.getBlockData() instanceof CaveVinesPlant cvp) || !cvp.isBerries()) return;
            Location loc = block.getLocation();

            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                Block now = loc.getBlock();
                if (now.getType() != Material.CAVE_VINES && now.getType() != Material.CAVE_VINES_PLANT) return;
                if (now.getBlockData() instanceof CaveVinesPlant after && !after.isBerries()) {
                    checkTrackers(player, "BLOCK_BREAK", type.name(), 1, null,
                            player.getInventory().getItemInMainHand(), true);
                }
            });
        } else if (type == Material.CAKE || type.name().endsWith("CANDLE_CAKE")) {
            if (!(block.getBlockData() instanceof org.bukkit.block.data.type.Cake cake)) return;

            int bitesBefore = cake.getBites();
            Location loc = block.getLocation();

            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                Block now = loc.getBlock();
                if (!(now.getBlockData() instanceof org.bukkit.block.data.type.Cake newCake)) {
                    checkTrackers(player, "ITEM_CONSUME", "CAKE", 1, now);
                    return;
                }

                int bitesAfter = newCake.getBites();
                int eaten = bitesAfter - bitesBefore;

                if (eaten > 0) {
                    checkTrackers(player, "ITEM_CONSUME", "CAKE", eaten, now);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityDeath(EntityDeathEvent e) {
        if (e.getEntity().getKiller() == null) return;
        Player killer = e.getEntity().getKiller();
        if (e.getEntity() instanceof Player victim) {
            checkTrackers(killer, "PLAYER_KILL", victim.getType().name(), 1, null);
            if (!victim.getUniqueId().equals(killer.getUniqueId())) {
                String plainDisplayName = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                        .plainText()
                        .serialize(victim.displayName());
                checkBugPlayerKillTrackers(killer, victim.getName(), plainDisplayName);
            }
        } else {
            checkTrackers(killer, "MOB_KILL", e.getEntity().getType().name(), 1, null);
            checkTrackers(killer, "BUG_KILL", e.getEntity().getType().name(), 1, null);
        }
    }

    private void checkBugPlayerKillTrackers(Player killer, String victimName, String victimDisplayName) {
        if ((victimName == null || victimName.isEmpty()) && (victimDisplayName == null || victimDisplayName.isEmpty())) return;
        List<String> bugTrackerIds = eventTrackerCache.get("BUG_KILL");
        if (bugTrackerIds == null || bugTrackerIds.isEmpty()) return;

        List<String> matchingIds = null;
        for (String id : bugTrackerIds) {
            YamlConfiguration config = plugin.getTrackerManager().getTrackerConfig(id);
            if (config == null) continue;
            if (matchesBugPlayerName(victimName, config) || matchesBugPlayerName(victimDisplayName, config)) {
                if (matchingIds == null) matchingIds = new ArrayList<>();
                matchingIds.add(id);
            }
        }
        if (matchingIds == null || matchingIds.isEmpty()) return;

        ItemStack activeTool = killer.getInventory().getItemInMainHand();
        if (activeTool != null && !activeTool.getType().isAir() && !isArmorItem(activeTool.getType())) {
            checkSingleItem(activeTool, matchingIds, null, 1, null, null);
        }
        for (ItemStack armor : killer.getInventory().getArmorContents()) {
            checkSingleItem(armor, matchingIds, null, 1, null, null);
        }
    }

    static boolean matchesBugPlayerName(String playerName, YamlConfiguration config) {
        if (playerName == null || playerName.isEmpty()) return false;
        String lower = playerName.toLowerCase(Locale.ROOT);

        List<String> substringKeywords = config.getStringList("player-name-keywords");
        for (String kw : substringKeywords) {
            if (kw != null && !kw.isEmpty() && lower.contains(kw.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }

        List<String> wordKeywords = config.getStringList("player-name-word-keywords");
        if (!wordKeywords.isEmpty()) {
            // Split on underscores, digits, and CamelCase boundaries (e.g. "HachiiBee" -> ["hachii", "bee"])
            String spaced = playerName.replaceAll("([a-z])([A-Z])", "$1 $2")
                    .replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2")
                    .replaceAll("[^A-Za-z]+", " ")
                    .trim();
            String[] tokens = spaced.isEmpty() ? new String[0] : spaced.toLowerCase(Locale.ROOT).split("\\s+");

            for (String kw : wordKeywords) {
                if (kw == null || kw.isEmpty()) continue;
                String lowerKw = kw.toLowerCase(Locale.ROOT);
                for (String token : tokens) {
                    if (token.equals(lowerKw) || token.equals(lowerKw + "s") || token.equals(lowerKw + "z")) {
                        return true;
                    }
                }
                // Also match lowercase "bee" (e.g. hachiibee, beekeeper, beegirl) while skipping beef/beer/been/beet
                if (lowerKw.equals("bee")) {
                    int idx = lower.indexOf("bee");
                    while (idx >= 0) {
                        int after = idx + 3;
                        if (after >= lower.length()) return true;
                        char next = lower.charAt(after);
                        if (next != 'f' && next != 'r' && next != 'n' && next != 't') {
                            return true;
                        }
                        idx = lower.indexOf("bee", idx + 1);
                    }
                }
            }
        }

        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageDealt(EntityDamageByEntityEvent e) {
        if (e.getFinalDamage() <= 0) return;

        Player player = null;
        if (e.getDamager() instanceof Player directPlayer) {
            player = directPlayer;
        } else if (e.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            player = shooter;
        }

        if (player == null) return;

        int damage = (int) Math.round(e.getFinalDamage());
        checkTrackers(player, "DAMAGE_DEALT", e.getEntity().getType().name(), damage, null);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onJump(PlayerJumpEvent e) {
        checkTrackers(e.getPlayer(), "JUMP", null, 1, null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrade(PlayerTradeEvent e) {
        checkTrackers(e.getPlayer(), "VILLAGER_TRADE", null, 1, null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent e) {
        if (e.getPlayer().getGameMode() != GameMode.CREATIVE)
            checkTrackers(e.getPlayer(), "BLOCK_PLACE", e.getBlock().getType().name(), 1, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onProjectileHit(ProjectileHitEvent e) {
        if (e.getHitEntity() == null && e.getHitBlock() == null) return;
        if (e.getEntity().getShooter() instanceof Player) {
            Player p = (Player) e.getEntity().getShooter();
            checkTrackers(p, "PROJECTILE_HIT", null, 1, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            ItemStack rod = (e.getHand() == EquipmentSlot.OFF_HAND)
                    ? e.getPlayer().getInventory().getItemInOffHand()
                    : e.getPlayer().getInventory().getItemInMainHand();
            checkTrackers(e.getPlayer(), "FISH_CAUGHT", null, 1, null, rod, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        ItemStack active = (e.getHand() == EquipmentSlot.OFF_HAND)
                ? e.getPlayer().getInventory().getItemInOffHand()
                : e.getPlayer().getInventory().getItemInMainHand();
        checkTrackers(e.getPlayer(), "ITEM_CONSUME", e.getItem().getType().name(), 1, null, active, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onExpChange(PlayerExpChangeEvent e) {
        if (e.getAmount() > 0)
            checkTrackers(e.getPlayer(), "XP_COLLECTED", null, e.getAmount(), null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        if (e.getFinalDamage() <= 0) return;

        Player player = (Player) e.getEntity();
        int damage = (int) Math.round(e.getFinalDamage());
        checkTrackers(player, "FALL_DAMAGE", null, damage, null);
    }

    private int getAvailableSpaceFor(Player player, ItemStack result) {
        int maxStack = Math.max(1, result.getMaxStackSize());
        int space = 0;
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot == null || slot.getType().isAir()) {
                space += maxStack;
            } else if (slot.isSimilar(result) && slot.getAmount() < maxStack) {
                space += (maxStack - slot.getAmount());
            }
        }
        return space;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getAction() == InventoryAction.NOTHING) return;

        ItemStack result = event.getRecipe().getResult();
        if (result == null || result.getType().isAir()) return;

        String targetName = result.getType().name();
        int perCraftAmount = result.getAmount();
        if (perCraftAmount <= 0) return;

        CraftingInventory inv = event.getInventory();
        int crafts;

        if (event.isShiftClick()) {
            int maxByIngredients = getMaxCrafts(inv, event.getRecipe());
            int availableSpace = getAvailableSpaceFor(player, result);
            int maxBySpace = availableSpace / perCraftAmount;
            crafts = Math.min(maxByIngredients, maxBySpace);
            if (crafts <= 0) return;
        } else {
            ClickType click = event.getClick();
            if (click == ClickType.NUMBER_KEY) {
                ItemStack hotbarItem = player.getInventory().getItem(event.getHotbarButton());
                if (hotbarItem != null && !hotbarItem.getType().isAir()) return;
            } else if (click == ClickType.SWAP_OFFHAND) {
                ItemStack offhand = player.getInventory().getItemInOffHand();
                if (offhand != null && !offhand.getType().isAir()) return;
            } else if (click != ClickType.DROP && click != ClickType.CONTROL_DROP) {
                ItemStack cursor = event.getCursor();
                if (cursor != null && !cursor.getType().isAir()) {
                    if (!cursor.isSimilar(result) || cursor.getAmount() + perCraftAmount > cursor.getMaxStackSize()) {
                        return;
                    }
                }
            }
            crafts = 1;
        }

        int totalAmount = perCraftAmount * crafts;
        if (totalAmount > 0) {
            checkTrackers(player, "CRAFT_ITEM", targetName, totalAmount, null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSnowballThrow(ProjectileLaunchEvent e) {
        if (!(e.getEntity() instanceof Snowball snowball)) return;
        if (!(snowball.getShooter() instanceof Player player)) return;

        checkTrackers(player, "SNOWBALL_THROW", Material.SNOWBALL.name(), 1, null);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent e) {
        List<String> tagTrackers = eventTrackerCache.get("CUSTOM_TAGS_OWNED");
        if (tagTrackers == null || tagTrackers.isEmpty()) return;

        Player player = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                syncCustomTagsForPlayer(player);
            }
        }, 10L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onArmorChange(PlayerArmorChangeEvent e) {
        List<String> tagTrackers = eventTrackerCache.get("CUSTOM_TAGS_OWNED");
        if (tagTrackers == null || tagTrackers.isEmpty()) return;

        ItemStack item = e.getNewItem();
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return;
        if (!hasAnyTracker(item, tagTrackers)) return;

        Player player = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                syncCustomTagsForPlayer(player);
            }
        });
    }

    public void syncCustomTagsForPlayer(Player player) {
        if (player == null || !player.isOnline()) return;
        List<String> tagTrackers = eventTrackerCache.get("CUSTOM_TAGS_OWNED");
        if (tagTrackers == null || tagTrackers.isEmpty()) return;

        // Quick scan before computing custom tag count so players without this tracker do zero extra work
        boolean foundAny = false;
        ItemStack[] armor = player.getInventory().getArmorContents();
        for (ItemStack it : armor) {
            if (hasAnyTracker(it, tagTrackers)) { foundAny = true; break; }
        }
        ItemStack[] storage = player.getInventory().getStorageContents();
        if (!foundAny) {
            for (ItemStack it : storage) {
                if (hasAnyTracker(it, tagTrackers)) { foundAny = true; break; }
            }
        }
        ItemStack offhand = player.getInventory().getItemInOffHand();
        if (!foundAny && hasAnyTracker(offhand, tagTrackers)) {
            foundAny = true;
        }
        if (!foundAny) return;

        int owned = countCustomTagsOwned(player);
        boolean changed = false;

        for (int i = 0; i < armor.length; i++) {
            if (applyFixedStat(armor[i], tagTrackers, owned)) {
                changed = true;
            }
        }
        if (changed) {
            player.getInventory().setArmorContents(armor);
        }

        for (int i = 0; i < storage.length; i++) {
            if (applyFixedStat(storage[i], tagTrackers, owned)) {
                player.getInventory().setItem(i, storage[i]);
            }
        }
        if (applyFixedStat(offhand, tagTrackers, owned)) {
            player.getInventory().setItemInOffHand(offhand);
        }
    }

    private boolean hasAnyTracker(ItemStack item, List<String> trackerIds) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        for (String id : trackerIds) {
            if (ItemUtil.hasTracker(item, id)) return true;
        }
        return false;
    }

    private boolean applyFixedStat(ItemStack item, List<String> trackerIds, int value) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        boolean updated = false;
        for (String id : trackerIds) {
            if (!ItemUtil.hasTracker(item, id)) continue;
            YamlConfiguration config = plugin.getTrackerManager().getTrackerConfig(id);
            if (config == null) continue;
            if (!isAllowed(item.getType().name(), config.getStringList("allowed-items"))) continue;
            if (ItemUtil.setTrackerStat(item, id, value)) {
                ItemUtil.updateItemLore(item, id, config.getString("lore-format"));
                updated = true;
            }
        }
        return updated;
    }

    public int countCustomTagsOwned(Player player) {
        if (player == null) return 0;

        org.bukkit.plugin.Plugin tagsPlugin = Bukkit.getPluginManager().getPlugin("EvergreenTags");
        if (tagsPlugin == null || !tagsPlugin.isEnabled()) {
            tagsPlugin = Bukkit.getPluginManager().getPlugin("PerchTags");
        }
        if (tagsPlugin == null || !tagsPlugin.isEnabled()) return 0;

        try {
            Object tagManager = tagsPlugin.getClass().getMethod("getTagManager").invoke(tagsPlugin);
            if (tagManager == null) return 0;

            @SuppressWarnings("unchecked")
            Map<String, List<?>> categories = (Map<String, List<?>>) tagManager.getClass().getMethod("getCategories").invoke(tagManager);
            if (categories == null || categories.isEmpty()) return 0;

            // Collect all Tag entries from any category whose tags use the 'custom.' permission prefix
            List<String> customTagBasePerms = new ArrayList<>();
            for (List<?> tags : categories.values()) {
                if (tags == null) continue;
                for (Object tag : tags) {
                    if (tag == null) continue;
                    String perm = String.valueOf(tag.getClass().getMethod("getPermission").invoke(tag));
                    if (perm == null) continue;
                    String basePerm = perm.split(":")[0].toLowerCase(Locale.ROOT);
                    if (basePerm.startsWith("custom.")) {
                        customTagBasePerms.add(basePerm);
                    }
                }
            }
            if (customTagBasePerms.isEmpty()) return 0;

            // Prefer explicit LuckPerms nodes (ignoring '*' / 'custom.*' wildcards so OPs/staff only count their actual custom tags)
            Set<String> explicitCustomPerms = readExplicitCustomPermsFromLuckPerms(player.getUniqueId());
            if (explicitCustomPerms != null) {
                int count = 0;
                for (String basePerm : customTagBasePerms) {
                    if (explicitCustomPerms.contains(basePerm)) {
                        count++;
                    }
                }
                return count;
            }

            // Fallback when LuckPerms is unavailable
            if (player.isOp()) return 0;
            int count = 0;
            for (String basePerm : customTagBasePerms) {
                if (player.hasPermission(basePerm)) {
                    count++;
                }
            }
            return count;
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed to count custom tags for " + player.getName() + ": " + t.getMessage());
            return 0;
        }
    }

    private Set<String> readExplicitCustomPermsFromLuckPerms(UUID uuid) {
        if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) return null;
        try {
            LuckPerms lp = LuckPermsProvider.get();
            User user = lp.getUserManager().getUser(uuid);
            if (user == null) return null;

            Set<String> owned = new HashSet<>();
            for (Node node : user.resolveInheritedNodes(QueryOptions.nonContextual())) {
                if (node.getType() != NodeType.PERMISSION) continue;
                if (!node.getValue() || node.hasExpired()) continue;
                String key = ((PermissionNode) node).getPermission().toLowerCase(Locale.ROOT);
                if (key.startsWith("custom.") && !key.equals("custom.*")) {
                    owned.add(key);
                }
            }
            return owned;
        } catch (Throwable ignored) {
            return null;
        }
    }


}
