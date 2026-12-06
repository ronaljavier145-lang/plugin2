package net.vegamc.core.util;

import net.vegamc.core.VegaCore;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Items que no se pudieron entregar (inventario lleno o jugador offline).
 * Se guardan en disco y se reclaman con /claim, asi nunca se pierde una recompensa.
 */
public final class PendingItems implements Listener, CommandExecutor {
    private final VegaCore plugin;
    private final DataFile file;

    public PendingItems(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("pending-items.yml");
    }

    /** Entrega al inventario; lo que no quepa (o si esta offline) queda guardado. */
    public void give(UUID id, ItemStack item) {
        if (Items.isEmpty(item)) return;
        Player p = Bukkit.getPlayer(id);
        if (p == null) {
            store(id, item.clone());
            return;
        }
        Map<Integer, ItemStack> left = p.getInventory().addItem(item.clone());
        if (!left.isEmpty()) {
            for (ItemStack l : left.values()) store(id, l);
            Msg.send(p, "<yellow>Tu inventario esta lleno. Usa <white>/claim</white> cuando tengas espacio.");
        }
    }

    private void store(UUID id, ItemStack item) {
        YamlConfiguration y = file.yaml();
        List<ItemStack> list = Items.readList(y.getList(id.toString()));
        list.add(item);
        y.set(id.toString(), list);
        file.dirty();
    }

    public int count(UUID id) {
        return Items.readList(file.yaml().getList(id.toString())).size();
    }

    public void claim(Player p) {
        YamlConfiguration y = file.yaml();
        List<ItemStack> list = Items.readList(y.getList(p.getUniqueId().toString()));
        if (list.isEmpty()) {
            Msg.send(p, "<gray>No tienes items pendientes.");
            return;
        }
        List<ItemStack> remaining = new ArrayList<>();
        int given = 0;
        for (ItemStack it : list) {
            Map<Integer, ItemStack> left = p.getInventory().addItem(it);
            if (left.isEmpty()) given++;
            else remaining.addAll(left.values());
        }
        y.set(p.getUniqueId().toString(), remaining.isEmpty() ? null : remaining);
        file.dirty();
        if (remaining.isEmpty()) Msg.send(p, "<green>Recibiste <white>" + given + "</white> items pendientes.");
        else Msg.send(p, "<yellow>Recibiste " + given + " items. Te faltan " + remaining.size() + ", libera espacio y vuelve a usar /claim.");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && count(p.getUniqueId()) > 0) {
                Msg.send(p, "<yellow>Tienes items pendientes. Usa <white>/claim</white> para recogerlos.");
            }
        }, 60L);
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Solo jugadores.");
            return true;
        }
        claim(p);
        return true;
    }
}
