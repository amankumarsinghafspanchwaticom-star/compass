package com.huntercompass.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

public final class TargetGuiHolder implements InventoryHolder {

    private final int page;
    private final String compassUid;
    private Inventory inventory;

    public TargetGuiHolder(int page, String compassUid) {
        this.page = page;
        this.compassUid = compassUid;
    }

    public int getPage() {
        return page;
    }

    public String getCompassUid() {
        return compassUid;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
