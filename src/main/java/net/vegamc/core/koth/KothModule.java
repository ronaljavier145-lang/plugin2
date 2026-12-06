package net.vegamc.core.koth;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.vegamc.core.VegaCore;
import net.vegamc.core.clans.ClanModule;
import net.vegamc.core.quests.QuestType;
import net.vegamc.core.util.Colors;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.Gui;
import net.vegamc.core.util.Items;
import net.vegamc.core.util.Locs;
import net.vegamc.core.util.Msg;
import net.vegamc.core.util.Rewards;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * KOTH: zona cuboide definida por ti. Gana quien (jugador o clan) la mantenga sin ser disputado
 * durante el tiempo de captura. El premio es el loot que configures + comandos/items de config.yml.
 */
public final class KothModule implements CommandExecutor, TabCompleter, Listener {

    private static final class Koth {
        final String name;
        Location p1;
        Location p2;
        List<ItemStack> loot = new ArrayList<>();
        String displayName = "";     // nombre visible con colores (&a, &#RRGGBB); vacio = name
        int captureSeconds = 0;      // 0 = usa koth.capture-seconds de config
        String barColor = "YELLOW";  // PINK, BLUE, RED, GREEN, YELLOW, PURPLE, WHITE

        Koth(String name) {
            this.name = name;
        }

        String display() {
            return displayName == null || displayName.isBlank() ? name : displayName;
        }

        String displayMini() {
            return Colors.mini(display());
        }

        BossBar.Color color() {
            try {
                return BossBar.Color.valueOf(barColor.toUpperCase());
            } catch (IllegalArgumentException ex) {
                return BossBar.Color.YELLOW;
            }
        }

        boolean ready() {
            return p1 != null && p2 != null && p1.getWorld().equals(p2.getWorld());
        }

        boolean contains(Location l) {
            if (!ready() || !l.getWorld().equals(p1.getWorld())) return false;
            double minX = Math.min(p1.getBlockX(), p2.getBlockX());
            double maxX = Math.max(p1.getBlockX(), p2.getBlockX()) + 1;
            double minY = Math.min(p1.getBlockY(), p2.getBlockY());
            double maxY = Math.max(p1.getBlockY(), p2.getBlockY()) + 1;
            double minZ = Math.min(p1.getBlockZ(), p2.getBlockZ());
            double maxZ = Math.max(p1.getBlockZ(), p2.getBlockZ()) + 1;
            return l.getX() >= minX && l.getX() < maxX
                    && l.getY() >= minY && l.getY() < maxY
                    && l.getZ() >= minZ && l.getZ() < maxZ;
        }

        Location center() {
            return new Location(p1.getWorld(),
                    (p1.getBlockX() + p2.getBlockX()) / 2.0 + 0.5,
                    Math.max(p1.getBlockY(), p2.getBlockY()),
                    (p1.getBlockZ() + p2.getBlockZ()) / 2.0 + 0.5);
        }
    }

    private final VegaCore plugin;
    private final DataFile file;
    private final Map<String, Koth> koths = new LinkedHashMap<>();

    // Estado del evento activo
    private Koth active;
    private String capKey;
    private String capLabel;
    private UUID capPlayer;
    private int progress;
    private int elapsed;
    private BukkitTask task;
    private BossBar bar;
    private int rotation;

    public KothModule(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("koth.yml");
        load();
        file.beforeSave(this::write);
        plugin.cmd("koth", this);
        Bukkit.getPluginManager().registerEvents(this, plugin);

        long period = Math.max(1, plugin.getConfig().getLong("koth.auto.interval-minutes", 60)) * 1200L;
        Bukkit.getScheduler().runTaskTimer(plugin, this::autoStart, period, period);
    }

    public void disable() {
        stop(false);
    }

    public String activeName() {
        return active == null ? "" : active.name;
    }

    /** Nombre visible con colores en formato clasico (para PlaceholderAPI). */
    public String activeDisplayLegacy() {
        return active == null ? "" : Colors.legacy(active.display());
    }

    public String activeDisplayPlain() {
        return active == null ? "" : Colors.plain(active.display());
    }

    /** Quien esta capturando (jugador o clan), sin colores. Vacio si nadie. */
    public String holderLabel() {
        return active == null || capLabel == null ? "" : capLabel;
    }

    /** Progreso de captura 0-100. */
    public int progressPercent() {
        if (active == null) return 0;
        int need = captureNeeded(active);
        return Math.min(100, Math.max(0, (int) Math.round(progress * 100.0 / need)));
    }

    private int captureNeeded(Koth k) {
        int s = k.captureSeconds > 0 ? k.captureSeconds : plugin.getConfig().getInt("koth.capture-seconds", 180);
        return Math.max(5, s);
    }

    // ---------- Persistencia ----------

    private void load() {
        ConfigurationSection root = file.yaml().getConfigurationSection("koths");
        if (root == null) return;
        for (String name : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(name);
            if (s == null) continue;
            Koth k = new Koth(name);
            k.p1 = Locs.get(s, "pos1");
            k.p2 = Locs.get(s, "pos2");
            k.loot = Items.readList(s.getList("loot"));
            k.displayName = s.getString("display-name", "");
            k.captureSeconds = s.getInt("capture-seconds", 0);
            k.barColor = s.getString("bar-color", "YELLOW");
            koths.put(name.toLowerCase(), k);
        }
    }

    private void write() {
        YamlConfiguration y = file.yaml();
        y.set("koths", null);
        for (Koth k : koths.values()) {
            String p = "koths." + k.name;
            if (k.p1 != null) Locs.put(y, p + ".pos1", k.p1);
            if (k.p2 != null) Locs.put(y, p + ".pos2", k.p2);
            y.set(p + ".loot", k.loot);
            y.set(p + ".display-name", k.displayName);
            y.set(p + ".capture-seconds", k.captureSeconds);
            y.set(p + ".bar-color", k.barColor);
        }
    }

    // ---------- Evento ----------

    private void autoStart() {
        if (!plugin.getConfig().getBoolean("koth.auto.enabled", false) || active != null) return;
        List<Koth> ready = new ArrayList<>();
        for (Koth k : koths.values()) if (k.ready()) ready.add(k);
        if (ready.isEmpty()) return;
        start(ready.get(rotation++ % ready.size()));
    }

    private void start(Koth k) {
        if (active != null) return;
        active = k;
        capKey = null;
        capPlayer = null;
        progress = 0;
        elapsed = 0;
        capLabel = null;
        bar = BossBar.bossBar(Msg.parse("<gold>KOTH <white>" + k.displayMini()), 0f, k.color(), BossBar.Overlay.PROGRESS);
        for (Player p : Bukkit.getOnlinePlayers()) p.showBossBar(bar);
        Location c = k.center();
        Msg.broadcast("<gold><bold>KOTH <reset><white>" + k.displayMini() + " <gray>empezo! Zona en <white>" + c.getBlockX() + ", "
                + c.getBlockY() + ", " + c.getBlockZ() + " <gray>(" + c.getWorld().getName() + ")");
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    private void stop(boolean announce) {
        if (task != null) task.cancel();
        task = null;
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
            bar = null;
        }
        if (announce && active != null) Msg.broadcast("<gray>El KOTH <white>" + active.displayMini() + " <gray>termino sin ganador.");
        active = null;
        capLabel = null;
        capKey = null;
        capPlayer = null;
        progress = 0;
    }

    private String keyOf(Player p) {
        ClanModule.Clan clan = plugin.clans() == null ? null : plugin.clans().clanOf(p.getUniqueId());
        return clan != null ? "c:" + clan.name.toLowerCase() : "p:" + p.getUniqueId();
    }

    private String labelOf(Player p) {
        ClanModule.Clan clan = plugin.clans() == null ? null : plugin.clans().clanOf(p.getUniqueId());
        return clan != null ? "Clan " + clan.displayMini() : p.getName();
    }

    private String plainLabelOf(Player p) {
        ClanModule.Clan clan = plugin.clans() == null ? null : plugin.clans().clanOf(p.getUniqueId());
        return clan != null ? "Clan " + clan.displayPlain() : p.getName();
    }

    private void tick() {
        if (active == null || !active.ready()) {
            stop(false);
            return;
        }
        elapsed++;
        int need = captureNeeded(active);
        int maxSeconds = plugin.getConfig().getInt("koth.max-duration-minutes", 30) * 60;

        Map<String, List<Player>> groups = new HashMap<>();
        for (Player p : active.p1.getWorld().getPlayers()) {
            if (p.isDead()) continue;
            if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) continue;
            if (plugin.duels() != null && plugin.duels().isInDuel(p.getUniqueId())) continue;
            if (!active.contains(p.getLocation())) continue;
            groups.computeIfAbsent(keyOf(p), k -> new ArrayList<>()).add(p);
        }

        String status;
        List<Player> holders = capKey == null ? null : groups.get(capKey);

        // El que capturaba se fue de la zona: se reinicia el control.
        if (capKey != null && holders == null) {
            if (groups.isEmpty()) Msg.broadcast("<gray>La zona del KOTH <white>" + active.displayMini() + " <gray>quedo libre.");
            capKey = null;
            capLabel = null;
            capPlayer = null;
            progress = 0;
        }

        if (holders != null) {
            // Quien ya capturaba sigue dentro: el contador NO se detiene aunque entren otros.
            boolean stillThere = false;
            for (Player p : holders) if (p.getUniqueId().equals(capPlayer)) stillThere = true;
            if (!stillThere) capPlayer = holders.get(0).getUniqueId();
            capLabel = plainLabelOf(holders.get(0));
            int intruders = groups.size() - 1;
            boolean keepGoing = plugin.getConfig().getBoolean("koth.keep-capturing-when-contested", true);
            if (intruders > 0 && !keepGoing) {
                status = "<red>Disputada";
            } else {
                progress++;
                status = "<green>" + labelOf(holders.get(0)) + " <gray>" + Locs.mmss(need - progress)
                        + (intruders > 0 ? " <red>(" + intruders + " intentando quitarla)" : "");
            }
            if (progress >= need) {
                win(holders);
                return;
            }
        } else if (groups.isEmpty()) {
            status = "<gray>Zona libre";
        } else if (groups.size() > 1) {
            // Nadie la tenia y entraron varios a la vez: disputada hasta que quede uno.
            status = "<red>Disputada";
        } else {
            Map.Entry<String, List<Player>> only = groups.entrySet().iterator().next();
            List<Player> group = only.getValue();
            capKey = only.getKey();
            capPlayer = group.get(0).getUniqueId();
            progress = 1;
            capLabel = plainLabelOf(group.get(0));
            Msg.broadcast("<yellow>" + labelOf(group.get(0)) + " <gray>empezo a capturar <gold>" + active.displayMini());
            status = "<green>" + labelOf(group.get(0)) + " <gray>" + Locs.mmss(need - progress);
            if (progress >= need) {
                win(group);
                return;
            }
        }

        bar.name(Msg.parse("<gold>KOTH <white>" + active.displayMini() + " <dark_gray>| " + status));
        bar.progress(Math.min(1f, Math.max(0f, progress / (float) need)));

        if (elapsed >= maxSeconds) stop(true);
    }

    private void win(List<Player> winners) {
        Koth k = active;
        Player main = winners.get(0);
        for (Player p : winners) {
            if (p.getUniqueId().equals(capPlayer)) {
                main = p;
                break;
            }
        }
        String label = labelOf(main);
        stop(false);

        Msg.broadcast("<gold><bold>" + label + " <reset><yellow>capturo el KOTH <white>" + k.displayMini() + "<yellow>!");
        for (ItemStack it : k.loot) plugin.pending().give(main.getUniqueId(), it.clone());
        ConfigurationSection rewards = plugin.getConfig().getConfigurationSection("koth.rewards");
        for (Player w : winners) {
            Rewards.give(plugin, w, rewards, Map.of("koth", k.name, "koth_display", Colors.plain(k.display())));
            if (plugin.quests() != null) plugin.quests().add(w, QuestType.KOTH_WINS, 1);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (bar != null) e.getPlayer().showBossBar(bar);
    }

    // ---------- Comandos ----------

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length >= 2 && a[0].equalsIgnoreCase("info") && s.hasPermission("vegacore.admin")) {
            Koth k = koths.get(a[1].toLowerCase());
            if (k == null) {
                Msg.send(s, "<red>Ese KOTH no existe.");
                return true;
            }
            Msg.send(s, "<gold>KOTH <white>" + k.name + " <gray>- nombre visible: <white>" + k.displayMini());
            Msg.send(s, "<gray>Tiempo de captura: <white>" + captureNeeded(k) + "s"
                    + (k.captureSeconds > 0 ? " <gray>(propio)" : " <gray>(el global de config)"));
            Msg.send(s, "<gray>Color de barra: <white>" + k.color().name().toLowerCase()
                    + " <gray>Loot: <white>" + k.loot.size() + " stacks <gray>Listo: " + (k.ready() ? "<green>si" : "<red>no"));
            return true;
        }
        if (a.length == 0 || a[0].equalsIgnoreCase("info")) {
            if (active == null) {
                Msg.send(s, "<gray>No hay ningun KOTH activo. <white>/koth list");
            } else {
                Location ctr = active.center();
                Msg.send(s, "<gold>KOTH activo: <white>" + active.displayMini() + " <gray>en " + Locs.pretty(ctr));
            }
            return true;
        }
        String sub = a[0].toLowerCase();
        if (sub.equals("list")) {
            Msg.send(s, "<gold>KOTHs: <white>" + (koths.isEmpty() ? "ninguno" : String.join(", ", koths.keySet())));
            return true;
        }
        if (!s.hasPermission("vegacore.admin")) {
            Msg.send(s, "<red>No tienes permiso.");
            return true;
        }
        switch (sub) {
            case "stop" -> {
                if (active == null) Msg.send(s, "<red>No hay KOTH activo.");
                else {
                    stop(true);
                    Msg.send(s, "<green>KOTH detenido.");
                }
            }
            case "create", "delete", "setpos1", "setpos2", "loot", "start", "tp", "displayname", "time", "barcolor" -> admin(s, sub, a);
            default -> Msg.send(s, "<red>Subcomandos: list, info, create, delete, setpos1, setpos2, loot, start, stop, tp, displayname, time, barcolor");
        }
        return true;
    }

    private void admin(CommandSender s, String sub, String[] a) {
        if (a.length < 2) {
            Msg.send(s, "<red>Uso: /koth " + sub + " <nombre>");
            return;
        }
        String key = a[1].toLowerCase();
        if (sub.equals("create")) {
            if (koths.containsKey(key)) {
                Msg.send(s, "<red>Ya existe.");
                return;
            }
            koths.put(key, new Koth(a[1]));
            file.dirty();
            Msg.send(s, "<green>KOTH creado. Ahora usa /koth setpos1 " + a[1] + " y /koth setpos2 " + a[1]);
            return;
        }
        Koth k = koths.get(key);
        if (k == null) {
            Msg.send(s, "<red>Ese KOTH no existe.");
            return;
        }
        switch (sub) {
            case "delete" -> {
                if (active == k) stop(false);
                koths.remove(key);
                file.dirty();
                Msg.send(s, "<green>KOTH eliminado.");
            }
            case "displayname" -> {
                if (a.length < 3) {
                    Msg.send(s, "<red>Uso: /koth displayname <koth> <texto|reset> <gray>(acepta &a, &l, &#RRGGBB)");
                    return;
                }
                String raw = String.join(" ", Arrays.copyOfRange(a, 2, a.length)).trim();
                k.displayName = raw.equalsIgnoreCase("reset") ? "" : raw;
                file.dirty();
                Msg.send(s, "<green>Nombre visible: <white>" + k.displayMini());
            }
            case "time" -> {
                int secs;
                try {
                    secs = a.length >= 3 ? Integer.parseInt(a[2]) : -1;
                } catch (NumberFormatException ex) {
                    secs = -1;
                }
                if (secs < 0) {
                    Msg.send(s, "<red>Uso: /koth time <koth> <segundos> <gray>(0 = usar el tiempo global)");
                    return;
                }
                k.captureSeconds = secs;
                file.dirty();
                Msg.send(s, "<green>Tiempo de captura de " + k.name + ": <white>" + captureNeeded(k) + "s");
            }
            case "barcolor" -> {
                BossBar.Color col = null;
                if (a.length >= 3) {
                    for (BossBar.Color c : BossBar.Color.values()) {
                        if (c.name().equalsIgnoreCase(a[2])) col = c;
                    }
                }
                if (col == null) {
                    Msg.send(s, "<red>Uso: /koth barcolor <koth> <pink|blue|red|green|yellow|purple|white>");
                    return;
                }
                k.barColor = col.name();
                file.dirty();
                Msg.send(s, "<green>Color de la barra: <white>" + col.name().toLowerCase());
            }
            case "start" -> {
                if (active != null) Msg.send(s, "<red>Ya hay un KOTH activo.");
                else if (!k.ready()) Msg.send(s, "<red>Faltan posiciones (setpos1/setpos2 en el mismo mundo).");
                else start(k);
            }
            case "setpos1", "setpos2", "loot", "tp" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage("Solo jugadores.");
                    return;
                }
                if (sub.equals("setpos1") || sub.equals("setpos2")) {
                    Location l = p.getLocation().getBlock().getLocation();
                    if (sub.equals("setpos1")) k.p1 = l;
                    else k.p2 = l;
                    file.dirty();
                    Msg.send(p, "<green>" + sub + " guardada en " + Locs.pretty(l));
                } else if (sub.equals("tp")) {
                    if (k.ready()) p.teleport(k.center());
                    else Msg.send(p, "<red>El KOTH no tiene zona.");
                } else {
                    openLoot(p, k);
                }
            }
            default -> {
            }
        }
    }

    private void openLoot(Player p, Koth k) {
        Gui gui = new Gui(54, Msg.parse("<dark_gray>Loot KOTH: " + k.name)).locked(false);
        for (ItemStack it : k.loot) gui.getInventory().addItem(it.clone());
        gui.onClose(e -> {
            k.loot = Items.contents(gui.getInventory());
            file.dirty();
            if (e.getPlayer() instanceof Player pl) Msg.send(pl, "<green>Loot guardado (" + k.loot.size() + " stacks).");
        });
        p.openInventory(gui.getInventory());
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.addAll(List.of("info", "list"));
            if (s.hasPermission("vegacore.admin")) {
                out.addAll(List.of("create", "delete", "setpos1", "setpos2", "loot", "start", "stop", "tp", "displayname", "time", "barcolor"));
            }
        } else if (a.length == 3 && s.hasPermission("vegacore.admin") && a[0].equalsIgnoreCase("barcolor")) {
            for (BossBar.Color col : BossBar.Color.values()) out.add(col.name().toLowerCase());
        } else if (a.length == 2 && s.hasPermission("vegacore.admin") && !a[0].equalsIgnoreCase("create")) {
            for (Koth k : koths.values()) out.add(k.name);
        }
        out.removeIf(x -> !x.toLowerCase().startsWith(a[a.length - 1].toLowerCase()));
        return out;
    }
}
