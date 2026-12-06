package net.vegamc.core.util;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.function.Consumer;

/** Inventario propio de VegaCore (bloqueado por defecto = solo lectura). */
public final class Gui implements InventoryHolder {
    private final Inventory inventory;
    private boolean locked = true;
    private Consumer<InventoryClickEvent> clickHandler;
    private Consumer<InventoryCloseEvent> closeHandler;

    public Gui(int size, Component title) {
        this.inventory = Bukkit.createInventory(this, size, title);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public Gui locked(boolean locked) {
        this.locked = locked;
        return this;
    }

    public Gui onClick(Consumer<InventoryClickEvent> h) {
        this.clickHandler = h;
        return this;
    }

    public Gui onClose(Consumer<InventoryCloseEvent> h) {
        this.closeHandler = h;
        return this;
    }

    boolean isLocked() {
        return locked;
    }

    Consumer<InventoryClickEvent> clickHandler() {
        return clickHandler;
    }

    Consumer<InventoryCloseEvent> closeHandler() {
        return closeHandler;
    }
}
