package net.vegamc.core.quests;

import net.vegamc.core.VegaCore;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.Gui;
import net.vegamc.core.util.Items;
import net.vegamc.core.util.Msg;
import net.vegamc.core.util.Rewards;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Misiones diarias: cada jugador recibe N misiones al azar del pool y se reinician cada dia. */
public final class QuestModule implements CommandExecutor {

    private static final class PlayerQuests {
        String date = "";
        List<String> ids = new ArrayList<>();
        Map<String, Integer> progress = new HashMap<>();
        Set<String> done = new HashSet<>();
    }

    private final VegaCore plugin;
    private final DataFile file;
    private final Map<UUID, PlayerQuests> map = new HashMap<>();

    public QuestModule(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("quest-progress.yml");
        load();
        file.beforeSave(this::write);
        plugin.cmd("quests", this);
    }

    public void disable() {
    }

    private void load() {
        ConfigurationSection root = file.yaml().getConfigurationSection("players");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                UUID id = UUID.fromString(k);
                PlayerQuests q = new PlayerQuests();
                q.date = s.getString("date", "");
                q.ids = new ArrayList<>(s.getStringList("ids"));
                q.done = new HashSet<>(s.getStringList("done"));
                ConfigurationSection pr = s.getConfigurationSection("progress");
                if (pr != null) for (String qid : pr.getKeys(false)) q.progress.put(qid, pr.getInt(qid));
                map.put(id, q);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void write() {
        YamlConfiguration y = file.yaml();
        y.set("players", null);
        for (Map.Entry<UUID, PlayerQuests> e : map.entrySet()) {
            String p = "players." + e.getKey() + ".";
            PlayerQuests q = e.getValue();
            y.set(p + "date", q.date);
            y.set(p + "ids", q.ids);
            y.set(p + "done", new ArrayList<>(q.done));
            for (Map.Entry<String, Integer> pe : q.progress.entrySet()) y.set(p + "progress." + pe.getKey(), pe.getValue());
        }
    }

    private ConfigurationSection pool() {
        return plugin.getConfig().getConfigurationSection("quests.pool");
    }

    private String today() {
        String tz = plugin.getConfig().getString("quests.timezone", "America/New_York");
        try {
            return LocalDate.now(ZoneId.of(tz)).toString();
        } catch (DateTimeException ex) {
            return LocalDate.now().toString();
        }
    }

    /** Devuelve las misiones del jugador, generando las de hoy si hace falta. */
    private PlayerQuests ensure(UUID id) {
        PlayerQuests q = map.computeIfAbsent(id, k -> new PlayerQuests());
        String today = today();
        if (!today.equals(q.date)) {
            q.date = today;
            q.progress.clear();
            q.done.clear();
            q.ids.clear();
            ConfigurationSection pool = pool();
            if (pool != null) {
                List<String> keys = new ArrayList<>(pool.getKeys(false));
                Collections.shuffle(keys);
                int n = Math.min(keys.size(), plugin.getConfig().getInt("quests.per-day", 3));
                q.ids.addAll(keys.subList(0, n));
            }
            file.dirty();
        }
        return q;
    }

    private QuestType typeOf(ConfigurationSection s) {
        try {
            return QuestType.valueOf(s.getString("type", "").toUpperCase());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Suma progreso (kills, victorias, etc). */
    public void add(Player p, QuestType type, int amount) {
        update(p, type, amount, false);
    }

    /** Fija el progreso al maximo alcanzado (para rachas). */
    public void setMax(Player p, QuestType type, int value) {
        update(p, type, value, true);
    }

    private void update(Player p, QuestType type, int value, boolean max) {
        ConfigurationSection pool = pool();
        if (pool == null) return;
        PlayerQuests q = ensure(p.getUniqueId());
        for (String id : q.ids) {
            if (q.done.contains(id)) continue;
            ConfigurationSection s = pool.getConfigurationSection(id);
            if (s == null || typeOf(s) != type) continue;
            int current = q.progress.getOrDefault(id, 0);
            int next = max ? Math.max(current, value) : current + value;
            if (next == current) continue;
            q.progress.put(id, next);
            file.dirty();
            if (next >= s.getInt("amount", 1)) complete(p, q, id, s);
        }
    }

    private void complete(Player p, PlayerQuests q, String id, ConfigurationSection s) {
        q.done.add(id);
        file.dirty();
        String name = s.getString("name", id);
        Msg.send(p, "<green>Mision completada: <white>" + name);
        p.playSound(p.getLocation(), "ui.toast.challenge_complete", 1f, 1f);
        Rewards.give(plugin, p, s.getConfigurationSection("rewards"), Map.of("quest", name));
    }

    public int doneCount(UUID id) {
        return ensure(id).done.size();
    }

    // ---------- GUI ----------

    @Override
    public boolean onCommand(CommandSender sender, Command c, String label, String[] a) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Solo jugadores.");
            return true;
        }
        ConfigurationSection pool = pool();
        PlayerQuests q = ensure(p.getUniqueId());
        if (pool == null || q.ids.isEmpty()) {
            Msg.send(p, "<gray>No hay misiones disponibles hoy.");
            return true;
        }
        Gui gui = new Gui(27, Msg.parse("<dark_green>Misiones diarias"));
        int n = q.ids.size();
        int start = 9 + Math.max(0, (9 - n) / 2);
        for (int i = 0; i < n && i < 9; i++) {
            String id = q.ids.get(i);
            ConfigurationSection s = pool.getConfigurationSection(id);
            if (s == null) continue;
            int need = s.getInt("amount", 1);
            int have = Math.min(need, q.progress.getOrDefault(id, 0));
            boolean done = q.done.contains(id);
            Material icon = Material.matchMaterial(s.getString("icon", "PAPER"));
            if (icon == null) icon = Material.PAPER;

            int filled = (int) Math.round(10.0 * have / need);
            String bar = "<green>" + "|".repeat(filled) + "<dark_gray>" + "|".repeat(10 - filled);
            List<String> lore = new ArrayList<>();
            lore.add("<gray>" + s.getString("description", ""));
            lore.add("");
            lore.add(bar + " <white>" + have + "/" + need);
            lore.add(done ? "<green>Completada" : "<yellow>En progreso");
            gui.getInventory().setItem(start + i,
                    Items.icon(icon, (done ? "<green>" : "<yellow>") + s.getString("name", id), lore, done));
        }
        p.openInventory(gui.getInventory());
        return true;
    }
}
