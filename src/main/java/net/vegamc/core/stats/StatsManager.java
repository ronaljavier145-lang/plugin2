package net.vegamc.core.stats;

import net.kyori.adventure.title.Title;
import net.vegamc.core.VegaCore;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.Msg;
import net.vegamc.core.util.Rewards;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Estadisticas PvP (kills, muertes, racha) y niveles por XP. */
public final class StatsManager {

    public static final class Stats {
        public String name = "?";
        public int kills;
        public int deaths;
        public int streak;
        public int bestStreak;
        public long xp;
        public String effect = "";

        public double kdr() {
            return deaths == 0 ? kills : Math.round(kills * 100.0 / deaths) / 100.0;
        }
    }

    private final VegaCore plugin;
    private final DataFile file;
    private final Map<UUID, Stats> map = new HashMap<>();

    private final Map<String, List<Map.Entry<UUID, Stats>>> topCache = new HashMap<>();
    private long topCacheTime;

    public StatsManager(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("players.yml");

        ConfigurationSection sec = file.yaml().getConfigurationSection("players");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(key);
                if (s == null) continue;
                try {
                    UUID id = UUID.fromString(key);
                    Stats st = new Stats();
                    st.name = s.getString("name", "?");
                    st.kills = s.getInt("kills");
                    st.deaths = s.getInt("deaths");
                    st.streak = s.getInt("streak");
                    st.bestStreak = s.getInt("best-streak");
                    st.xp = s.getLong("xp");
                    st.effect = s.getString("effect", "");
                    map.put(id, st);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        file.beforeSave(() -> {
            YamlConfiguration y = file.yaml();
            for (Map.Entry<UUID, Stats> e : map.entrySet()) {
                String p = "players." + e.getKey() + ".";
                Stats s = e.getValue();
                y.set(p + "name", s.name);
                y.set(p + "kills", s.kills);
                y.set(p + "deaths", s.deaths);
                y.set(p + "streak", s.streak);
                y.set(p + "best-streak", s.bestStreak);
                y.set(p + "xp", s.xp);
                y.set(p + "effect", s.effect);
            }
        });
    }

    public void dirty() {
        file.dirty();
    }

    public Stats get(UUID id) {
        return map.computeIfAbsent(id, k -> new Stats());
    }

    /** Obtiene las stats y mantiene actualizado el nombre. */
    public Stats get(Player p) {
        Stats s = get(p.getUniqueId());
        if (!p.getName().equals(s.name)) {
            s.name = p.getName();
            file.dirty();
        }
        return s;
    }

    public UUID findByName(String name) {
        for (Map.Entry<UUID, Stats> e : map.entrySet()) {
            if (e.getValue().name.equalsIgnoreCase(name)) return e.getKey();
        }
        return null;
    }

    public String nameOf(UUID id) {
        Stats s = map.get(id);
        return s == null ? "?" : s.name;
    }

    public List<String> allNames() {
        List<String> out = new ArrayList<>();
        for (Stats s : map.values()) out.add(s.name);
        return out;
    }

    // ---------- Niveles ----------

    private double curve() {
        return Math.max(1, plugin.getConfig().getDouble("levels.xp-curve", 50));
    }

    public int level(long xp) {
        return (int) Math.floor(Math.sqrt(xp / curve())) + 1;
    }

    /** XP total necesaria para alcanzar un nivel. */
    public long xpFor(int level) {
        return (long) (curve() * Math.pow(Math.max(0, level - 1), 2));
    }

    public void addXp(Player p, long amount) {
        if (amount <= 0) return;
        Stats s = get(p);
        int before = level(s.xp);
        s.xp += amount;
        int after = level(s.xp);
        file.dirty();
        for (int l = before + 1; l <= after; l++) levelUp(p, l);
    }

    private void levelUp(Player p, int level) {
        p.playSound(p.getLocation(), "entity.player.levelup", 1f, 1f);
        p.showTitle(Title.title(
                Msg.parse("<gold><bold>NIVEL " + level + "!"),
                Msg.parse("<gray>Subiste de nivel PvP"),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(500))));
        Rewards.give(plugin, p, plugin.getConfig().getConfigurationSection("levels.rewards." + level),
                Map.of("level", String.valueOf(level)));
    }

    // ---------- Rankings ----------

    /** type: level | kills | streak | best */
    public List<Map.Entry<UUID, Stats>> top(String type, int limit) {
        long now = System.currentTimeMillis();
        if (now - topCacheTime > 10_000) {
            topCache.clear();
            topCacheTime = now;
        }
        List<Map.Entry<UUID, Stats>> sorted = topCache.computeIfAbsent(type, t -> {
            Comparator<Stats> c = switch (t) {
                case "kills" -> Comparator.comparingInt(s -> s.kills);
                case "streak" -> Comparator.comparingInt(s -> s.streak);
                case "best" -> Comparator.comparingInt(s -> s.bestStreak);
                default -> Comparator.comparingLong(s -> s.xp);
            };
            List<Map.Entry<UUID, Stats>> list = new ArrayList<>(map.entrySet());
            list.sort((a, b) -> c.compare(b.getValue(), a.getValue()));
            return list;
        });
        return sorted.subList(0, Math.min(limit, sorted.size()));
    }

    public long valueOf(String type, Stats s) {
        return switch (type) {
            case "kills" -> s.kills;
            case "streak" -> s.streak;
            case "best" -> s.bestStreak;
            default -> level(s.xp);
        };
    }
}
