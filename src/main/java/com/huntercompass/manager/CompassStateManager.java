package com.huntercompass.manager;

import com.huntercompass.HunterCompassPlugin;
import com.huntercompass.item.HunterCompassFactory;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ShapedRecipe;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class CompassStateManager {

    private final HunterCompassPlugin plugin;
    private final HunterCompassFactory factory;
    private final File stateFile;
    private final NamespacedKey recipeKey;

    private boolean compassActive = false;
    private UUID currentWielderUuid = null;
    private String currentWielderName = "None";

    // Combat-log disconnect strike counter per player UUID
    private final Map<UUID, Integer> disconnectStrikes = new ConcurrentHashMap<>();
    // Pending compass removals / pending hearts if a hunter was offline when target died
    private final Set<UUID> pendingCompassRemovals = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> pendingHeartRewards = new ConcurrentHashMap<>();

    public CompassStateManager(HunterCompassPlugin plugin, HunterCompassFactory factory) {
        this.plugin = plugin;
        this.factory = factory;
        this.stateFile = new File(plugin.getDataFolder(), "state.yml");
        this.recipeKey = new NamespacedKey(plugin, "hunter_compass_recipe");
    }

    public NamespacedKey getRecipeKey() {
        return recipeKey;
    }

    public boolean isCompassActive() {
        return compassActive;
    }

    public UUID getCurrentWielderUuid() {
        return currentWielderUuid;
    }

    public String getCurrentWielderName() {
        return currentWielderName;
    }

    public int getDisconnectStrikes(UUID playerId) {
        return disconnectStrikes.getOrDefault(playerId, 0);
    }

    public int incrementDisconnectStrikes(UUID playerId) {
        int next = disconnectStrikes.getOrDefault(playerId, 0) + 1;
        disconnectStrikes.put(playerId, next);
        save();
        return next;
    }

    public void resetDisconnectStrikes(UUID playerId) {
        if (disconnectStrikes.remove(playerId) != null) {
            save();
        }
    }

    public void queueCompassRemoval(UUID hunterId) {
        pendingCompassRemovals.add(hunterId);
        save();
    }

    public boolean consumePendingCompassRemoval(UUID hunterId) {
        boolean removed = pendingCompassRemovals.remove(hunterId);
        if (removed) {
            save();
        }
        return removed;
    }

    public void queueHeartReward(UUID hunterId) {
        pendingHeartRewards.merge(hunterId, 1, Integer::sum);
        save();
    }

    public int consumePendingHeartRewards(UUID hunterId) {
        Integer count = pendingHeartRewards.remove(hunterId);
        if (count != null && count > 0) {
            save();
            return count;
        }
        return 0;
    }

    public void load() {
        disconnectStrikes.clear();
        pendingCompassRemovals.clear();
        pendingHeartRewards.clear();

        if (stateFile.exists()) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(stateFile);
            this.compassActive = yaml.getBoolean("compass-active", false);
            String u = yaml.getString("wielder-uuid", "");
            if (u != null && !u.isBlank()) {
                try {
                    this.currentWielderUuid = UUID.fromString(u);
                } catch (IllegalArgumentException ignored) {
                    this.currentWielderUuid = null;
                }
            }
            this.currentWielderName = yaml.getString("wielder-name", "None");

            ConfigurationSection strikesSec = yaml.getConfigurationSection("disconnect-strikes");
            if (strikesSec != null) {
                for (String key : strikesSec.getKeys(false)) {
                    try {
                        int val = strikesSec.getInt(key, 0);
                        if (val > 0) {
                            disconnectStrikes.put(UUID.fromString(key), val);
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }

            for (String raw : yaml.getStringList("pending-removals")) {
                try {
                    pendingCompassRemovals.add(UUID.fromString(raw));
                } catch (IllegalArgumentException ignored) {
                }
            }

            ConfigurationSection heartsSec = yaml.getConfigurationSection("pending-hearts");
            if (heartsSec != null) {
                for (String key : heartsSec.getKeys(false)) {
                    try {
                        int val = heartsSec.getInt(key, 0);
                        if (val > 0) {
                            pendingHeartRewards.put(UUID.fromString(key), val);
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        } else {
            save();
        }
        syncRecipeState();
    }

    public void save() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("compass-active", compassActive);
        yaml.set("wielder-uuid", currentWielderUuid != null ? currentWielderUuid.toString() : "");
        yaml.set("wielder-name", currentWielderName != null ? currentWielderName : "None");

        for (Map.Entry<UUID, Integer> e : disconnectStrikes.entrySet()) {
            if (e.getValue() > 0) {
                yaml.set("disconnect-strikes." + e.getKey(), e.getValue());
            }
        }
        List<String> removals = new ArrayList<>();
        for (UUID id : pendingCompassRemovals) {
            removals.add(id.toString());
        }
        yaml.set("pending-removals", removals);

        for (Map.Entry<UUID, Integer> e : pendingHeartRewards.entrySet()) {
            if (e.getValue() > 0) {
                yaml.set("pending-hearts." + e.getKey(), e.getValue());
            }
        }

        try {
            yaml.save(stateFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to save state.yml: " + e.getMessage());
        }
    }

    public void markClaimed(Player claimer, boolean fromCraft) {
        this.compassActive = true;
        if (claimer != null) {
            this.currentWielderUuid = claimer.getUniqueId();
            this.currentWielderName = claimer.getName();
        }
        save();
        syncRecipeState();

        if (!fromCraft && claimer != null) {
            broadcastWielder(claimer);
        }
    }

    public void updateWielder(Player newWielder) {
        if (newWielder == null) {
            return;
        }
        UUID id = newWielder.getUniqueId();
        boolean changed = !id.equals(this.currentWielderUuid);

        this.compassActive = true;
        this.currentWielderUuid = id;
        this.currentWielderName = newWielder.getName();
        save();
        syncRecipeState();

        if (changed) {
            broadcastWielder(newWielder);
        }
    }

    private void broadcastWielder(Player wielder) {
        if (!plugin.getConfig().getBoolean("compass.broadcast-wielder-changes", true)) {
            return;
        }
        String prefix = plugin.getConfig().getString("messages.prefix", "");
        String raw = plugin.getConfig().getString("messages.wielder-changed-broadcast", "")
                .replace("{player}", wielder.getName());
        Bukkit.broadcast(plugin.parse(prefix + raw));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.55f, 1.3f);
        }
    }

    public void markLostAndUnlock(String reason) {
        if (!this.compassActive) {
            return;
        }
        if (!plugin.getConfig().getBoolean("compass.unlock-on-lost", true)) {
            return;
        }
        this.compassActive = false;
        this.currentWielderUuid = null;
        this.currentWielderName = "None";
        save();
        syncRecipeState();

        if (plugin.getConfig().getBoolean("compass.broadcast-on-unlock", true)) {
            String prefix = plugin.getConfig().getString("messages.prefix", "");
            String raw = plugin.getConfig().getString("messages.craft-unlocked-broadcast", "")
                    .replace("{reason}", reason);
            Bukkit.broadcast(plugin.parse(prefix + raw));
        }
    }

    public void handleHuntConsumed() {
        if (plugin.getConfig().getBoolean("compass.unlock-on-hunt-consumed", false)) {
            this.compassActive = false;
            this.currentWielderUuid = null;
            this.currentWielderName = "None";
            save();
            syncRecipeState();
        } else {
            this.currentWielderUuid = null;
            this.currentWielderName = "None (Consumed)";
            save();
        }
    }

    public void forceUnlock() {
        this.compassActive = false;
        this.currentWielderUuid = null;
        this.currentWielderName = "None";
        save();
        syncRecipeState();
    }

    public void unregisterRecipe() {
        Bukkit.removeRecipe(recipeKey);
    }

    public void syncRecipeState() {
        Bukkit.removeRecipe(recipeKey);

        boolean enabled = plugin.getConfig().getBoolean("crafting.enabled", true);
        boolean oneCraft = plugin.getConfig().getBoolean("compass.one-craft-limit", true);

        if (enabled && (!oneCraft || !compassActive)) {
            ShapedRecipe recipe = buildRecipe();
            if (recipe != null) {
                Bukkit.addRecipe(recipe);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.discoverRecipe(recipeKey);
                }
            }
        } else {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.undiscoverRecipe(recipeKey);
            }
        }
    }

    public void syncPlayerRecipeBook(Player player) {
        boolean enabled = plugin.getConfig().getBoolean("crafting.enabled", true);
        boolean oneCraft = plugin.getConfig().getBoolean("compass.one-craft-limit", true);
        if (enabled && (!oneCraft || !compassActive)) {
            player.discoverRecipe(recipeKey);
        } else {
            player.undiscoverRecipe(recipeKey);
        }
    }

    /**
     * Exact 9-slot Hunter Compass recipe:
     * Row 1: DIAMOND_BLOCK     | ENCHANTED_GOLDEN_APPLE | DIAMOND_BLOCK
     * Row 2: OMINOUS_TRIAL_KEY | COMPASS                | OMINOUS_TRIAL_KEY
     * Row 3: DIAMOND_BLOCK     | TRIAL_KEY              | DIAMOND_BLOCK
     */
    private ShapedRecipe buildRecipe() {
        List<String> shape = plugin.getConfig().getStringList("crafting.shape");
        if (shape.size() != 3) {
            shape = List.of("DGD", "OKO", "DTD");
        }
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, factory.createHunterCompass());
        recipe.shape(shape.get(0), shape.get(1), shape.get(2));

        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("crafting.ingredients");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                if (key.length() != 1) {
                    continue;
                }
                Material mat = Material.matchMaterial(sec.getString(key, ""));
                if (mat != null && !mat.isAir()) {
                    recipe.setIngredient(key.charAt(0), mat);
                }
            }
        } else {
            recipe.setIngredient('D', Material.DIAMOND_BLOCK);
            recipe.setIngredient('G', Material.ENCHANTED_GOLDEN_APPLE);
            recipe.setIngredient('O', Material.OMINOUS_TRIAL_KEY);
            recipe.setIngredient('K', Material.COMPASS);
            recipe.setIngredient('T', Material.TRIAL_KEY);
        }
        return recipe;
    }
}
