package net.vegamc.core.airdrop;

import net.vegamc.core.VegaCore;
import net.vegamc.core.quests.QuestType;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.Gui;
import net.vegamc.core.util.Items;
import net.vegamc.core.util.Locs;
import net.vegamc.core.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Airdrops en ZONAS FIJAS que tu defines (nada aleatorio en el mapa).
 * Cada zona tiene su propio loot. Ciclo: aviso -> cae el cofre (bloqueado) -> se abre -> desaparece.
 * Pueden lanzarse a mano o automaticamente (rotando entre tus zonas).
 */
public final class AirdropModule implements CommandExecutor, TabCompleter, Listener {

    private static final class Zone {
        final String name;
        Location loc;
        List<ItemStack> loot = new ArrayList<>();

        Zone(String name) {
            this.name = name;
        }
    }

    private enum Phase { INCOMING, LOCKED, OPEN }

    private static final class Drop {
        Zone zone;
        Location loc;
        Phase phase;
        int remaining;
        TextDisplay label;
        BukkitTask task;
    }

    private final VegaCore plugin;
    private final DataFile file;
    private final Map<String, Zone> zones = new LinkedHashMap<>();
    private final Map<String, Drop> active = new LinkedHashMap<>();
    private final Particle beam;
    private int minutesSince;
    private int rotation;

    public AirdropModule(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("airdrops.yml");
        this.beam = Registry.PARTICLE_TYPE.get(NamespacedKey.minecraft("end_rod"));
        load();
        file.beforeSave(this::write);
        plugin.cmd("airdrop", this);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::autoTick, 1200L, 1200L);
    }

    public void disable() {
        for (Drop d : new ArrayList<>(active.values())) remove(d);
    }

    public int activeCount() {
        return active.size();
    }

    // ---------- Persistencia ----------

    private void load() {
        ConfigurationSection root = file.yaml().getConfigurationSection("zones");
        if (root == null) return;
        for (String name : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(name);
            if (s == null) continue;
            Zone z = new Zone(name);
            z.loc = Locs.get(s, "loc");
            z.loot = Items.readList(s.getList("loot"));
            zones.put(name.toLowerCase(), z);
        }
    }

    private void write() {
        YamlConfiguration y = file.yaml();
        y.set("zones", null);
        for (Zone z : zones.values()) {
            String p = "zones." + z.name;
            if (z.loc != null) Locs.put(y, p + ".loc", z.loc);
            y.set(p + ".loot", z.loot);
        }
    }

    private boolean autoEnabled() {
        return file.yaml().getBoolean("settings.auto", plugin.getConfig().getBoolean("airdrops.auto.enabled", false));
    }

    private int intervalMinutes() {
        return Math.max(1, file.yaml().getInt("settings.interval", plugin.getConfig().getInt("airdrops.auto.interval-minutes", 30)));
    }

    // ---------- Automatico ----------

    private void autoTick() {
        if (!autoEnabled()) {
            minutesSince = 0;
            return;
        }
        minutesSince++;
        if (minutesSince < intervalMinutes()) return;
        minutesSince = 0;

        List<Zone> ready = new ArrayList<>();
        for (Zone z : zones.values()) if (z.loc != null && !active.containsKey(z.name.toLowerCase())) ready.add(z);
        if (ready.isEmpty()) return;

        String mode = plugin.getConfig().getString("airdrops.auto.mode", "ROTATE").toUpperCase();
        switch (mode) {
            case "ALL" -> ready.forEach(this::start);
            case "RANDOM" -> start(ready.get(ThreadLocalRandom.current().nextInt(ready.size())));
            default -> start(ready.get(rotation++ % ready.size()));
        }
    }

    // ---------- Ciclo de un airdrop ----------

    private boolean start(Zone z) {
        String key = z.name.toLowerCase();
        if (z.loc == null || active.containsKey(key)) return false;
        Drop d = new Drop();
        d.zone = z;
        Location random = randomSurface();
        d.loc = random != null ? random : z.loc.clone();
        d.phase = Phase.INCOMING;
        d.remaining = Math.max(5, plugin.getConfig().getInt("airdrops.warning-seconds", 60));

        World w = d.loc.getWorld();
        Location labelLoc = d.loc.clone().add(0.5, 2.3, 0.5);
        d.label = w.spawn(labelLoc, TextDisplay.class, td -> {
            td.setBillboard(Display.Billboard.CENTER);
            td.setPersistent(false);
            td.text(Msg.parse("<gold><bold>AIRDROP"));
        });
        active.put(key, d);
        Msg.broadcast("<gold><bold>AIRDROP <reset><gray>en <white>" + z.name + " <gray>(" + d.loc.getBlockX() + ", "
                + d.loc.getBlockY() + ", " + d.loc.getBlockZ() + ") <gray>cae en <yellow>" + Locs.mmss(d.remaining));
        d.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(d), 20L, 20L);
        return true;
    }

    /**
     * Punto aleatorio dentro de airdrops.random-area, en la superficie (encima del bloque solido mas alto).
     * Devuelve null si la opcion esta desactivada o no encuentra un sitio valido; entonces se usa la zona fija.
     */
    private Location randomSurface() {
        ConfigurationSection a = plugin.getConfig().getConfigurationSection("airdrops.random-area");
        if (a == null || !a.getBoolean("enabled", false)) return null;
        World w = Bukkit.getWorld(a.getString("world", "world"));
        if (w == null) {
            plugin.getLogger().warning("airdrops.random-area: el mundo '" + a.getString("world", "world") + "' no existe.");
            return null;
        }
        int minX = Math.min(a.getInt("min-x"), a.getInt("max-x"));
        int maxX = Math.max(a.getInt("min-x"), a.getInt("max-x"));
        int minZ = Math.min(a.getInt("min-z"), a.getInt("max-z"));
        int maxZ = Math.max(a.getInt("min-z"), a.getInt("max-z"));
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        for (int i = 0; i < 30; i++) {
            int x = rnd.nextInt(minX, maxX + 1);
            int z = rnd.nextInt(minZ, maxZ + 1);
            int y = w.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Block ground = w.getBlockAt(x, y, z);
            if (ground.isLiquid() || !ground.getType().isSolid()) continue;   // evita agua/lava
            if (y + 1 >= w.getMaxHeight()) continue;
            return new Location(w, x, y + 1, z);
        }
        plugin.getLogger().warning("airdrops.random-area: no se encontro un punto valido, se usa la zona fija.");
        return null;
    }

    private void tick(Drop d) {
        d.remaining--;
        World w = d.loc.getWorld();
        switch (d.phase) {
            case INCOMING -> {
                if (beam != null) {
                    try {
                        for (int i = 0; i < 40; i += 2) {
                            w.spawnParticle(beam, d.loc.getX() + 0.5, d.loc.getY() + i, d.loc.getZ() + 0.5, 1, 0, 0, 0, 0);
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                setLabel(d, "<gold><bold>AIRDROP <white>" + d.zone.name + "<newline><yellow>Cae en " + Locs.mmss(d.remaining));
                if (d.remaining == 30 || d.remaining == 10) {
                    Msg.broadcast("<gold>Airdrop <white>" + d.zone.name + " <gray>cae en <yellow>" + d.remaining + "s");
                }
                if (d.remaining <= 0) land(d);
            }
            case LOCKED -> {
                setLabel(d, "<gold><bold>AIRDROP <white>" + d.zone.name + "<newline><red>Se abre en " + Locs.mmss(d.remaining));
                if (d.remaining <= 0) open(d);
            }
            case OPEN -> {
                setLabel(d, "<green><bold>ABIERTO <white>" + d.zone.name + "<newline><gray>Desaparece en " + Locs.mmss(d.remaining));
                if (d.remaining <= 0) {
                    Msg.broadcast("<gray>El airdrop <white>" + d.zone.name + " <gray>desaparecio sin ser saqueado.");
                    remove(d);
                }
            }
        }
    }

    private void land(Drop d) {
        Block b = d.loc.getBlock();
        b.setType(Material.CHEST);
        if (b.getState() instanceof Chest chest) fill(chest.getBlockInventory(), d.zone.loot);
        World w = d.loc.getWorld();
        w.strikeLightningEffect(d.loc);
        w.playSound(d.loc, "entity.generic.explode", 1f, 0.8f);

        int unlock = Math.max(0, plugin.getConfig().getInt("airdrops.unlock-seconds", 30));
        d.phase = Phase.LOCKED;
        d.remaining = unlock;
        Msg.broadcast("<gold>El airdrop <white>" + d.zone.name + " <gold>aterrizo! <gray>Se abre en <yellow>" + Locs.mmss(unlock));
        if (unlock <= 0) open(d);
    }

    private void open(Drop d) {
        d.phase = Phase.OPEN;
        d.remaining = Math.max(1, plugin.getConfig().getInt("airdrops.despawn-minutes", 10)) * 60;
        Msg.broadcast("<green><bold>El airdrop " + d.zone.name + " esta ABIERTO! <reset><gray>Ve por el loot.");
        d.loc.getWorld().playSound(d.loc, "block.chest.open", 1f, 1f);
    }

    private void remove(Drop d) {
        if (d.task != null) d.task.cancel();
        if (d.label != null && d.label.isValid()) d.label.remove();
        if (d.phase != Phase.INCOMING) {
            Block b = d.loc.getBlock();
            if (b.getState() instanceof Chest chest) chest.getBlockInventory().clear();
            if (b.getType() == Material.CHEST) b.setType(Material.AIR);
        }
        active.remove(d.zone.name.toLowerCase());
    }

    private void setLabel(Drop d, String text) {
        if (d.label != null && d.label.isValid()) d.label.text(Msg.parse(text));
    }

    private void fill(Inventory inv, List<ItemStack> pool) {
        List<ItemStack> picks = new ArrayList<>(pool);
        Collections.shuffle(picks);
        int amount = plugin.getConfig().getInt("airdrops.loot-amount", 8);
        if (amount > 0 && picks.size() > amount) picks = new ArrayList<>(picks.subList(0, amount));
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < inv.getSize(); i++) slots.add(i);
        Collections.shuffle(slots);
        for (int i = 0; i < picks.size() && i < slots.size(); i++) {
            inv.setItem(slots.get(i), picks.get(i).clone());
        }
    }

    private Drop dropAt(Block b) {
        for (Drop d : active.values()) {
            if (d.phase == Phase.INCOMING) continue;
            if (d.loc.getWorld().equals(b.getWorld()) && d.loc.getBlockX() == b.getX()
                    && d.loc.getBlockY() == b.getY() && d.loc.getBlockZ() == b.getZ()) return d;
        }
        return null;
    }

    // ---------- Eventos ----------

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Drop d = dropAt(e.getClickedBlock());
        if (d != null && d.phase != Phase.OPEN) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Msg.parse("<red>El airdrop se abre en " + Locs.mmss(d.remaining)));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (dropAt(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> dropAt(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> dropAt(b) != null);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        Location l = e.getInventory().getLocation();
        if (l == null) return;
        Drop d = dropAt(l.getBlock());
        if (d == null || d.phase != Phase.OPEN) return;
        if (!Items.contents(e.getInventory()).isEmpty()) return;

        String who = e.getPlayer().getName();
        Msg.broadcast("<gold>" + who + " <gray>saqueo el airdrop <white>" + d.zone.name + "<gray>!");
        if (e.getPlayer() instanceof Player p && plugin.quests() != null) {
            plugin.quests().add(p, QuestType.AIRDROPS_LOOTED, 1);
        }
        Bukkit.getScheduler().runTask(plugin, () -> remove(d));
    }

    // ---------- Comandos ----------

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("info")) {
            if (active.isEmpty()) {
                Msg.send(s, "<gray>No hay airdrops activos.");
            } else {
                for (Drop d : active.values()) {
                    String state = switch (d.phase) {
                        case INCOMING -> "<yellow>cae en " + Locs.mmss(d.remaining);
                        case LOCKED -> "<red>se abre en " + Locs.mmss(d.remaining);
                        case OPEN -> "<green>abierto";
                    };
                    Msg.send(s, "<gold>" + d.zone.name + " <gray>en " + d.loc.getBlockX() + ", " + d.loc.getBlockY()
                            + ", " + d.loc.getBlockZ() + " - " + state);
                }
            }
            return true;
        }
        if (!s.hasPermission("vegacore.admin")) {
            Msg.send(s, "<red>No tienes permiso.");
            return true;
        }
        String sub = a[0].toLowerCase();
        switch (sub) {
            case "list" -> {
                Msg.send(s, "<gold>Zonas: <white>" + (zones.isEmpty() ? "ninguna" : String.join(", ", zones.keySet())));
                Msg.send(s, "<gray>Auto: " + (autoEnabled() ? "<green>ON" : "<red>OFF") + " <gray>cada <white>" + intervalMinutes() + " min");
            }
            case "auto" -> {
                if (a.length < 2 || !(a[1].equalsIgnoreCase("on") || a[1].equalsIgnoreCase("off"))) {
                    Msg.send(s, "<red>Uso: /airdrop auto <on|off>");
                } else {
                    file.yaml().set("settings.auto", a[1].equalsIgnoreCase("on"));
                    file.dirty();
                    minutesSince = 0;
                    Msg.send(s, "<green>Airdrops automaticos: " + a[1].toLowerCase());
                }
            }
            case "interval" -> {
                int min;
                try {
                    min = a.length >= 2 ? Integer.parseInt(a[1]) : 0;
                } catch (NumberFormatException ex) {
                    min = 0;
                }
                if (min < 1) {
                    Msg.send(s, "<red>Uso: /airdrop interval <minutos>");
                } else {
                    file.yaml().set("settings.interval", min);
                    file.dirty();
                    Msg.send(s, "<green>Intervalo: " + min + " min");
                }
            }
            case "create", "delete", "setloc", "loot", "spawn", "remove", "tp" -> zoneCmd(s, sub, a);
            default -> Msg.send(s, "<red>Subcomandos: list, create, setloc, delete, loot, spawn, remove, tp, auto, interval");
        }
        return true;
    }

    private void zoneCmd(CommandSender s, String sub, String[] a) {
        if (a.length < 2) {
            Msg.send(s, "<red>Uso: /airdrop " + sub + " <zona>");
            return;
        }
        String key = a[1].toLowerCase();

        if (sub.equals("create")) {
            if (!(s instanceof Player p)) {
                s.sendMessage("Solo jugadores.");
                return;
            }
            if (zones.containsKey(key)) {
                Msg.send(p, "<red>Ya existe esa zona.");
                return;
            }
            Zone z = new Zone(a[1]);
            z.loc = p.getLocation().getBlock().getLocation();
            zones.put(key, z);
            file.dirty();
            Msg.send(p, "<green>Zona creada: el cofre caera EXACTAMENTE en el bloque donde estas parado. "
                    + "Ahora define el loot con /airdrop loot " + a[1]);
            return;
        }

        Zone z = zones.get(key);
        if (z == null) {
            Msg.send(s, "<red>Esa zona no existe. /airdrop list");
            return;
        }
        switch (sub) {
            case "delete" -> {
                Drop d = active.get(key);
                if (d != null) remove(d);
                zones.remove(key);
                file.dirty();
                Msg.send(s, "<green>Zona eliminada.");
            }
            case "spawn" -> {
                if (z.loc == null) Msg.send(s, "<red>La zona no tiene ubicacion valida (mundo no cargado).");
                else if (z.loot.isEmpty()) Msg.send(s, "<red>La zona no tiene loot. Usa /airdrop loot " + z.name);
                else if (!start(z)) Msg.send(s, "<red>Ya hay un airdrop activo en esa zona.");
                else Msg.send(s, "<green>Airdrop lanzado.");
            }
            case "remove" -> {
                Drop d = active.get(key);
                if (d == null) Msg.send(s, "<red>No hay airdrop activo en esa zona.");
                else {
                    remove(d);
                    Msg.send(s, "<green>Airdrop cancelado.");
                }
            }
            case "setloc", "loot", "tp" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage("Solo jugadores.");
                    return;
                }
                if (sub.equals("setloc")) {
                    z.loc = p.getLocation().getBlock().getLocation();
                    file.dirty();
                    Msg.send(p, "<green>Zona movida a " + Locs.pretty(z.loc));
                } else if (sub.equals("tp")) {
                    if (z.loc != null) p.teleport(z.loc.clone().add(0.5, 0, 0.5));
                } else {
                    openLoot(p, z);
                }
            }
            default -> {
            }
        }
    }

    private void openLoot(Player p, Zone z) {
        Gui gui = new Gui(54, Msg.parse("<dark_gray>Loot airdrop: " + z.name)).locked(false);
        for (ItemStack it : z.loot) gui.getInventory().addItem(it.clone());
        gui.onClose(e -> {
            z.loot = Items.contents(gui.getInventory());
            file.dirty();
            if (e.getPlayer() instanceof Player pl) {
                int amount = plugin.getConfig().getInt("airdrops.loot-amount", 8);
                Msg.send(pl, "<green>Loot guardado: " + z.loot.size() + " stacks en el pool"
                        + (amount > 0 ? " (cada airdrop saca " + amount + " al azar)." : "."));
            }
        });
        p.openInventory(gui.getInventory());
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!s.hasPermission("vegacore.admin")) return out;
        if (a.length == 1) {
            out.addAll(List.of("info", "list", "create", "setloc", "delete", "loot", "spawn", "remove", "tp", "auto", "interval"));
        } else if (a.length == 2) {
            if (a[0].equalsIgnoreCase("auto")) out.addAll(List.of("on", "off"));
            else if (!a[0].equalsIgnoreCase("create") && !a[0].equalsIgnoreCase("interval")) {
                for (Zone z : zones.values()) out.add(z.name);
            }
        }
        out.removeIf(x -> !x.toLowerCase().startsWith(a[a.length - 1].toLowerCase()));
        return out;
    }
}
