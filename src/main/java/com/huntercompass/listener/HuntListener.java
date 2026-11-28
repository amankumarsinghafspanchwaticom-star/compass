package com.huntercompass.listener;

import com.huntercompass.HunterCompassPlugin;
import com.huntercompass.gui.TargetGuiHolder;
import com.huntercompass.gui.TargetSelectGui;
import com.huntercompass.item.HunterCompassFactory;
import com.huntercompass.manager.CompassStateManager;
import com.huntercompass.manager.HuntSessionManager;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.UUID;

public final class HuntListener implements Listener {

    private final HunterCompassPlugin plugin;
    private final HunterCompassFactory factory;
    private final CompassStateManager stateManager;
    private final HuntSessionManager huntManager;
    private final TargetSelectGui targetGui;

    public HuntListener(
            HunterCompassPlugin plugin,
            HunterCompassFactory factory,
            CompassStateManager stateManager,
            HuntSessionManager huntManager,
            TargetSelectGui targetGui
    ) {
        this.plugin = plugin;
        this.factory = factory;
        this.stateManager = stateManager;
        this.huntManager = huntManager;
        this.targetGui = targetGui;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRightClickItem(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND && event.getHand() != EquipmentSlot.OFF_HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack item = event.getItem();

        // 1. Block Trident charge/use & Elytra firework boost for actively hunted players
        if (huntManager.isActivelyRestricted(player.getUniqueId())) {
            if (item != null && item.getType() == Material.TRIDENT
                    && plugin.getConfig().getBoolean("hunt.block-trident", true)) {
                event.setCancelled(true);
                player.sendActionBar(plugin.rawMsg("trident-blocked"));
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.75f);
                return;
            }
            if (item != null && item.getType() == Material.FIREWORK_ROCKET
                    && plugin.getConfig().getBoolean("hunt.block-elytra", true)) {
                ItemStack chest = player.getInventory().getChestplate();
                if (chest != null && chest.getType() == Material.ELYTRA) {
                    event.setCancelled(true);
                    player.sendActionBar(plugin.rawMsg("elytra-blocked"));
                    return;
                }
            }
        }

        // 2. Consume Stolen Heart item (+1 Max Heart)
        if (factory.isStolenHeart(item)) {
            event.setCancelled(true);
            handleConsumeHeart(player, item);
            return;
        }

        // 3. Right-Click Hunter Compass -> Open Player Selection GUI
        if (!factory.isHunterCompass(item)) {
            return;
        }
        event.setCancelled(true);

        if (!player.hasPermission("huntercompass.use")) {
            player.sendActionBar(plugin.rawMsg("no-permission"));
            return;
        }

        HuntSessionManager.HuntSession active = huntManager.getByHunter(player.getUniqueId());
        if (active != null) {
            Player target = Bukkit.getPlayer(active.targetId);
            if (target != null && target.isOnline() && !player.getWorld().getUID().equals(target.getWorld().getUID())) {
                player.sendMessage(plugin.msg("wrong-dimension"));
            } else {
                String raw = plugin.getConfig().getString("messages.already-hunting", "")
                        .replace("{target}", active.targetName);
                player.sendActionBar(plugin.parse(raw));
            }
            return;
        }

        targetGui.open(player, item, 0);
    }

    private void handleConsumeHeart(Player player, ItemStack heartItem) {
        int maxHearts = Math.max(1, plugin.getConfig().getInt("heart-transfer.builtin.max-hearts", 20));
        double maxHp = maxHearts * 2.0;

        AttributeInstance attr = player.getAttribute(Attribute.MAX_HEALTH);
        if (attr == null) {
            return;
        }
        if (attr.getBaseValue() >= maxHp) {
            String raw = plugin.getConfig().getString("messages.heart-maxed", "")
                    .replace("{max}", String.valueOf(maxHearts));
            player.sendActionBar(plugin.parse(raw));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.75f);
            return;
        }

        attr.setBaseValue(Math.min(maxHp, attr.getBaseValue() + 2.0));
        heartItem.setAmount(heartItem.getAmount() - 1);
        player.sendActionBar(plugin.rawMsg("heart-consumed"));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.3f);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTargetGuiClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof TargetGuiHolder holder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player hunter)) {
            return;
        }
        int rawSlot = event.getRawSlot();
        if (rawSlot < 0 || rawSlot >= top.getSize()) {
            return;
        }

        ItemStack compass = factory.findCompassInPlayer(hunter, holder.getCompassUid());
        if (compass == null) {
            hunter.closeInventory();
            return;
        }

        if (rawSlot == TargetSelectGui.BTN_PREV && holder.getPage() > 0) {
            targetGui.open(hunter, compass, holder.getPage() - 1);
            return;
        }
        if (rawSlot == TargetSelectGui.BTN_NEXT) {
            targetGui.open(hunter, compass, holder.getPage() + 1);
            return;
        }

        ItemStack clicked = event.getCurrentItem();
        UUID targetId = targetGui.readTargetUuid(clicked);
        if (targetId == null) {
            return;
        }

        hunter.closeInventory();
        Player target = Bukkit.getPlayer(targetId);
        if (target == null || !target.isOnline()) {
            hunter.sendActionBar(plugin.rawMsg("no-online-targets"));
            return;
        }
        huntManager.startHunt(hunter, target, compass);
    }

    // --- Hunted Player Restrictions: Elytra & Trident ---
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onElytraGlide(EntityToggleGlideEvent event) {
        if (!event.isGliding()) {
            return;
        }
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (plugin.getConfig().getBoolean("hunt.block-elytra", true)
                && huntManager.isActivelyRestricted(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendActionBar(plugin.rawMsg("elytra-blocked"));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTridentThrow(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof Trident trident)) {
            return;
        }
        if (!(trident.getShooter() instanceof Player player)) {
            return;
        }
        if (plugin.getConfig().getBoolean("hunt.block-trident", true)
                && huntManager.isActivelyRestricted(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendActionBar(plugin.rawMsg("trident-blocked"));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTridentRiptide(PlayerRiptideEvent event) {
        Player player = event.getPlayer();
        if (plugin.getConfig().getBoolean("hunt.block-trident", true)
                && huntManager.isActivelyRestricted(player.getUniqueId())) {
            event.setCancelled(true);
            player.sendActionBar(plugin.rawMsg("trident-blocked"));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTridentMelee(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) {
            return;
        }
        if (!plugin.getConfig().getBoolean("hunt.block-trident", true)
                || !plugin.getConfig().getBoolean("hunt.block-trident-melee", true)) {
            return;
        }
        if (attacker.getInventory().getItemInMainHand().getType() == Material.TRIDENT
                && huntManager.isActivelyRestricted(attacker.getUniqueId())) {
            event.setCancelled(true);
            attacker.sendActionBar(plugin.rawMsg("trident-blocked"));
        }
    }

    // --- Dimension Pause / Resume, Death, Disconnect, Join ---
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        huntManager.handleWorldChange(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        if (huntManager.isBeingHunted(victim.getUniqueId())) {
            huntManager.completeHuntOnTargetDeath(victim);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (huntManager.isBeingHunted(player.getUniqueId())) {
            huntManager.handleTargetDisconnect(player);
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        // Deliver any queued offline compass consumption / heart rewards
        if (stateManager.consumePendingCompassRemoval(id)) {
            factory.removeCompassFromPlayer(player, null);
            player.sendMessage(plugin.msg("hunting-over"));
        }
        int pendingHearts = stateManager.consumePendingHeartRewards(id);
        for (int i = 0; i < pendingHearts; i++) {
            Map<Integer, ItemStack> ov = player.getInventory().addItem(factory.createStolenHeartItem());
            ov.values().forEach(drop -> player.getWorld().dropItemNaturally(player.getLocation(), drop));
        }

        huntManager.reattachBossBarOnJoin(player);
    }
}
