package net.vegamc.core.stats;

import net.vegamc.core.VegaCore;
import net.vegamc.core.util.Msg;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Punto central de kills: reparte cada muerte PvP a todos los modulos en orden. */
public final class PvpListener implements Listener {
    private final VegaCore plugin;
    /** killer -> (victima -> ultima vez) para evitar farmeo de la misma victima. */
    private final Map<UUID, Map<UUID, Long>> recent = new HashMap<>();

    public PvpListener(VegaCore plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        plugin.stats().get(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        recent.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        StatsManager sm = plugin.stats();

        // Las muertes dentro de un duelo no cuentan como kill/muerte normal.
        if (plugin.duels() != null && plugin.duels().consumeDuelDeath(victim.getUniqueId())) return;

        StatsManager.Stats vs = sm.get(victim);
        int victimStreak = vs.streak;
        vs.deaths++;
        vs.streak = 0;
        sm.dirty();

        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) return;

        // Anti-farmeo: la misma victima no cuenta dos veces en poco tiempo.
        long now = System.currentTimeMillis();
        long cooldown = plugin.getConfig().getLong("pvp.same-victim-cooldown-seconds", 120) * 1000L;
        Map<UUID, Long> mine = recent.computeIfAbsent(killer.getUniqueId(), k -> new HashMap<>());
        Long last = mine.put(victim.getUniqueId(), now);
        if (last != null && now - last < cooldown) {
            Msg.send(killer, "<gray>Esta kill no cuenta: mataste a <white>" + victim.getName() + "</white> hace muy poco.");
            return;
        }

        StatsManager.Stats ks = sm.get(killer);
        ks.kills++;
        ks.streak++;
        if (ks.streak > ks.bestStreak) ks.bestStreak = ks.streak;
        sm.dirty();

        long xp = plugin.getConfig().getLong("pvp.xp-per-kill", 10);
        if (plugin.killstreaks() != null) xp += plugin.killstreaks().xpBonus(ks.streak);
        sm.addXp(killer, xp);
        killer.sendActionBar(Msg.parse("<gold>Racha: <white>" + ks.streak + " <dark_gray>| <green>+" + xp + " XP"));

        if (plugin.effects() != null) plugin.effects().play(killer, victim.getLocation());
        if (plugin.clans() != null) plugin.clans().onKill(killer);
        if (plugin.bounties() != null) plugin.bounties().onKill(killer, victim);
        if (plugin.killstreaks() != null) plugin.killstreaks().onKill(killer, victim, ks.streak, victimStreak);
        if (plugin.quests() != null) {
            plugin.quests().add(killer, net.vegamc.core.quests.QuestType.KILLS, 1);
            plugin.quests().setMax(killer, net.vegamc.core.quests.QuestType.KILLSTREAK, ks.streak);
        }
    }
}
