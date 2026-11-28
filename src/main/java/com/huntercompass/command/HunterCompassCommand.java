package com.huntercompass.command;

import com.huntercompass.HunterCompassPlugin;
import com.huntercompass.item.HunterCompassFactory;
import com.huntercompass.manager.CompassStateManager;
import com.huntercompass.manager.HuntSessionManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class HunterCompassCommand implements CommandExecutor, TabCompleter {

    private final HunterCompassPlugin plugin;
    private final HunterCompassFactory factory;
    private final CompassStateManager stateManager;
    private final HuntSessionManager huntManager;

    public HunterCompassCommand(
            HunterCompassPlugin plugin,
            HunterCompassFactory factory,
            CompassStateManager stateManager,
            HuntSessionManager huntManager
    ) {
        this.plugin = plugin;
        this.factory = factory;
        this.stateManager = stateManager;
        this.huntManager = huntManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "give" -> handleGive(sender, args);
            case "unlock" -> handleUnlock(sender);
            case "cancel" -> handleCancel(sender, args);
            case "strikes" -> handleStrikes(sender, args);
            case "status" -> handleStatus(sender);
            case "reload" -> handleReload(sender);
            default -> sendUsage(sender);
        }
        return true;
    }

    private void handleGive(CommandSender sender, String[] args) {
        if (!sender.hasPermission("huntercompass.admin.give")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(plugin.parse("<red>Player not found: " + args[1] + "</red>"));
                return;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            sender.sendMessage(plugin.parse("<red>Usage: /hc give <player></red>"));
            return;
        }

        ItemStack compass = factory.createHunterCompass();
        Map<Integer, ItemStack> ov = target.getInventory().addItem(compass);
        ov.values().forEach(d -> target.getWorld().dropItemNaturally(target.getLocation(), d));
        stateManager.markClaimed(target, false);
        sender.sendMessage(plugin.parse("<green>Gave <dark_red><bold>HUNTER COMPASS</bold></dark_red> to <white>" + target.getName() + "</white>.</green>"));
    }

    private void handleUnlock(CommandSender sender) {
        if (!sender.hasPermission("huntercompass.admin.unlock")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        stateManager.forceUnlock();
        sender.sendMessage(plugin.parse("<green>Hunter Compass crafting recipe unlocked!</green>"));
    }

    private void handleCancel(CommandSender sender, String[] args) {
        if (!sender.hasPermission("huntercompass.admin.cancel")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        Player target;
        if (args.length >= 2) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage(plugin.parse("<red>Player not found: " + args[1] + "</red>"));
                return;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            sender.sendMessage(plugin.parse("<red>Usage: /hc cancel <player></red>"));
            return;
        }

        if (huntManager.forceCancelHuntFor(target.getUniqueId())) {
            sender.sendMessage(plugin.parse("<green>Cancelled active hunt involving <white>" + target.getName() + "</white>.</green>"));
        } else {
            sender.sendMessage(plugin.parse("<gray>No active hunt found for " + target.getName() + ".</gray>"));
        }
    }

    private void handleStrikes(CommandSender sender, String[] args) {
        if (!sender.hasPermission("huntercompass.admin.strikes")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(plugin.parse("<red>Usage: /hc strikes <player> [reset]</red>"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage(plugin.parse("<red>Player not found: " + args[1] + "</red>"));
            return;
        }
        if (args.length >= 3 && args[2].equalsIgnoreCase("reset")) {
            stateManager.resetDisconnectStrikes(target.getUniqueId());
            sender.sendMessage(plugin.parse("<green>Reset combat-log strikes for <white>" + target.getName() + "</white>.</green>"));
            return;
        }
        int strikes = stateManager.getDisconnectStrikes(target.getUniqueId());
        int max = plugin.getConfig().getInt("hunt.max-disconnect-strikes", 3);
        sender.sendMessage(plugin.parse("<yellow>" + target.getName() + "'s combat-log strikes: <white>" + strikes + "/" + max + "</white>.</yellow>"));
    }

    private void handleStatus(CommandSender sender) {
        if (!sender.hasPermission("huntercompass.admin.status")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        String craftState = stateManager.isCompassActive()
                ? "<red>LOCKED</red> <gray>(Wielder: <white>" + stateManager.getCurrentWielderName() + "</white>)</gray>"
                : "<green>CRAFTABLE</green>";
        sender.sendMessage(plugin.parse("<dark_red><bold>Hunter Compass:</bold></dark_red> " + craftState));

        if (huntManager.getActiveSessions().isEmpty()) {
            sender.sendMessage(plugin.parse("<gray>Active hunts: None</gray>"));
        } else {
            for (HuntSessionManager.HuntSession s : huntManager.getActiveSessions()) {
                String state = s.pausedForDimension ? "<yellow>PAUSED</yellow>" : (s.closeRangeTriggered ? "<red>CLOSE-RANGE</red>" : "<green>TRACKING</green>");
                sender.sendMessage(plugin.parse("<gray>▸ <white>" + s.hunterName + "</white> → <red>" + s.targetName + "</red> [" + state + "]</gray>"));
            }
        }
    }

    private void handleReload(CommandSender sender) {
        if (!sender.hasPermission("huntercompass.admin.reload")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return;
        }
        plugin.reloadAll();
        sender.sendMessage(plugin.msg("reloaded"));
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(plugin.parse("<dark_red><bold>HunterCompass Commands:</bold></dark_red>"));
        sender.sendMessage(plugin.parse("<gray>/hc give [player]</gray>"));
        sender.sendMessage(plugin.parse("<gray>/hc unlock</gray>"));
        sender.sendMessage(plugin.parse("<gray>/hc cancel [player]</gray>"));
        sender.sendMessage(plugin.parse("<gray>/hc strikes <player> [reset]</gray>"));
        sender.sendMessage(plugin.parse("<gray>/hc status</gray>"));
        sender.sendMessage(plugin.parse("<gray>/hc reload</gray>"));
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return List.of("give", "unlock", "cancel", "strikes", "status", "reload").stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        if (args.length == 2 && List.of("give", "cancel", "strikes").contains(args[0].toLowerCase(Locale.ROOT))) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    names.add(p.getName());
                }
            }
            return names;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("strikes")) {
            return "reset".startsWith(args[2].toLowerCase(Locale.ROOT)) ? List.of("reset") : List.of();
        }
        return List.of();
    }
}
