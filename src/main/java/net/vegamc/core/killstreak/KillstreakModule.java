package net.vegamc.core.killstreak;

import net.vegamc.core.VegaCore;
import net.vegamc.core.util.Rewards;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.Map;

/** Premios por rachas, "shutdown" de rachas enemigas y bounty automatico al server. */
public final class KillstreakModule {
    private final VegaCore plugin;

    public KillstreakModule(VegaCore plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        return plugin.getConfig().getConfigurationSection("killstreaks");
    }

    /** XP extra por kill segun la racha actual. */
    public int xpBonus(int streak) {
        ConfigurationSection c = cfg();
        if (c == null) return 0;
        int per = c.getInt("xp-bonus-per-streak", 2);
        int cap = c.getInt("xp-bonus-cap", 40);
        return Math.min(cap, per * Math.max(0, streak - 1));
    }

    public void onKill(Player killer, Player victim, int streak, int victimStreak) {
        ConfigurationSection c = cfg();
        if (c == null) return;
        Map<String, String> vars = Map.of(
                "victim", victim.getName(),
                "streak", String.valueOf(streak),
                "victim_streak", String.valueOf(victimStreak));

        // Hitos de racha (5, 10, 25...)
        ConfigurationSection ms = c.getConfigurationSection("milestones");
        String key = String.valueOf(streak);
        if (ms != null && ms.isConfigurationSection(key)) {
            Rewards.give(plugin, killer, ms.getConfigurationSection(key), vars);
            killer.playSound(killer.getLocation(), "ui.toast.challenge_complete", 1f, 1f);
        }

        // Cortar la racha de alguien
        if (victimStreak >= c.getInt("shutdown.min-streak", 5)) {
            Rewards.give(plugin, killer, c.getConfigurationSection("shutdown"), vars);
        }

        // Bounty automatico del server para quien lleva una racha larga
        ConfigurationSection ab = c.getConfigurationSection("auto-bounty");
        if (ab != null && ab.getBoolean("enabled", true) && plugin.bounties() != null) {
            int every = ab.getInt("every", 10);
            if (every > 0 && streak >= every && streak % every == 0) {
                plugin.bounties().addServerBounty(killer, ab.getStringList("items"), streak);
            }
        }
    }
}
