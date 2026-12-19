package net.vegamc.core.util;

import net.vegamc.core.VegaCore;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;

public final class Rewards {
    private Rewards() {}

    public static void give(VegaCore plugin, Player p, ConfigurationSection sec, Map<String, String> vars) {
        if (sec == null) return;
        Map<String, String> v = new HashMap<>();
        if (vars != null) v.putAll(vars);
        v.put("player", p.getName());

        for (String spec : sec.getStringList("items")) {
            ItemStack it = Items.parse(spec);
            if (it == null) {
                plugin.getLogger().warning("Item invalido en config: " + spec);
                continue;
            }
            plugin.pending().give(p.getUniqueId(), it);
        }
        for (String cmd : sec.getStringList("commands")) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), apply(cmd, v));
        }
        String msg = sec.getString("message");
        if (msg != null && !msg.isBlank()) Msg.send(p, apply(msg, v));
        String bc = sec.getString("broadcast");
        if (bc != null && !bc.isBlank()) Msg.broadcast(apply(bc, v));
    }

    public static String apply(String s, Map<String, String> vars) {
        for (Map.Entry<String, String> e : vars.entrySet()) {
            s = s.replace("{" + e.getKey() + "}", e.getValue());
        }
        return s;
    }
}
