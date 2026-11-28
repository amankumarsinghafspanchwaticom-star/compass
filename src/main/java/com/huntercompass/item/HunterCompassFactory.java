package com.huntercompass.item;

import com.huntercompass.HunterCompassPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.UUID;

public final class HunterCompassFactory {

    private final HunterCompassPlugin plugin;
    private final NamespacedKey compassKey;
    private final NamespacedKey compassUidKey;
    private final NamespacedKey heartKey;

    public HunterCompassFactory(HunterCompassPlugin plugin) {
        this.plugin = plugin;
        this.compassKey = new NamespacedKey(plugin, "hunter_compass");
        this.compassUidKey = new NamespacedKey(plugin, "hunter_compass_uid");
        this.heartKey = new NamespacedKey(plugin, "stolen_heart");
    }

    public ItemStack createHunterCompass() {
        ItemStack compass = new ItemStack(Material.COMPASS, 1);
        ItemMeta meta = compass.getItemMeta();
        if (meta == null) {
            return compass;
        }

        String rawName = plugin.getConfig().getString(
                "compass.name",
                "<gradient:#B3001B:#FF4D4D><bold>HUNTER COMPASS</bold></gradient>"
        );
        meta.displayName(plugin.parse(rawName).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));

        List<String> loreRaw = plugin.getConfig().getStringList("compass.lore");
        if (!loreRaw.isEmpty()) {
            List<Component> lore = loreRaw.stream()
                    .map(line -> plugin.parse(line).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
                    .toList();
            meta.lore(lore);
        }

        if (plugin.getConfig().getBoolean("compass.enchantment-glint", true)) {
            meta.setEnchantmentGlintOverride(true);
        }

        if (meta instanceof CompassMeta cm) {
            cm.setLodestoneTracked(false);
        }

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(compassKey, PersistentDataType.BYTE, (byte) 1);
        pdc.set(compassUidKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        compass.setItemMeta(meta);
        return compass;
    }

    public boolean isHunterCompass(ItemStack item) {
        if (item == null || item.getType() != Material.COMPASS || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(compassKey, PersistentDataType.BYTE);
    }

    public String getOrAssignUid(ItemStack compass) {
        if (!isHunterCompass(compass)) {
            return null;
        }
        ItemMeta meta = compass.getItemMeta();
        if (meta == null) {
            return null;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String uid = pdc.get(compassUidKey, PersistentDataType.STRING);
        if (uid == null || uid.isBlank()) {
            uid = UUID.randomUUID().toString();
            pdc.set(compassUidKey, PersistentDataType.STRING, uid);
            compass.setItemMeta(meta);
        }
        return uid;
    }

    /**
     * Updates the Hunter Compass needle to point directly toward targetLocation
     * without displaying any distance or coordinates.
     */
    public void pointCompassTo(ItemStack compass, Location targetLocation) {
        if (!isHunterCompass(compass) || targetLocation == null || targetLocation.getWorld() == null) {
            return;
        }
        ItemMeta meta = compass.getItemMeta();
        if (meta instanceof CompassMeta cm) {
            cm.setLodestone(targetLocation);
            cm.setLodestoneTracked(false);
            compass.setItemMeta(cm);
        }
    }

    public void clearCompassTarget(ItemStack compass) {
        if (!isHunterCompass(compass)) {
            return;
        }
        ItemMeta meta = compass.getItemMeta();
        if (meta instanceof CompassMeta cm) {
            cm.setLodestone(null);
            cm.setLodestoneTracked(false);
            compass.setItemMeta(cm);
        }
    }

    public boolean playerHasCompass(Player player) {
        if (player == null) {
            return false;
        }
        for (ItemStack item : player.getInventory().getContents()) {
            if (isHunterCompass(item)) {
                return true;
            }
        }
        return isHunterCompass(player.getItemOnCursor());
    }

    public ItemStack findCompassInPlayer(Player player, String preferredUid) {
        if (player == null) {
            return null;
        }
        PlayerInventory inv = player.getInventory();
        ItemStack fallback = null;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (isHunterCompass(item)) {
                if (preferredUid == null || preferredUid.equals(getOrAssignUid(item))) {
                    return item;
                }
                if (fallback == null) {
                    fallback = item;
                }
            }
        }
        ItemStack off = inv.getItemInOffHand();
        if (isHunterCompass(off)) {
            if (preferredUid == null || preferredUid.equals(getOrAssignUid(off))) {
                return off;
            }
            if (fallback == null) {
                fallback = off;
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (isHunterCompass(cursor)) {
            if (preferredUid == null || preferredUid.equals(getOrAssignUid(cursor))) {
                return cursor;
            }
            if (fallback == null) {
                fallback = cursor;
            }
        }
        return fallback;
    }

    /**
     * Removes one Hunter Compass (matching preferredUid if found, else any Hunter Compass) from the player.
     */
    public boolean removeCompassFromPlayer(Player player, String preferredUid) {
        if (player == null) {
            return false;
        }
        PlayerInventory inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (isHunterCompass(item) && (preferredUid == null || preferredUid.equals(getOrAssignUid(item)))) {
                inv.setItem(i, null);
                return true;
            }
        }
        if (isHunterCompass(inv.getItemInOffHand())
                && (preferredUid == null || preferredUid.equals(getOrAssignUid(inv.getItemInOffHand())))) {
            inv.setItemInOffHand(null);
            return true;
        }
        if (isHunterCompass(player.getItemOnCursor())
                && (preferredUid == null || preferredUid.equals(getOrAssignUid(player.getItemOnCursor())))) {
            player.setItemOnCursor(null);
            return true;
        }
        // Fallback if UID changed
        if (preferredUid != null) {
            return removeCompassFromPlayer(player, null);
        }
        return false;
    }

    public ItemStack createStolenHeartItem() {
        String matName = plugin.getConfig().getString("heart-transfer.builtin.heart-item-material", "NETHER_STAR");
        Material mat = Material.matchMaterial(matName);
        if (mat == null || mat.isAir()) {
            mat = Material.NETHER_STAR;
        }
        ItemStack heart = new ItemStack(mat, 1);
        ItemMeta meta = heart.getItemMeta();
        if (meta == null) {
            return heart;
        }
        String rawName = plugin.getConfig().getString("heart-transfer.builtin.heart-item-name", "<red><bold>❤ Stolen Heart</bold></red>");
        meta.displayName(plugin.parse(rawName).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        List<String> loreRaw = plugin.getConfig().getStringList("heart-transfer.builtin.heart-item-lore");
        if (!loreRaw.isEmpty()) {
            meta.lore(loreRaw.stream()
                    .map(line -> plugin.parse(line).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
                    .toList());
        }
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(heartKey, PersistentDataType.BYTE, (byte) 1);
        heart.setItemMeta(meta);
        return heart;
    }

    public boolean isStolenHeart(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(heartKey, PersistentDataType.BYTE);
    }
}
