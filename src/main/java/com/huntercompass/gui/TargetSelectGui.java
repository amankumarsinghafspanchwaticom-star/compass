package com.huntercompass.gui;

import com.huntercompass.HunterCompassPlugin;
import com.huntercompass.item.HunterCompassFactory;
import com.huntercompass.manager.HuntSessionManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class TargetSelectGui {

    public static final int GUI_SIZE = 54;
    public static final int PAGE_SLOTS = 45;
    public static final int BTN_PREV = 45;
    public static final int BTN_INFO = 49;
    public static final int BTN_NEXT = 53;

    private final HunterCompassPlugin plugin;
    private final HunterCompassFactory factory;
    private final HuntSessionManager huntManager;
    private final NamespacedKey targetUuidKey;

    public TargetSelectGui(
            HunterCompassPlugin plugin,
            HunterCompassFactory factory,
            HuntSessionManager huntManager
    ) {
        this.plugin = plugin;
        this.factory = factory;
        this.huntManager = huntManager;
        this.targetUuidKey = new NamespacedKey(plugin, "gui_target_uuid");
    }

    public UUID readTargetUuid(ItemStack clicked) {
        if (clicked == null || !clicked.hasItemMeta()) {
            return null;
        }
        String raw = clicked.getItemMeta().getPersistentDataContainer().get(targetUuidKey, PersistentDataType.STRING);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public void open(Player hunter, ItemStack compass, int page) {
        if (hunter == null || !factory.isHunterCompass(compass)) {
            return;
        }

        List<Player> candidates = collectCandidates(hunter);
        if (candidates.isEmpty()) {
            hunter.sendActionBar(plugin.rawMsg("no-online-targets"));
            hunter.playSound(hunter.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.8f);
            return;
        }

        int totalPages = Math.max(1, (int) Math.ceil(candidates.size() / (double) PAGE_SLOTS));
        int safePage = Math.max(0, Math.min(totalPages - 1, page));

        String compassUid = factory.getOrAssignUid(compass);
        TargetGuiHolder holder = new TargetGuiHolder(safePage, compassUid);
        Component title = plugin.parse("<dark_red><bold>Hunter Compass</bold></dark_red> <dark_gray>»</dark_gray> <gray>Select Target (" + (safePage + 1) + "/" + totalPages + ")</gray>");
        Inventory inv = Bukkit.createInventory(holder, GUI_SIZE, title);
        holder.setInventory(inv);

        int start = safePage * PAGE_SLOTS;
        int end = Math.min(candidates.size(), start + PAGE_SLOTS);
        for (int i = start; i < end; i++) {
            Player candidate = candidates.get(i);
            inv.setItem(i - start, buildPlayerHead(hunter, candidate));
        }

        ItemStack filler = createPane(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int s = 45; s < GUI_SIZE; s++) {
            inv.setItem(s, filler);
        }

        if (safePage > 0) {
            inv.setItem(BTN_PREV, createPane(Material.ARROW, "<yellow><bold>« Previous Page</bold></yellow>", List.of()));
        }
        inv.setItem(BTN_INFO, createPane(
                Material.COMPASS,
                "<gold><bold>Select a Target</bold></gold>",
                List.of(
                        "<gray>Click any online player to begin hunting.</gray>",
                        "<gray>Must be in the <white>same dimension</white>.</gray>",
                        "<dark_gray>No distance shown until within 500 blocks.</dark_gray>"
                )
        ));
        if (safePage < totalPages - 1) {
            inv.setItem(BTN_NEXT, createPane(Material.ARROW, "<yellow><bold>Next Page »</bold></yellow>", List.of()));
        }

        hunter.openInventory(inv);
        hunter.playSound(hunter.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.15f);
    }

    private List<Player> collectCandidates(Player hunter) {
        boolean excludeCreative = plugin.getConfig().getBoolean("hunt.exclude-creative-targets", false);
        List<Player> list = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getUniqueId().equals(hunter.getUniqueId())) {
                continue;
            }
            if (p.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            if (excludeCreative && p.getGameMode() == GameMode.CREATIVE) {
                continue;
            }
            if (p.hasPermission("huntercompass.exempt")) {
                continue;
            }
            if (!hunter.canSee(p)) {
                continue;
            }
            list.add(p);
        }
        list.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    private ItemStack buildPlayerHead(Player hunter, Player target) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD, 1);
        ItemMeta rawMeta = head.getItemMeta();
        if (rawMeta instanceof SkullMeta meta) {
            meta.setOwningPlayer(target);
            meta.displayName(plugin.parse("<red><bold>" + target.getName() + "</bold></red>")
                    .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));

            List<Component> lore = new ArrayList<>();
            boolean sameDim = hunter.getWorld().getUID().equals(target.getWorld().getUID());
            if (huntManager.isBeingHunted(target.getUniqueId())) {
                lore.add(noItalic("<dark_red>Already being hunted</dark_red>"));
            } else if (!sameDim) {
                lore.add(noItalic("<red>Different Dimension</red>"));
                lore.add(noItalic("<dark_gray>You must be in the same dimension to hunt.</dark_gray>"));
            } else {
                lore.add(noItalic("<green>Click to Hunt</green>"));
            }

            meta.lore(lore);
            meta.getPersistentDataContainer().set(targetUuidKey, PersistentDataType.STRING, target.getUniqueId().toString());
            head.setItemMeta(meta);
        }
        return head;
    }

    private ItemStack createPane(Material mat, String name, List<String> loreLines) {
        ItemStack item = new ItemStack(mat, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(noItalic(name));
            if (!loreLines.isEmpty()) {
                meta.lore(loreLines.stream().map(this::noItalic).toList());
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private Component noItalic(String mini) {
        return plugin.parse(mini).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
