package com.huntercompass.manager;

import com.huntercompass.HunterCompassPlugin;
import com.huntercompass.item.HunterCompassFactory;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class HuntSessionManager {

    private final HunterCompassPlugin plugin;
    private final HunterCompassFactory factory;
    private final CompassStateManager stateManager;

    private final Map<UUID, HuntSession> byHunter = new ConcurrentHashMap<>();
    private final Map<UUID, HuntSession> byTarget = new ConcurrentHashMap<>();
    private final Set<UUID> combatLogKilling = ConcurrentHashMap.newKeySet();

    private BukkitTask fastTask;
    private BukkitTask secondTask;

    public HuntSessionManager(
            HunterCompassPlugin plugin,
            HunterCompassFactory factory,
            CompassStateManager stateManager
    ) {
        this.plugin = plugin;
        this.factory = factory;
        this.stateManager = stateManager;
    }

    public void startTasks() {
        stopTasks();
        // Fast task every 4 ticks (5x/sec): compass needle, 500-block detection, 3D visual ray, elytra failsafe
        this.fastTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickFast, 4L, 4L);
        // 1-second task: escape countdown timer, BossBars, persistent "You are being hunted!" actionbar
        this.secondTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickOneSecond, 20L, 20L);
    }

    public void stopTasks() {
        if (fastTask != null) {
            fastTask.cancel();
            fastTask = null;
        }
        if (secondTask != null) {
            secondTask.cancel();
            secondTask = null;
        }
    }

    public void shutdown() {
        stopTasks();
        for (HuntSession session : new ArrayList<>(byHunter.values())) {
            cleanupBossBars(session);
        }
        byHunter.clear();
        byTarget.clear();
        combatLogKilling.clear();
    }

    public HuntSession getByHunter(UUID hunterId) {
        return byHunter.get(hunterId);
    }

    public HuntSession getByTarget(UUID targetId) {
        return byTarget.get(targetId);
    }

    public boolean isBeingHunted(UUID playerId) {
        return byTarget.containsKey(playerId);
    }

    public boolean isActivelyRestricted(UUID playerId) {
        HuntSession session = byTarget.get(playerId);
        return session != null && !session.pausedForDimension;
    }

    public boolean isHunting(UUID playerId) {
        return byHunter.containsKey(playerId);
    }

    public Collection<HuntSession> getActiveSessions() {
        return byHunter.values();
    }

    /**
     * Starts a hunt session after verifying dimension match and availability.
     */
    public boolean startHunt(Player hunter, Player target, ItemStack compass) {
        if (hunter == null || target == null || !target.isOnline()) {
            return false;
        }
        if (hunter.getUniqueId().equals(target.getUniqueId())) {
            return false;
        }
        if (byHunter.containsKey(hunter.getUniqueId())) {
            String raw = plugin.getConfig().getString("messages.already-hunting", "")
                    .replace("{target}", byHunter.get(hunter.getUniqueId()).targetName);
            hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + raw));
            return false;
        }
        if (byTarget.containsKey(target.getUniqueId())) {
            String raw = plugin.getConfig().getString("messages.target-already-hunted", "")
                    .replace("{target}", target.getName());
            hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + raw));
            return false;
        }

        // Strict same-dimension check before starting
        if (!hunter.getWorld().getUID().equals(target.getWorld().getUID())) {
            hunter.sendMessage(plugin.msg("wrong-dimension"));
            hunter.playSound(hunter.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
            return false;
        }

        String compassUid = factory.getOrAssignUid(compass);
        int escapeSec = Math.max(60, plugin.getConfig().getInt("hunt.escape-timer-seconds", 3600));

        HuntSession session = new HuntSession(
                hunter.getUniqueId(),
                hunter.getName(),
                target.getUniqueId(),
                target.getName(),
                compassUid,
                escapeSec
        );

        byHunter.put(hunter.getUniqueId(), session);
        byTarget.put(target.getUniqueId(), session);

        // Immediately stop target from gliding if they were mid-air with an Elytra
        if (plugin.getConfig().getBoolean("hunt.block-elytra", true) && target.isGliding()) {
            target.setGliding(false);
        }

        // Lock compass needle immediately (no distance leaked)
        factory.pointCompassTo(compass, target.getLocation());

        String startRaw = plugin.getConfig().getString("messages.hunt-started-hunter", "")
                .replace("{target}", target.getName());
        hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + startRaw));
        hunter.playSound(hunter.getLocation(), Sound.ITEM_LODESTONE_COMPASS_LOCK, 1.0f, 1.15f);

        // Notify target above hotbar: "You are being hunted!"
        target.sendActionBar(plugin.rawMsg("being-hunted-actionbar"));
        target.playSound(target.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, 0.9f);

        return true;
    }

    /**
     * Handles target or hunter changing dimensions.
     */
    public void handleWorldChange(Player player) {
        UUID id = player.getUniqueId();

        // Case 1: Hunted player moved into another dimension
        HuntSession asTarget = byTarget.get(id);
        if (asTarget != null) {
            Player hunter = Bukkit.getPlayer(asTarget.hunterId);
            if (hunter != null && hunter.isOnline()) {
                boolean sameWorld = hunter.getWorld().getUID().equals(player.getWorld().getUID());
                if (!sameWorld && !asTarget.pausedForDimension) {
                    asTarget.pausedForDimension = true;
                    hunter.sendMessage(plugin.msg("dimension-paused-hunter"));
                    hunter.playSound(hunter.getLocation(), Sound.BLOCK_PORTAL_TRAVEL, 0.5f, 0.8f);
                    updateBossBars(asTarget, hunter, player);
                } else if (sameWorld && asTarget.pausedForDimension) {
                    resumeDimensionHunt(asTarget, hunter, player);
                }
            }
        }

        // Case 2: Hunter moved into the target's dimension to resume hunting
        HuntSession asHunter = byHunter.get(id);
        if (asHunter != null) {
            Player target = Bukkit.getPlayer(asHunter.targetId);
            if (target != null && target.isOnline()) {
                boolean sameWorld = player.getWorld().getUID().equals(target.getWorld().getUID());
                if (sameWorld && asHunter.pausedForDimension) {
                    resumeDimensionHunt(asHunter, player, target);
                } else if (!sameWorld && !asHunter.pausedForDimension) {
                    asHunter.pausedForDimension = true;
                    player.sendMessage(plugin.msg("wrong-dimension"));
                    updateBossBars(asHunter, player, target);
                }
            }
        }
    }

    private void resumeDimensionHunt(HuntSession session, Player hunter, Player target) {
        session.pausedForDimension = false;
        if (plugin.getConfig().getBoolean("hunt.block-elytra", true) && target.isGliding()) {
            target.setGliding(false);
        }

        String hRaw = plugin.getConfig().getString("messages.dimension-resumed-hunter", "")
                .replace("{target}", target.getName());
        hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + hRaw));
        hunter.playSound(hunter.getLocation(), Sound.ITEM_LODESTONE_COMPASS_LOCK, 1.0f, 1.25f);

        target.sendActionBar(plugin.rawMsg("being-hunted-actionbar"));
        target.sendMessage(plugin.msg("dimension-resumed-target"));
        target.playSound(target.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.0f, 1.0f);

        updateBossBars(session, hunter, target);
    }

    /**
     * Handles hunted player disconnecting during a hunt:
     * - Strikes 1 & 2: Hunt session is cancelled (target cannot be tracked through the cancelled session;
     *   hunter keeps their compass).
     * - Strike 3 (3rd leave while hunted): Target is automatically killed for combat logging,
     *   heart is transferred to hunter, compass disappears, and "The hunting is over." is displayed.
     */
    public void handleTargetDisconnect(Player target) {
        HuntSession session = byTarget.get(target.getUniqueId());
        if (session == null) {
            return;
        }

        int maxStrikes = Math.max(1, plugin.getConfig().getInt("hunt.max-disconnect-strikes", 3));
        int strikes = stateManager.incrementDisconnectStrikes(target.getUniqueId());

        if (strikes >= maxStrikes) {
            // 3rd disconnect -> Combat-log execution!
            combatLogKilling.add(target.getUniqueId());
            String prefix = plugin.getConfig().getString("messages.prefix", "");
            String bRaw = plugin.getConfig().getString("messages.combat-log-death-broadcast", "")
                    .replace("{target}", target.getName());
            Bukkit.broadcast(plugin.parse(prefix + bRaw));

            // Kill player cleanly (triggers PlayerDeathEvent -> drops loot & completes hunt)
            target.setHealth(0.0);

            // Safety fallback if death event was cancelled or bypassed by another plugin
            if (byTarget.containsKey(target.getUniqueId())) {
                completeHuntOnTargetDeath(target);
            }
            combatLogKilling.remove(target.getUniqueId());
            return;
        }

        // Strikes 1 & 2 -> Cancel the hunting session cleanly (keep compass intact for hunter)
        removeSession(session);
        Player hunter = Bukkit.getPlayer(session.hunterId);
        if (hunter != null && hunter.isOnline()) {
            ItemStack compass = factory.findCompassInPlayer(hunter, session.compassUid);
            if (compass != null) {
                factory.clearCompassTarget(compass);
            }
            String raw = plugin.getConfig().getString("messages.disconnect-cancelled-hunter", "")
                    .replace("{target}", target.getName())
                    .replace("{strikes}", String.valueOf(strikes))
                    .replace("{max}", String.valueOf(maxStrikes));
            hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + raw));
            hunter.playSound(hunter.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.7f);
        }
    }

    /**
     * Handles hunted player dying (PvP, natural/intentional death, or 3rd combat-log execution).
     * Transfers 1 heart to hunter, deletes the Hunter Compass, and displays "The hunting is over."
     */
    public void completeHuntOnTargetDeath(Player victim) {
        HuntSession session = byTarget.get(victim.getUniqueId());
        if (session == null) {
            return;
        }

        removeSession(session);
        stateManager.resetDisconnectStrikes(victim.getUniqueId());

        Player hunter = Bukkit.getPlayer(session.hunterId);

        // 1. Transfer 1 Heart from victim to hunter (even on natural/intentional death)
        transferHeart(session.hunterId, session.hunterName, hunter, victim);

        // 2. Remove Hunter Compass (consumed upon hunt completion)
        if (hunter != null && hunter.isOnline()) {
            factory.removeCompassFromPlayer(hunter, session.compassUid);
        } else {
            stateManager.queueCompassRemoval(session.hunterId);
        }
        stateManager.handleHuntConsumed();

        // 3. Exact completion message: "The hunting is over."
        Component overMsg = plugin.msg("hunting-over");
        victim.sendMessage(overMsg);
        if (hunter != null && hunter.isOnline()) {
            hunter.sendMessage(overMsg);
            hunter.playSound(hunter.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
        }
    }

    public boolean forceCancelHuntFor(UUID anyPlayerId) {
        HuntSession session = byHunter.get(anyPlayerId);
        if (session == null) {
            session = byTarget.get(anyPlayerId);
        }
        if (session == null) {
            return false;
        }
        removeSession(session);
        Player hunter = Bukkit.getPlayer(session.hunterId);
        if (hunter != null && hunter.isOnline()) {
            ItemStack compass = factory.findCompassInPlayer(hunter, session.compassUid);
            if (compass != null) {
                factory.clearCompassTarget(compass);
            }
            hunter.sendMessage(plugin.msg("hunting-over"));
        }
        Player target = Bukkit.getPlayer(session.targetId);
        if (target != null && target.isOnline()) {
            target.sendMessage(plugin.msg("hunting-over"));
        }
        return true;
    }

    private void transferHeart(UUID hunterId, String hunterName, Player onlineHunter, Player victim) {
        if (!plugin.getConfig().getBoolean("heart-transfer.enabled", true)) {
            return;
        }

        String mode = plugin.getConfig().getString("heart-transfer.mode", "BUILTIN").trim().toUpperCase();
        if ("COMMANDS".equals(mode)) {
            List<String> cmds = plugin.getConfig().getStringList("heart-transfer.commands.on-transfer");
            for (String raw : cmds) {
                String parsed = raw.replace("%hunter%", hunterName).replace("%victim%", victim.getName());
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
            }
        } else {
            // Built-in heart transfer: deduct 1 max heart (2.0 HP) from victim & give Stolen Heart item to hunter
            int minHearts = Math.max(1, plugin.getConfig().getInt("heart-transfer.builtin.min-hearts", 1));
            double minHp = minHearts * 2.0;

            AttributeInstance maxHealth = victim.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealth != null) {
                double newBase = Math.max(minHp, maxHealth.getBaseValue() - 2.0);
                maxHealth.setBaseValue(newBase);
            }

            if (onlineHunter != null && onlineHunter.isOnline()) {
                ItemStack heart = factory.createStolenHeartItem();
                Map<Integer, ItemStack> ov = onlineHunter.getInventory().addItem(heart);
                ov.values().forEach(drop -> onlineHunter.getWorld().dropItemNaturally(onlineHunter.getLocation(), drop));
            } else {
                stateManager.queueHeartReward(hunterId);
            }
        }

        String vRaw = plugin.getConfig().getString("messages.heart-lost-target", "")
                .replace("{hunter}", hunterName);
        victim.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + vRaw));

        if (onlineHunter != null && onlineHunter.isOnline()) {
            String hRaw = plugin.getConfig().getString("messages.heart-transferred-hunter", "")
                    .replace("{target}", victim.getName());
            onlineHunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + hRaw));
            onlineHunter.playSound(onlineHunter.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.2f);
        }
    }

    private void tickFast() {
        if (byHunter.isEmpty()) {
            return;
        }

        double closeRange = plugin.getConfig().getDouble("hunt.close-range-blocks", 500.0);
        double closeRangeSq = closeRange * closeRange;
        double rayLength = plugin.getConfig().getDouble("hunt.ray-length-blocks", 24.0);
        double rayStep = Math.max(0.35, plugin.getConfig().getDouble("hunt.ray-step-blocks", 0.75));
        boolean blockElytra = plugin.getConfig().getBoolean("hunt.block-elytra", true);

        for (HuntSession session : new ArrayList<>(byHunter.values())) {
            Player hunter = Bukkit.getPlayer(session.hunterId);
            Player target = Bukkit.getPlayer(session.targetId);

            if (target == null || !target.isOnline()) {
                continue;
            }
            if (hunter == null || !hunter.isOnline()) {
                continue;
            }

            // Ensure dimension state stays perfectly synced
            boolean sameWorld = hunter.getWorld().getUID().equals(target.getWorld().getUID());
            if (!sameWorld) {
                if (!session.pausedForDimension) {
                    session.pausedForDimension = true;
                    hunter.sendMessage(plugin.msg("dimension-paused-hunter"));
                    updateBossBars(session, hunter, target);
                }
                continue;
            } else if (session.pausedForDimension) {
                resumeDimensionHunt(session, hunter, target);
            }

            // Elytra failsafe while hunt is active
            if (blockElytra && target.isGliding()) {
                target.setGliding(false);
                target.sendActionBar(plugin.rawMsg("elytra-blocked"));
            }

            // Update Hunter Compass needle direction (zero distance leaked)
            ItemStack compass = factory.findCompassInPlayer(hunter, session.compassUid);
            if (compass != null) {
                factory.pointCompassTo(compass, target.getLocation());
            }

            double distSq = hunter.getLocation().distanceSquared(target.getLocation());
            if (distSq <= closeRangeSq) {
                if (!session.closeRangeTriggered) {
                    session.closeRangeTriggered = true;
                    String hRaw = plugin.getConfig().getString("messages.close-range-hunter", "")
                            .replace("{target}", target.getName());
                    hunter.sendMessage(plugin.parse(plugin.getConfig().getString("messages.prefix", "") + hRaw));
                    hunter.playSound(hunter.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.3f);

                    target.sendMessage(plugin.msg("close-range-target"));
                    target.playSound(target.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 1.2f);
                    updateBossBars(session, hunter, target);
                }

                // Spawn client-only 3D visual tracking ray showing exact direction + vertical elevation (underground / surface / sky)
                renderTrackingRay(hunter, target, rayLength, rayStep);
            } else if (session.closeRangeTriggered) {
                // Once close-range was triggered, keep showing ray only when back within 500 blocks
                // (timer keeps ticking as the target tries to escape)
            }
        }
    }

    /**
     * Renders a crisp 3D particle beam visible ONLY to the hunter.
     * Points directly from the hunter's front along the true 3D vector to the target's body center,
     * clearly revealing whether the target is underground (angles down), on the surface (level), or in the air (angles up).
     */
    private void renderTrackingRay(Player hunter, Player target, double maxRayLength, double step) {
        Location start = hunter.getEyeLocation().add(0, -0.25, 0);
        Location targetCenter = target.getLocation().add(0, 1.0, 0);
        Vector delta = targetCenter.toVector().subtract(start.toVector());
        double dist = delta.length();
        if (dist < 1.5) {
            return;
        }

        Vector dir = delta.normalize();
        double drawDist = Math.min(maxRayLength, dist - 0.5);

        // Color subtly reflects vertical offset so underground vs sky is instantly readable at a glance
        double dy = targetCenter.getY() - start.getY();
        Color beamColor;
        if (dy < -8.0) {
            beamColor = Color.fromRGB(255, 110, 20); // Deep orange-red = Underground
        } else if (dy > 8.0) {
            beamColor = Color.fromRGB(80, 220, 255); // Cyan-white = High in the Air
        } else {
            beamColor = Color.fromRGB(255, 30, 55);  // Crimson = Surface / Level
        }

        Particle.DustOptions beamDust = new Particle.DustOptions(beamColor, 1.35f);
        Particle.DustOptions tipDust = new Particle.DustOptions(Color.fromRGB(255, 255, 255), 1.75f);

        for (double d = 1.6; d <= drawDist; d += step) {
            Location pt = start.clone().add(dir.clone().multiply(d));
            hunter.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, beamDust, true);
        }

        // Bright endpoint marker at the tip of the ray
        Location tip = start.clone().add(dir.clone().multiply(drawDist));
        hunter.spawnParticle(Particle.DUST, tip, 3, 0.08, 0.08, 0.08, 0, tipDust, true);
    }

    private void tickOneSecond() {
        if (byHunter.isEmpty()) {
            return;
        }

        boolean pauseTimerDim = plugin.getConfig().getBoolean("hunt.pause-timer-on-dimension-change", true);

        for (HuntSession session : new ArrayList<>(byHunter.values())) {
            Player hunter = Bukkit.getPlayer(session.hunterId);
            Player target = Bukkit.getPlayer(session.targetId);

            if (target == null || !target.isOnline()) {
                continue;
            }

            // Keep "You are being hunted!" visible above target's hotbar while active
            if (!session.pausedForDimension) {
                target.sendActionBar(plugin.rawMsg("being-hunted-actionbar"));
            }

            // Countdown 1-hour escape timer once hunter entered 500-block range
            if (session.closeRangeTriggered) {
                boolean shouldTick = !session.pausedForDimension || !pauseTimerDim;
                if (shouldTick) {
                    session.remainingTimerSeconds--;
                    if (session.remainingTimerSeconds <= 0) {
                        handleTargetEscaped(session, hunter, target);
                        continue;
                    }
                }
                updateBossBars(session, hunter, target);
            }
        }
    }

    private void handleTargetEscaped(HuntSession session, Player hunter, Player target) {
        removeSession(session);
        stateManager.resetDisconnectStrikes(session.targetId);

        if (plugin.getConfig().getBoolean("hunt.consume-compass-on-escape", true)) {
            if (hunter != null && hunter.isOnline()) {
                factory.removeCompassFromPlayer(hunter, session.compassUid);
            } else {
                stateManager.queueCompassRemoval(session.hunterId);
            }
            stateManager.handleHuntConsumed();
        } else if (hunter != null && hunter.isOnline()) {
            ItemStack compass = factory.findCompassInPlayer(hunter, session.compassUid);
            if (compass != null) {
                factory.clearCompassTarget(compass);
            }
        }

        String prefix = plugin.getConfig().getString("messages.prefix", "");
        String escRaw = plugin.getConfig().getString("messages.target-escaped-broadcast", "")
                .replace("{target}", session.targetName);
        Bukkit.broadcast(plugin.parse(prefix + escRaw));

        Component over = plugin.msg("hunting-over");
        if (hunter != null && hunter.isOnline()) {
            hunter.sendMessage(over);
        }
        if (target != null && target.isOnline()) {
            target.sendMessage(over);
            target.playSound(target.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.15f);
        }
    }

    private void updateBossBars(HuntSession session, Player hunter, Player target) {
        if (!session.closeRangeTriggered) {
            return;
        }
        float progress = Math.max(0.0f, Math.min(1.0f, (float) session.remainingTimerSeconds / (float) session.totalTimerSeconds));
        String timeStr = formatTime(session.remainingTimerSeconds);
        String pausedTag = session.pausedForDimension ? " <yellow>(PAUSED - Different Dimension)</yellow>" : "";

        Component hunterTitle = plugin.parse("<dark_red><bold>Hunting " + session.targetName + "</bold></dark_red> <dark_gray>|</dark_gray> <white>" + timeStr + "</white>" + pausedTag);
        Component targetTitle = plugin.parse("<dark_red><bold>Escape Timer:</bold></dark_red> <white>" + timeStr + "</white>" + pausedTag);

        BossBar.Color color = session.pausedForDimension ? BossBar.Color.YELLOW : BossBar.Color.RED;

        if (hunter != null && hunter.isOnline()) {
            if (session.hunterBar == null) {
                session.hunterBar = BossBar.bossBar(hunterTitle, progress, color, BossBar.Overlay.NOTCHED_12);
                hunter.showBossBar(session.hunterBar);
            } else {
                session.hunterBar.name(hunterTitle);
                session.hunterBar.progress(progress);
                session.hunterBar.color(color);
            }
        }

        if (target != null && target.isOnline()) {
            if (session.targetBar == null) {
                session.targetBar = BossBar.bossBar(targetTitle, progress, color, BossBar.Overlay.NOTCHED_12);
                target.showBossBar(session.targetBar);
            } else {
                session.targetBar.name(targetTitle);
                session.targetBar.progress(progress);
                session.targetBar.color(color);
            }
        }
    }

    private void removeSession(HuntSession session) {
        byHunter.remove(session.hunterId);
        byTarget.remove(session.targetId);
        cleanupBossBars(session);
    }

    private void cleanupBossBars(HuntSession session) {
        if (session.hunterBar != null) {
            Player h = Bukkit.getPlayer(session.hunterId);
            if (h != null) {
                h.hideBossBar(session.hunterBar);
            }
            session.hunterBar = null;
        }
        if (session.targetBar != null) {
            Player t = Bukkit.getPlayer(session.targetId);
            if (t != null) {
                t.hideBossBar(session.targetBar);
            }
            session.targetBar = null;
        }
    }

    public void reattachBossBarOnJoin(Player player) {
        HuntSession asHunter = byHunter.get(player.getUniqueId());
        if (asHunter != null && asHunter.closeRangeTriggered) {
            asHunter.hunterBar = null;
            updateBossBars(asHunter, player, Bukkit.getPlayer(asHunter.targetId));
        }
    }

    private String formatTime(int totalSeconds) {
        int s = Math.max(0, totalSeconds);
        int mins = s / 60;
        int secs = s % 60;
        return String.format("%02d:%02d", mins, secs);
    }

    public static final class HuntSession {
        public final UUID hunterId;
        public final String hunterName;
        public final UUID targetId;
        public final String targetName;
        public final String compassUid;
        public final int totalTimerSeconds;
        public int remainingTimerSeconds;
        public boolean closeRangeTriggered = false;
        public boolean pausedForDimension = false;
        public BossBar hunterBar;
        public BossBar targetBar;

        public HuntSession(UUID hunterId, String hunterName, UUID targetId, String targetName, String compassUid, int totalTimerSeconds) {
            this.hunterId = hunterId;
            this.hunterName = hunterName;
            this.targetId = targetId;
            this.targetName = targetName;
            this.compassUid = compassUid;
            this.totalTimerSeconds = totalTimerSeconds;
            this.remainingTimerSeconds = totalTimerSeconds;
        }
    }
}
