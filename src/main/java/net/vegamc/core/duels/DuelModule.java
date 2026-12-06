package net.vegamc.core.duels;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.vegamc.core.VegaCore;
import net.vegamc.core.quests.QuestType;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.Items;
import net.vegamc.core.util.Locs;
import net.vegamc.core.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Duelos 1v1 en arenas que defines tu. Con apuesta opcional de items:
 * cada jugador pone un item y el ganador se queda con los dos.
 * Los duelos NO matan: al llegar a 0 de vida el duelo termina y ambos vuelven curados.
 */
public final class DuelModule implements CommandExecutor, TabCompleter, Listener {

    private static final class Arena {
        final String name;
        Location s1;
        Location s2;
        boolean busy;

        Arena(String name) {
            this.name = name;
        }

        boolean ready() {
            return s1 != null && s2 != null;
        }
    }

    private static final class Request {
        UUID from;
        ItemStack stake;
        long expires;
    }

    private static final class Duel {
        UUID a;
        UUID b;
        Arena arena;
        ItemStack stakeA;
        ItemStack stakeB;
        Location backA;
        Location backB;
        int countdown;
        int elapsed;
        boolean started;
        boolean ended;
        BukkitTask task;

        UUID other(UUID id) {
            return a.equals(id) ? b : a;
        }
    }

    private final VegaCore plugin;
    private final DataFile file;
    private final Map<String, Arena> arenas = new LinkedHashMap<>();
    private final Map<UUID, Request> requests = new HashMap<>();
    private final Map<UUID, Duel> duels = new HashMap<>();
    private final Map<UUID, Location> respawnAt = new HashMap<>();
    private final Set<UUID> duelDeaths = new HashSet<>();

    public DuelModule(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("duels.yml");
        loadArenas();
        returnEscrow();
        file.beforeSave(this::writeArenas);
        plugin.cmd("duel", this);
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void disable() {
        // Si el server se apaga en medio de un duelo, se termina como empate (devuelve apuestas).
        for (Duel d : new ArrayList<>(new HashSet<>(duels.values()))) end(d, null);
    }

    public boolean isInDuel(UUID id) {
        return duels.containsKey(id);
    }

    /** True una sola vez si la muerte fue parte de un duelo (PvpListener no debe contarla). */
    public boolean consumeDuelDeath(UUID id) {
        return duelDeaths.remove(id);
    }

    // ---------- Persistencia ----------

    private void loadArenas() {
        ConfigurationSection root = file.yaml().getConfigurationSection("arenas");
        if (root == null) return;
        for (String name : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(name);
            if (s == null) continue;
            Arena ar = new Arena(name);
            ar.s1 = Locs.get(s, "spawn1");
            ar.s2 = Locs.get(s, "spawn2");
            arenas.put(name.toLowerCase(), ar);
        }
    }

    private void writeArenas() {
        YamlConfiguration y = file.yaml();
        y.set("arenas", null);
        for (Arena ar : arenas.values()) {
            if (ar.s1 != null) Locs.put(y, "arenas." + ar.name + ".spawn1", ar.s1);
            if (ar.s2 != null) Locs.put(y, "arenas." + ar.name + ".spawn2", ar.s2);
        }
    }

    /** Al arrancar: devuelve a sus duenos las apuestas que quedaron en deposito por un crash. */
    private void returnEscrow() {
        YamlConfiguration y = file.yaml();
        ConfigurationSection esc = y.getConfigurationSection("escrow");
        if (esc == null) return;
        for (String k : esc.getKeys(false)) {
            try {
                ItemStack it = esc.getItemStack(k);
                if (!Items.isEmpty(it)) plugin.pending().give(UUID.fromString(k), it);
            } catch (IllegalArgumentException ignored) {
            }
        }
        y.set("escrow", null);
        file.dirty();
    }

    // ---------- Flujo del duelo ----------

    private Arena freeArena() {
        for (Arena ar : arenas.values()) if (ar.ready() && !ar.busy) return ar;
        return null;
    }

    private void startDuel(Player a, Player b, ItemStack stakeA, ItemStack stakeB, Arena arena) {
        Duel d = new Duel();
        d.a = a.getUniqueId();
        d.b = b.getUniqueId();
        d.arena = arena;
        d.stakeA = stakeA;
        d.stakeB = stakeB;
        d.backA = a.getLocation();
        d.backB = b.getLocation();
        d.countdown = Math.max(1, plugin.getConfig().getInt("duels.countdown-seconds", 5));
        arena.busy = true;

        YamlConfiguration y = file.yaml();
        if (stakeA != null) y.set("escrow." + d.a, stakeA);
        if (stakeB != null) y.set("escrow." + d.b, stakeB);
        file.dirty();

        duels.put(d.a, d);
        duels.put(d.b, d);

        for (Player p : List.of(a, b)) {
            p.setFireTicks(0);
            p.setFallDistance(0);
            if (plugin.getConfig().getBoolean("duels.full-heal-on-start", true)) heal(p);
        }
        a.teleport(arena.s1);
        b.teleport(arena.s2);
        Msg.send(a, "<yellow>Duelo contra <white>" + b.getName() + "<yellow>. Empieza en " + d.countdown + "s");
        Msg.send(b, "<yellow>Duelo contra <white>" + a.getName() + "<yellow>. Empieza en " + d.countdown + "s");

        d.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickDuel(d), 20L, 20L);
    }

    private void tickDuel(Duel d) {
        Player pa = Bukkit.getPlayer(d.a);
        Player pb = Bukkit.getPlayer(d.b);
        if (!d.started) {
            if (d.countdown > 0) {
                for (Player p : new Player[]{pa, pb}) {
                    if (p != null) p.showTitle(Title.title(Component.text(String.valueOf(d.countdown)), Component.empty(),
                            Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(100))));
                }
                d.countdown--;
            } else {
                d.started = true;
                for (Player p : new Player[]{pa, pb}) {
                    if (p != null) {
                        p.showTitle(Title.title(Msg.parse("<red><bold>PELEA!"), Component.empty(),
                                Title.Times.times(Duration.ZERO, Duration.ofMillis(700), Duration.ofMillis(200))));
                        p.playSound(p.getLocation(), "entity.ender_dragon.growl", 0.6f, 1f);
                    }
                }
            }
            return;
        }
        d.elapsed++;
        int max = plugin.getConfig().getInt("duels.max-duration-seconds", 300);
        if (max > 0 && d.elapsed >= max) {
            Msg.broadcast("<gray>El duelo entre <white>" + plugin.stats().nameOf(d.a) + " <gray>y <white>"
                    + plugin.stats().nameOf(d.b) + " <gray>termino en empate (tiempo agotado).");
            end(d, null);
        }
    }

    /** Termina el duelo. winner == null = empate (se devuelven las apuestas). */
    private void end(Duel d, UUID winner) {
        if (d.ended) return;
        d.ended = true;
        if (d.task != null) d.task.cancel();
        duels.remove(d.a);
        duels.remove(d.b);
        d.arena.busy = false;

        YamlConfiguration y = file.yaml();
        y.set("escrow." + d.a, null);
        y.set("escrow." + d.b, null);
        file.dirty();

        if (winner != null) {
            if (d.stakeA != null) plugin.pending().give(winner, d.stakeA);
            if (d.stakeB != null) plugin.pending().give(winner, d.stakeB);
        } else {
            if (d.stakeA != null) plugin.pending().give(d.a, d.stakeA);
            if (d.stakeB != null) plugin.pending().give(d.b, d.stakeB);
        }

        for (UUID id : new UUID[]{d.a, d.b}) {
            Location back = id.equals(d.a) ? d.backA : d.backB;
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                // Desconectado: volvera al lugar de origen cuando entre.
                Locs.put(y, "returns." + id, back);
                continue;
            }
            if (p.isDead()) continue; // se usa respawnAt
            heal(p);
            p.teleport(back);
        }

        if (winner != null) {
            String wn = plugin.stats().nameOf(winner);
            String ln = plugin.stats().nameOf(d.other(winner));
            Msg.broadcast("<gold>" + wn + " <gray>gano el duelo contra <white>" + ln
                    + (d.stakeA != null || d.stakeB != null ? " <gray>y se llevo la apuesta" : ""));
            Player w = Bukkit.getPlayer(winner);
            if (w != null && plugin.quests() != null) plugin.quests().add(w, QuestType.DUEL_WINS, 1);
        }
    }

    private void heal(Player p) {
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20.0 : max.getValue());
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setFireTicks(0);
    }

    // ---------- Eventos ----------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Duel d = duels.get(p.getUniqueId());
        if (d == null) return;
        if (!d.started) {
            e.setCancelled(true);
            return;
        }
        double remaining = p.getHealth() + p.getAbsorptionAmount() - e.getFinalDamage();
        if (remaining > 0) return;
        if (p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
                || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING) {
            return; // deja que el totem funcione
        }
        e.setCancelled(true);
        end(d, d.other(p.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player direct) attacker = direct;
        else if (e.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player shooter) attacker = shooter;
        if (attacker == null) return;
        Duel dv = duels.get(victim.getUniqueId());
        Duel da = duels.get(attacker.getUniqueId());
        if (dv == null && da == null) return;
        if (dv != da) e.setCancelled(true); // nadie de fuera puede meterse en un duelo
    }

    /** Respaldo: si alguien muere igual (por ejemplo /kill), se trata como derrota sin perder items. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Duel d = duels.get(p.getUniqueId());
        if (d == null) return;
        e.setKeepInventory(true);
        e.setKeepLevel(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        duelDeaths.add(p.getUniqueId());
        respawnAt.put(p.getUniqueId(), p.getUniqueId().equals(d.a) ? d.backA : d.backB);
        end(d, d.other(p.getUniqueId()));
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Location l = respawnAt.remove(e.getPlayer().getUniqueId());
        if (l != null) e.setRespawnLocation(l);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        requests.remove(id);
        Duel d = duels.get(id);
        if (d != null) {
            Msg.broadcast("<gray>" + e.getPlayer().getName() + " se desconecto en pleno duelo y pierde.");
            end(d, d.other(id));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        YamlConfiguration y = file.yaml();
        Location back = Locs.get(y, "returns." + p.getUniqueId());
        if (back == null) return;
        y.set("returns." + p.getUniqueId(), null);
        file.dirty();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) p.teleport(back);
        }, 5L);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        Duel d = duels.get(e.getPlayer().getUniqueId());
        if (d != null && !d.started && e.hasChangedPosition()) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommandUse(PlayerCommandPreprocessEvent e) {
        if (!duels.containsKey(e.getPlayer().getUniqueId())) return;
        String raw = e.getMessage().substring(1).split(" ")[0].toLowerCase();
        if (raw.contains(":")) raw = raw.substring(raw.indexOf(':') + 1);
        if (plugin.getConfig().getStringList("duels.blocked-commands").contains(raw)) {
            e.setCancelled(true);
            Msg.send(e.getPlayer(), "<red>No puedes usar ese comando durante un duelo. Usa /duel forfeit para rendirte.");
        }
    }

    // ---------- Comandos ----------

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Solo jugadores.");
            return true;
        }
        if (a.length == 0) {
            Msg.send(p, "<yellow>/duel <jugador> [stake] <gray>- retar (stake = apostar el item de tu mano)");
            Msg.send(p, "<yellow>/duel accept | deny | forfeit");
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "accept" -> accept(p);
            case "deny" -> {
                Request r = requests.remove(p.getUniqueId());
                if (r == null) Msg.send(p, "<red>No tienes retos pendientes.");
                else {
                    Msg.send(p, "<gray>Reto rechazado.");
                    Player from = Bukkit.getPlayer(r.from);
                    if (from != null) Msg.send(from, "<gray>" + p.getName() + " rechazo tu reto.");
                }
            }
            case "forfeit", "leave" -> {
                Duel d = duels.get(p.getUniqueId());
                if (d == null) Msg.send(p, "<red>No estas en un duelo.");
                else end(d, d.other(p.getUniqueId()));
            }
            case "arena" -> arenaCmd(p, a);
            default -> challenge(p, a);
        }
        return true;
    }

    private void challenge(Player p, String[] a) {
        if (duels.containsKey(p.getUniqueId())) {
            Msg.send(p, "<red>Ya estas en un duelo.");
            return;
        }
        Player target = Bukkit.getPlayerExact(a[0]);
        if (target == null || target.equals(p)) {
            Msg.send(p, "<red>Jugador no valido o desconectado.");
            return;
        }
        if (duels.containsKey(target.getUniqueId())) {
            Msg.send(p, "<red>Ese jugador ya esta en un duelo.");
            return;
        }
        if (freeArena() == null) {
            Msg.send(p, "<red>No hay arenas libres en este momento.");
            return;
        }
        ItemStack stake = null;
        if (a.length >= 2 && a[1].equalsIgnoreCase("stake")) {
            if (!plugin.getConfig().getBoolean("duels.stakes-enabled", true)) {
                Msg.send(p, "<red>Las apuestas estan desactivadas.");
                return;
            }
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (Items.isEmpty(hand)) {
                Msg.send(p, "<red>Sostén en la mano el item que quieres apostar.");
                return;
            }
            stake = hand.clone();
        }
        Request r = new Request();
        r.from = p.getUniqueId();
        r.stake = stake;
        r.expires = System.currentTimeMillis() + plugin.getConfig().getLong("duels.request-timeout-seconds", 30) * 1000L;
        requests.put(target.getUniqueId(), r);

        Msg.send(p, "<green>Reto enviado a " + target.getName() + ".");
        Component msg = Msg.pre("<yellow>" + p.getName() + " te reto a un duelo");
        if (stake != null) {
            msg = msg.append(Msg.parse("<gray> apostando <white>" + stake.getAmount() + "x ")).append(stake.displayName())
                    .append(Msg.parse("<gray>. Para aceptar sostén un item en la mano y usa"));
        } else {
            msg = msg.append(Msg.parse("<gray>. Usa"));
        }
        target.sendMessage(msg.append(Msg.parse(" <white>/duel accept <gray>o <white>/duel deny")));
    }

    private void accept(Player p) {
        Request r = requests.get(p.getUniqueId());
        if (r == null || r.expires < System.currentTimeMillis()) {
            requests.remove(p.getUniqueId());
            Msg.send(p, "<red>No tienes retos pendientes.");
            return;
        }
        Player from = Bukkit.getPlayer(r.from);
        if (from == null || duels.containsKey(from.getUniqueId()) || duels.containsKey(p.getUniqueId())) {
            requests.remove(p.getUniqueId());
            Msg.send(p, "<red>El retador ya no esta disponible.");
            return;
        }
        Arena arena = freeArena();
        if (arena == null) {
            Msg.send(p, "<red>No hay arenas libres, intenta en un momento.");
            return;
        }

        ItemStack stakeA = null;
        ItemStack stakeB = null;
        if (r.stake != null) {
            ItemStack mine = p.getInventory().getItemInMainHand();
            if (Items.isEmpty(mine)) {
                Msg.send(p, "<red>Sostén en la mano el item que apuestas y vuelve a usar /duel accept.");
                return;
            }
            ItemStack theirs = from.getInventory().getItemInMainHand();
            if (Items.isEmpty(theirs) || !theirs.isSimilar(r.stake) || theirs.getAmount() < r.stake.getAmount()) {
                requests.remove(p.getUniqueId());
                Msg.send(p, "<red>El retador ya no tiene el item apostado. Reto cancelado.");
                Msg.send(from, "<red>Reto cancelado: no tenias el item apostado en la mano.");
                return;
            }
            stakeA = r.stake.clone();
            stakeB = mine.clone();
            int left = theirs.getAmount() - stakeA.getAmount();
            if (left <= 0) {
                from.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
            } else {
                ItemStack rest = theirs.clone();
                rest.setAmount(left);
                from.getInventory().setItemInMainHand(rest);
            }
            p.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
        }
        requests.remove(p.getUniqueId());
        startDuel(from, p, stakeA, stakeB, arena);
    }

    private void arenaCmd(Player p, String[] a) {
        if (!p.hasPermission("vegacore.admin")) {
            Msg.send(p, "<red>No tienes permiso.");
            return;
        }
        if (a.length < 2) {
            Msg.send(p, "<red>Uso: /duel arena <create|delete|setspawn1|setspawn2|list> <nombre>");
            return;
        }
        String sub = a[1].toLowerCase();
        if (sub.equals("list")) {
            Msg.send(p, "<gold>Arenas: <white>" + (arenas.isEmpty() ? "ninguna" : String.join(", ", arenas.keySet())));
            return;
        }
        if (a.length < 3) {
            Msg.send(p, "<red>Falta el nombre de la arena.");
            return;
        }
        String key = a[2].toLowerCase();
        switch (sub) {
            case "create" -> {
                if (arenas.containsKey(key)) {
                    Msg.send(p, "<red>Ya existe.");
                    return;
                }
                arenas.put(key, new Arena(a[2]));
                file.dirty();
                Msg.send(p, "<green>Arena creada. Usa setspawn1 y setspawn2 donde quieras que aparezcan.");
            }
            case "delete" -> {
                Arena ar = arenas.remove(key);
                file.dirty();
                Msg.send(p, ar == null ? "<red>No existe." : "<green>Arena eliminada.");
            }
            case "setspawn1", "setspawn2" -> {
                Arena ar = arenas.get(key);
                if (ar == null) {
                    Msg.send(p, "<red>No existe esa arena.");
                    return;
                }
                if (sub.equals("setspawn1")) ar.s1 = p.getLocation();
                else ar.s2 = p.getLocation();
                file.dirty();
                Msg.send(p, "<green>" + sub + " guardado.");
            }
            default -> Msg.send(p, "<red>Subcomando desconocido.");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.addAll(List.of("accept", "deny", "forfeit"));
            if (s.hasPermission("vegacore.admin")) out.add("arena");
            Bukkit.getOnlinePlayers().forEach(pl -> out.add(pl.getName()));
        } else if (a.length == 2 && a[0].equalsIgnoreCase("arena")) {
            out.addAll(List.of("create", "delete", "setspawn1", "setspawn2", "list"));
        } else if (a.length == 2) {
            out.add("stake");
        } else if (a.length == 3 && a[0].equalsIgnoreCase("arena")) {
            for (Arena ar : arenas.values()) out.add(ar.name);
        }
        out.removeIf(x -> !x.toLowerCase().startsWith(a[a.length - 1].toLowerCase()));
        return out;
    }
}
