package net.vegamc.core.stats;

import net.vegamc.core.VegaCore;
import net.vegamc.core.util.Msg;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class StatsCommand implements CommandExecutor, TabCompleter {
    private final VegaCore plugin;

    public StatsCommand(VegaCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        StatsManager sm = plugin.stats();

        if (a.length >= 1 && a[0].equalsIgnoreCase("top")) {
            String type = a.length >= 2 ? a[1].toLowerCase() : "level";
            if (!List.of("level", "kills", "streak", "best").contains(type)) {
                Msg.send(s, "<red>Uso: /vstats top <level|kills|streak|best>");
                return true;
            }
            Msg.send(s, "<gold>Top 10 - " + type);
            int i = 1;
            for (Map.Entry<UUID, StatsManager.Stats> e : sm.top(type, 10)) {
                Msg.raw(s, "<gray>" + i++ + ". <white>" + e.getValue().name + " <dark_gray>- <yellow>" + sm.valueOf(type, e.getValue()));
            }
            return true;
        }

        UUID target;
        if (a.length >= 1) {
            target = sm.findByName(a[0]);
            if (target == null) {
                Msg.send(s, "<red>No hay datos de ese jugador.");
                return true;
            }
        } else if (s instanceof Player p) {
            target = p.getUniqueId();
        } else {
            Msg.send(s, "<red>Uso: /vstats <jugador>");
            return true;
        }

        StatsManager.Stats st = sm.get(target);
        int lvl = sm.level(st.xp);
        long next = sm.xpFor(lvl + 1);
        Msg.raw(s, "<gradient:#ffb347:#ff5e62><bold>Stats de " + st.name + "</bold></gradient>");
        Msg.raw(s, "<gray>Nivel: <yellow>" + lvl + " <dark_gray>(" + st.xp + "/" + next + " XP)");
        Msg.raw(s, "<gray>Kills: <green>" + st.kills + " <gray>Muertes: <red>" + st.deaths + " <gray>KDR: <white>" + st.kdr());
        Msg.raw(s, "<gray>Racha: <gold>" + st.streak + " <gray>Mejor racha: <gold>" + st.bestStreak);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.add("top");
            out.addAll(plugin.stats().allNames());
        } else if (a.length == 2 && a[0].equalsIgnoreCase("top")) {
            out.addAll(List.of("level", "kills", "streak", "best"));
        }
        String prefix = a[a.length - 1].toLowerCase();
        out.removeIf(x -> !x.toLowerCase().startsWith(prefix));
        return out;
    }
}
