package net.vegamc.core;

import net.vegamc.core.airdrop.AirdropModule;
import net.vegamc.core.bounty.BountyModule;
import net.vegamc.core.clans.ClanModule;
import net.vegamc.core.duels.DuelModule;
import net.vegamc.core.effects.EffectsModule;
import net.vegamc.core.killstreak.KillstreakModule;
import net.vegamc.core.koth.KothModule;
import net.vegamc.core.papi.VegaExpansion;
import net.vegamc.core.quests.QuestModule;
import net.vegamc.core.stats.PvpListener;
import net.vegamc.core.stats.StatsCommand;
import net.vegamc.core.stats.StatsManager;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.GuiListener;
import net.vegamc.core.util.Msg;
import net.vegamc.core.util.PendingItems;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

public final class VegaCore extends JavaPlugin {
    private final List<DataFile> files = new ArrayList<>();

    private PendingItems pending;
    private StatsManager stats;
    private KillstreakModule killstreaks;
    private BountyModule bounties;
    private EffectsModule effects;
    private QuestModule quests;
    private ClanModule clans;
    private KothModule koth;
    private DuelModule duels;
    private AirdropModule airdrops;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Msg.init(getConfig());

        getServer().getPluginManager().registerEvents(new GuiListener(), this);

        pending = new PendingItems(this);
        getServer().getPluginManager().registerEvents(pending, this);
        cmd("claim", pending);

        stats = new StatsManager(this);
        cmd("vstats", new StatsCommand(this));

        // Orden importa: los modulos que otros usan van primero.
        if (enabled("killeffects")) effects = new EffectsModule(this);
        if (enabled("quests")) quests = new QuestModule(this);
        if (enabled("clans")) clans = new ClanModule(this);
        if (enabled("bounties")) bounties = new BountyModule(this);
        if (enabled("killstreaks")) killstreaks = new KillstreakModule(this);
        if (enabled("koth")) koth = new KothModule(this);
        if (enabled("duels")) duels = new DuelModule(this);
        if (enabled("airdrops")) airdrops = new AirdropModule(this);

        getServer().getPluginManager().registerEvents(new PvpListener(this), this);

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new VegaExpansion(this).register();
            getLogger().info("PlaceholderAPI detectado: placeholders %vega_...% registrados.");
        }

        // Guardado automatico cada 30s
        Bukkit.getScheduler().runTaskTimer(this, this::saveAll, 600L, 600L);
        getLogger().info("VegaCore activado.");
    }

    @Override
    public void onDisable() {
        if (airdrops != null) airdrops.disable();
        if (koth != null) koth.disable();
        if (duels != null) duels.disable();
        if (bounties != null) bounties.disable();
        if (clans != null) clans.disable();
        if (quests != null) quests.disable();
        for (DataFile f : files) f.saveNow();
    }

    private boolean enabled(String module) {
        return getConfig().getBoolean("modules." + module, true);
    }

    private void saveAll() {
        for (DataFile f : files) f.saveIfDirty();
    }

    /** Crea un archivo de datos que se guarda solo. */
    public DataFile dataFile(String name) {
        DataFile f = new DataFile(this, name);
        files.add(f);
        return f;
    }

    /** Registra el ejecutor (y tab-completer si lo implementa) de un comando de plugin.yml. */
    public void cmd(String name, CommandExecutor ex) {
        PluginCommand c = getCommand(name);
        if (c == null) {
            getLogger().warning("Comando no declarado en plugin.yml: " + name);
            return;
        }
        c.setExecutor(ex);
        if (ex instanceof TabCompleter t) c.setTabCompleter(t);
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length == 0) {
            Msg.send(s, "<gray>VegaCore " + getPluginMeta().getVersion() + " - <white>/vc reload</white>, <white>/vc save</white>");
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "reload" -> {
                reloadConfig();
                Msg.init(getConfig());
                Msg.send(s, "<green>Config recargada. (Los modulos se activan/desactivan al reiniciar)");
            }
            case "save" -> {
                for (DataFile f : files) f.saveNow();
                Msg.send(s, "<green>Datos guardados.");
            }
            default -> Msg.send(s, "<red>Uso: /vc <reload|save>");
        }
        return true;
    }

    public PendingItems pending() { return pending; }
    public StatsManager stats() { return stats; }
    public KillstreakModule killstreaks() { return killstreaks; }
    public BountyModule bounties() { return bounties; }
    public EffectsModule effects() { return effects; }
    public QuestModule quests() { return quests; }
    public ClanModule clans() { return clans; }
    public KothModule koth() { return koth; }
    public DuelModule duels() { return duels; }
    public AirdropModule airdrops() { return airdrops; }
}
