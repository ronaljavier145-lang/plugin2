package net.vegamc.core.bounty;

import net.kyori.adventure.text.Component;
import net.vegamc.core.VegaCore;
import net.vegamc.core.quests.QuestType;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.Gui;
import net.vegamc.core.util.Items;
import net.vegamc.core.util.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Recompensas por cabezas pagadas con ITEMS (no hay economia).
 * Quien mata al objetivo recibe todos los items que la gente puso sobre el.
 */
public final class BountyModule implements CommandExecutor, TabCompleter {

    private static final class Entry {
        UUID setter; // null = puesto por el server
        ItemStack item;
        long time;

        Entry(UUID setter, ItemStack item, long time) {
            this.setter = setter;
            this.item = item;
            this.time = time;
        }
    }

    private final VegaCore plugin;
    private final DataFile file;
    private final Map<UUID, List<Entry>> bounties = new LinkedHashMap<>();

    public BountyModule(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("bounties.yml");
        load();
        file.beforeSave(this::write);
        plugin.cmd("bounty", this);
        Bukkit.getScheduler().runTaskTimer(plugin, this::expire, 1200L, 12000L);
    }

    public void disable() {
    }

    // ---------- Persistencia ----------

    private void load() {
        ConfigurationSection root = file.yaml().getConfigurationSection("bounties");
        if (root == null) return;
        for (String t : root.getKeys(false)) {
            ConfigurationSection ts = root.getConfigurationSection(t);
            if (ts == null) continue;
            try {
                UUID target = UUID.fromString(t);
                List<Entry> list = new ArrayList<>();
                for (String k : ts.getKeys(false)) {
                    ConfigurationSection es = ts.getConfigurationSection(k);
                    if (es == null) continue;
                    ItemStack item = es.getItemStack("item");
                    if (Items.isEmpty(item)) continue;
                    String setter = es.getString("setter", "SERVER");
                    UUID setterId = setter.equals("SERVER") ? null : UUID.fromString(setter);
                    list.add(new Entry(setterId, item, es.getLong("time", System.currentTimeMillis())));
                }
                if (!list.isEmpty()) bounties.put(target, list);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void write() {
        YamlConfiguration y = file.yaml();
        y.set("bounties", null);
        for (Map.Entry<UUID, List<Entry>> e : bounties.entrySet()) {
            int i = 0;
            for (Entry en : e.getValue()) {
                String p = "bounties." + e.getKey() + "." + (i++) + ".";
                y.set(p + "setter", en.setter == null ? "SERVER" : en.setter.toString());
                y.set(p + "time", en.time);
                y.set(p + "item", en.item);
            }
        }
    }

    // ---------- Logica ----------

    public int countOn(UUID target) {
        List<Entry> l = bounties.get(target);
        return l == null ? 0 : l.size();
    }

    public int totalTargets() {
        return bounties.size();
    }

    /** Bounty puesto por el propio server (por ejemplo por una racha larga). */
    public void addServerBounty(Player target, List<String> specs, int streak) {
        List<Entry> list = bounties.computeIfAbsent(target.getUniqueId(), k -> new ArrayList<>());
        for (String spec : specs) {
            ItemStack it = Items.parse(spec);
            if (it != null) list.add(new Entry(null, it, System.currentTimeMillis()));
        }
        file.dirty();
        Msg.broadcast("<red>" + target.getName() + " <gray>lleva una racha de <gold>" + streak
                + "<gray>! El server puso recompensa por su cabeza. <white>/bounty view " + target.getName());
    }

    /** Llamado desde PvpListener cuando un jugador mata a otro (kill valida). */
    public void onKill(Player killer, Player victim) {
        List<Entry> list = bounties.remove(victim.getUniqueId());
        if (list == null || list.isEmpty()) return;
        for (Entry e : list) plugin.pending().give(killer.getUniqueId(), e.item.clone());
        file.dirty();
        Msg.broadcast("<gold>" + killer.getName() + " <gray>cobro la recompensa de <red>" + victim.getName()
                + " <gray>(<white>" + list.size() + "<gray> items)");
        killer.playSound(killer.getLocation(), "entity.player.levelup", 1f, 1.5f);
        if (plugin.quests() != null) plugin.quests().add(killer, QuestType.BOUNTIES_CLAIMED, 1);
    }

    private void expire() {
        int days = plugin.getConfig().getInt("bounties.expire-days", 0);
        if (days <= 0) return;
        long limit = System.currentTimeMillis() - days * 86_400_000L;
        Iterator<Map.Entry<UUID, List<Entry>>> it = bounties.entrySet().iterator();
        boolean changed = false;
        while (it.hasNext()) {
            Map.Entry<UUID, List<Entry>> me = it.next();
            Iterator<Entry> li = me.getValue().iterator();
            while (li.hasNext()) {
                Entry en = li.next();
                if (en.time < limit) {
                    if (en.setter != null) plugin.pending().give(en.setter, en.item.clone());
                    li.remove();
                    changed = true;
                }
            }
            if (me.getValue().isEmpty()) it.remove();
        }
        if (changed) file.dirty();
    }

    // ---------- GUIs ----------

    private void openList(Player p) {
        if (bounties.isEmpty()) {
            Msg.send(p, "<gray>No hay recompensas activas.");
            return;
        }
        List<UUID> targets = new ArrayList<>(bounties.keySet());
        int size = Math.min(54, ((targets.size() + 8) / 9) * 9);
        Gui gui = new Gui(size, Msg.parse("<dark_red>Recompensas activas"));
        for (int i = 0; i < targets.size() && i < size; i++) {
            UUID t = targets.get(i);
            ItemStack head = Items.icon(Material.PLAYER_HEAD, "<red>" + plugin.stats().nameOf(t),
                    List.of("<gray>Items en recompensa: <white>" + countOn(t), "", "<yellow>Click para ver"), false);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(t));
            head.setItemMeta(meta);
            gui.getInventory().setItem(i, head);
        }
        gui.onClick(e -> {
            int slot = e.getSlot();
            if (slot >= 0 && slot < targets.size() && e.getWhoClicked() instanceof Player pl) {
                openView(pl, targets.get(slot));
            }
        });
        p.openInventory(gui.getInventory());
    }

    private void openView(Player p, UUID target) {
        List<Entry> list = bounties.get(target);
        if (list == null || list.isEmpty()) {
            Msg.send(p, "<gray>Ese jugador no tiene recompensa.");
            return;
        }
        int size = Math.min(54, Math.max(9, ((list.size() + 8) / 9) * 9));
        Gui gui = new Gui(size, Msg.parse("<dark_red>Recompensa: " + plugin.stats().nameOf(target)));
        for (int i = 0; i < list.size() && i < size; i++) {
            gui.getInventory().setItem(i, list.get(i).item.clone());
        }
        p.openInventory(gui.getInventory());
    }

    // ---------- Comandos ----------

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Solo jugadores.");
            return true;
        }
        if (a.length == 0) {
            Msg.send(p, "<yellow>/bounty set <jugador> <gray>- pon el item de tu mano como recompensa");
            Msg.send(p, "<yellow>/bounty list <gray>- ver recompensas activas");
            Msg.send(p, "<yellow>/bounty view <jugador> <gray>- ver los items de una recompensa");
            Msg.send(p, "<yellow>/bounty cancel <jugador> <gray>- retirar tus items");
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "set", "add" -> set(p, a);
            case "list" -> openList(p);
            case "view" -> {
                UUID t = a.length >= 2 ? plugin.stats().findByName(a[1]) : null;
                if (t == null) Msg.send(p, "<red>Uso: /bounty view <jugador>");
                else openView(p, t);
            }
            case "cancel" -> cancel(p, a);
            default -> Msg.send(p, "<red>Subcomando desconocido. Usa /bounty");
        }
        return true;
    }

    private void set(Player p, String[] a) {
        if (a.length < 2) {
            Msg.send(p, "<red>Uso: /bounty set <jugador> (con el item en la mano)");
            return;
        }
        UUID target = plugin.stats().findByName(a[1]);
        if (target == null) {
            Msg.send(p, "<red>Ese jugador no existe (tiene que haber entrado al server antes).");
            return;
        }
        if (target.equals(p.getUniqueId())) {
            Msg.send(p, "<red>No puedes ponerte una recompensa a ti mismo.");
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (Items.isEmpty(hand)) {
            Msg.send(p, "<red>Sostén en la mano el item que quieres dar como recompensa.");
            return;
        }
        List<Entry> list = bounties.computeIfAbsent(target, k -> new ArrayList<>());
        int max = plugin.getConfig().getInt("bounties.max-items-per-target", 27);
        if (list.size() >= max) {
            Msg.send(p, "<red>Ese jugador ya tiene el maximo de recompensas (" + max + ").");
            return;
        }
        ItemStack stake = hand.clone();
        p.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
        list.add(new Entry(p.getUniqueId(), stake, System.currentTimeMillis()));
        file.dirty();

        String targetName = plugin.stats().nameOf(target);
        Component msg = Msg.pre("<yellow>" + p.getName() + " <gray>puso recompensa por <red>" + targetName
                + "<gray>: <white>" + stake.getAmount() + "x ").append(stake.displayName());
        Msg.broadcast(msg);
    }

    private void cancel(Player p, String[] a) {
        UUID target = a.length >= 2 ? plugin.stats().findByName(a[1]) : null;
        if (target == null) {
            Msg.send(p, "<red>Uso: /bounty cancel <jugador>");
            return;
        }
        List<Entry> list = bounties.get(target);
        int returned = 0;
        if (list != null) {
            Iterator<Entry> it = list.iterator();
            while (it.hasNext()) {
                Entry e = it.next();
                if (p.getUniqueId().equals(e.setter)) {
                    plugin.pending().give(p.getUniqueId(), e.item.clone());
                    it.remove();
                    returned++;
                }
            }
            if (list.isEmpty()) bounties.remove(target);
        }
        if (returned == 0) {
            Msg.send(p, "<red>No tienes items puestos sobre ese jugador.");
        } else {
            file.dirty();
            Msg.send(p, "<green>Recuperaste " + returned + " item(s).");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.addAll(List.of("set", "list", "view", "cancel"));
        } else if (a.length == 2) {
            out.addAll(plugin.stats().allNames());
        }
        out.removeIf(x -> !x.toLowerCase().startsWith(a[a.length - 1].toLowerCase()));
        return out;
    }
}
