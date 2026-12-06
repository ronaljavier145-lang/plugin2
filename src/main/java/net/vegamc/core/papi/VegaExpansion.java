package net.vegamc.core.papi;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.vegamc.core.VegaCore;
import net.vegamc.core.clans.ClanModule;
import net.vegamc.core.stats.StatsManager;
import org.bukkit.OfflinePlayer;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Placeholders %vega_...%
 *
 * Jugador: level, xp, xp_next, kills, deaths, kdr, streak, best_streak, clan, clan_tag, clan_points,
 *          bounty_count, quests_done
 *          clan_display (con colores), clan_display_plain (sin colores)
 * Globales: koth_active, koth_active_display, koth_active_plain, koth_holder, koth_progress,
 *           airdrops_active, bounty_targets
 * Rankings: top_<level|kills|streak|best>_<N>_name / _value   (ej: %vega_top_kills_1_name%)
 *           clantop_<N>_name / _display / _tag / _points
 */
public final class VegaExpansion extends PlaceholderExpansion {
    private final VegaCore plugin;

    public VegaExpansion(VegaCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "vega";
    }

    @Override
    public String getAuthor() {
        return "VegaMC";
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        StatsManager sm = plugin.stats();
        String p = params.toLowerCase();

        // ---- globales ----
        switch (p) {
            case "koth_active" -> {
                return plugin.koth() == null || plugin.koth().activeName().isEmpty() ? "-" : plugin.koth().activeName();
            }
            case "koth_active_display" -> {
                return plugin.koth() == null || plugin.koth().activeName().isEmpty() ? "-" : plugin.koth().activeDisplayLegacy();
            }
            case "koth_active_plain" -> {
                return plugin.koth() == null || plugin.koth().activeName().isEmpty() ? "-" : plugin.koth().activeDisplayPlain();
            }
            case "koth_holder" -> {
                return plugin.koth() == null || plugin.koth().holderLabel().isEmpty() ? "-" : plugin.koth().holderLabel();
            }
            case "koth_progress" -> {
                return String.valueOf(plugin.koth() == null ? 0 : plugin.koth().progressPercent());
            }
            case "airdrops_active" -> {
                return String.valueOf(plugin.airdrops() == null ? 0 : plugin.airdrops().activeCount());
            }
            case "bounty_targets" -> {
                return String.valueOf(plugin.bounties() == null ? 0 : plugin.bounties().totalTargets());
            }
            default -> {
            }
        }

        // ---- rankings ----
        if (p.startsWith("top_")) {
            String[] parts = p.split("_"); // top, type, n, field
            if (parts.length != 4) return "";
            int n = parseIndex(parts[2]);
            if (n < 1) return "";
            List<Map.Entry<UUID, StatsManager.Stats>> list = sm.top(parts[1], n);
            if (list.size() < n) return parts[3].equals("name") ? "-" : "0";
            StatsManager.Stats st = list.get(n - 1).getValue();
            return parts[3].equals("name") ? st.name : String.valueOf(sm.valueOf(parts[1], st));
        }
        if (p.startsWith("clantop_")) {
            String[] parts = p.split("_"); // clantop, n, field
            if (parts.length != 3 || plugin.clans() == null) return "";
            int n = parseIndex(parts[1]);
            if (n < 1) return "";
            List<ClanModule.Clan> list = plugin.clans().top(n);
            if (list.size() < n) return parts[2].equals("points") ? "0" : "-";
            ClanModule.Clan c = list.get(n - 1);
            return switch (parts[2]) {
                case "name" -> c.name;
                case "display" -> c.displayLegacy();
                case "tag" -> c.tag;
                case "points" -> String.valueOf(c.points);
                default -> "";
            };
        }

        // ---- por jugador ----
        if (player == null) return "";
        UUID id = player.getUniqueId();
        StatsManager.Stats st = sm.get(id);
        ClanModule.Clan clan = plugin.clans() == null ? null : plugin.clans().clanOf(id);
        return switch (p) {
            case "level" -> String.valueOf(sm.level(st.xp));
            case "xp" -> String.valueOf(st.xp);
            case "xp_next" -> String.valueOf(sm.xpFor(sm.level(st.xp) + 1));
            case "kills" -> String.valueOf(st.kills);
            case "deaths" -> String.valueOf(st.deaths);
            case "kdr" -> String.valueOf(st.kdr());
            case "streak" -> String.valueOf(st.streak);
            case "best_streak" -> String.valueOf(st.bestStreak);
            case "clan" -> clan == null ? "-" : clan.name;
            case "clan_display" -> clan == null ? "-" : clan.displayLegacy();
            case "clan_display_plain" -> clan == null ? "-" : clan.displayPlain();
            case "clan_tag" -> clan == null ? "" : "[" + clan.tag + "]";
            case "clan_points" -> clan == null ? "0" : String.valueOf(clan.points);
            case "bounty_count" -> String.valueOf(plugin.bounties() == null ? 0 : plugin.bounties().countOn(id));
            case "quests_done" -> String.valueOf(plugin.quests() == null ? 0 : plugin.quests().doneCount(id));
            default -> null;
        };
    }

    private int parseIndex(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
