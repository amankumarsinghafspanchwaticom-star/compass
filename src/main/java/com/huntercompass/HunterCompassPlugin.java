package com.huntercompass;

import com.huntercompass.command.HunterCompassCommand;
import com.huntercompass.gui.TargetSelectGui;
import com.huntercompass.item.HunterCompassFactory;
import com.huntercompass.listener.CompassProtectionListener;
import com.huntercompass.listener.HuntListener;
import com.huntercompass.manager.CompassStateManager;
import com.huntercompass.manager.HuntSessionManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

public final class HunterCompassPlugin extends JavaPlugin {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    private HunterCompassFactory factory;
    private CompassStateManager stateManager;
    private HuntSessionManager huntManager;
    private TargetSelectGui targetGui;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.factory = new HunterCompassFactory(this);
        this.stateManager = new CompassStateManager(this, factory);
        this.huntManager = new HuntSessionManager(this, factory, stateManager);
        this.targetGui = new TargetSelectGui(this, factory, huntManager);

        this.stateManager.load();
        this.huntManager.startTasks();

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new CompassProtectionListener(this, factory, stateManager, huntManager), this);
        pm.registerEvents(new HuntListener(this, factory, stateManager, huntManager, targetGui), this);

        PluginCommand cmd = getCommand("huntercompass");
        if (cmd != null) {
            HunterCompassCommand executor = new HunterCompassCommand(this, factory, stateManager, huntManager);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        getLogger().info("HunterCompass v" + getPluginMeta().getVersion() + " enabled. Craft locked: "
                + stateManager.isCompassActive() + ", Current wielder: " + stateManager.getCurrentWielderName());
    }

    @Override
    public void onDisable() {
        if (huntManager != null) {
            huntManager.shutdown();
        }
        if (stateManager != null) {
            stateManager.save();
            stateManager.unregisterRecipe();
        }
    }

    public void reloadAll() {
        reloadConfig();
        stateManager.syncRecipeState();
    }

    public Component msg(String path) {
        String prefix = getConfig().getString("messages.prefix", "");
        String raw = getConfig().getString("messages." + path, "");
        return MINI_MESSAGE.deserialize(prefix + raw);
    }

    public Component rawMsg(String path) {
        String raw = getConfig().getString("messages." + path, "");
        return MINI_MESSAGE.deserialize(raw);
    }

    public Component parse(String miniMessage) {
        return MINI_MESSAGE.deserialize(miniMessage);
    }
}
