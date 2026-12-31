package me.perch.util;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class ItemUtil {

    private static final NumberFormat COMMA_FORMAT = NumberFormat.getNumberInstance(Locale.US);

    public static NamespacedKey statKey(String trackerId) {
        return new NamespacedKey("perchtrackers", "tracker_stat_" + trackerId.toLowerCase(Locale.ROOT));
    }

    public static NamespacedKey legacyConvertedKey(String trackerId) {
        return new NamespacedKey("perchtrackers", "legacy_converted_" + trackerId.toLowerCase(Locale.ROOT));
    }

    public static boolean isLegacyConverted(ItemStack item, String trackerId) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(legacyConvertedKey(trackerId), PersistentDataType.BYTE);
    }

    public static boolean hasTracker(ItemStack item, String trackerId) {
        if (item == null || !item.hasItemMeta()) return false;
        NamespacedKey key = statKey(trackerId);
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.INTEGER);
    }

    public static int getTrackerStat(ItemStack item, String trackerId) {
        if (item == null || !item.hasItemMeta()) return 0;
        NamespacedKey key = statKey(trackerId);
        return item.getItemMeta().getPersistentDataContainer().getOrDefault(key, PersistentDataType.INTEGER, 0);
    }

    public static void incrementTracker(ItemStack item, String trackerId) {
        increaseTracker(item, trackerId, 1);
    }

    public static void increaseTracker(ItemStack item, String trackerId, int amount) {
        if (item == null || !item.hasItemMeta()) return;

        NamespacedKey key = statKey(trackerId);
        ItemMeta meta = item.getItemMeta();

        int current = meta.getPersistentDataContainer().getOrDefault(key, PersistentDataType.INTEGER, 0);
        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, current + amount);

        item.setItemMeta(meta);
    }

    public static boolean setTrackerStat(ItemStack item, String trackerId, int value) {
        if (item == null || !item.hasItemMeta()) return false;

        NamespacedKey key = statKey(trackerId);
        ItemMeta meta = item.getItemMeta();

        int current = meta.getPersistentDataContainer().getOrDefault(key, PersistentDataType.INTEGER, Integer.MIN_VALUE);
        if (current == value) return false;

        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, value);
        item.setItemMeta(meta);
        return true;
    }

    private static Pattern buildTrackerLinePattern(String loreFormatRaw) {
        if (loreFormatRaw == null || loreFormatRaw.isEmpty()) return null;
        String[] parts = loreFormatRaw.split("\\{count_commas\\}", -1);
        if (parts.length < 2) {
            String colorized = ColorUtil.colorize(loreFormatRaw);
            if (colorized.isEmpty()) return null;
            return Pattern.compile("^" + Pattern.quote(colorized) + "$");
        }
        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                regex.append(Pattern.quote(ColorUtil.colorize(parts[i])));
            }
            if (i < parts.length - 1) {
                regex.append("-?[0-9,]+");
            }
        }
        regex.append("$");
        return Pattern.compile(regex.toString());
    }

    public static void removeTracker(ItemStack item, String trackerId, String loreFormatRaw) {
        if (item == null || !item.hasItemMeta()) return;

        ItemMeta meta = item.getItemMeta();
        NamespacedKey key = statKey(trackerId);

        meta.getPersistentDataContainer().remove(key);
        meta.getPersistentDataContainer().remove(legacyConvertedKey(trackerId));

        if (meta.hasLore() && meta.getLore() != null) {
            Pattern linePattern = buildTrackerLinePattern(loreFormatRaw);
            if (linePattern != null) {
                List<String> lore = new ArrayList<>(meta.getLore());
                lore.removeIf(line -> line != null && linePattern.matcher(line).matches());
                meta.setLore(lore);
            }
        }

        item.setItemMeta(meta);
    }

    public static void updateItemLore(ItemStack item, String trackerId, String loreFormat) {
        if (item == null || !item.hasItemMeta() || loreFormat == null || loreFormat.isEmpty()) return;

        ItemMeta meta = item.getItemMeta();
        List<String> lore = meta.hasLore() && meta.getLore() != null
                ? new ArrayList<>(meta.getLore())
                : new ArrayList<>();
        int count = getTrackerStat(item, trackerId);

        String countFormatted = COMMA_FORMAT.format(count);
        String finalLine = ColorUtil.colorize(loreFormat.replace("{count_commas}", countFormatted));

        Pattern linePattern = buildTrackerLinePattern(loreFormat);
        int replaceIdx = -1;
        if (linePattern != null) {
            for (int i = 0; i < lore.size(); i++) {
                String line = lore.get(i);
                if (line != null && linePattern.matcher(line).matches()) {
                    if (replaceIdx == -1) {
                        replaceIdx = i;
                    }
                }
            }
            lore.removeIf(line -> line != null && linePattern.matcher(line).matches());
        }

        if (replaceIdx >= 0 && replaceIdx <= lore.size()) {
            lore.add(replaceIdx, finalLine);
        } else {
            lore.add(finalLine);
        }

        meta.setLore(lore);
        item.setItemMeta(meta);
    }
}