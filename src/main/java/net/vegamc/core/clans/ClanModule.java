package net.vegamc.core.clans;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.vegamc.core.VegaCore;
import net.vegamc.core.util.Colors;
import net.vegamc.core.util.DataFile;
import net.vegamc.core.util.Msg;
import org.bukkit.Bukkit;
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
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Clanes con invitaciones, chat privado, friendly-fire y ranking por puntos (kills). */
public final class ClanModule implements CommandExecutor, TabCompleter, Listener {

    public static final class Clan {
        public String name;
        public String tag;
        /** Nombre visible con colores, tal como lo escribio el lider (&a, &#RRGGBB...). Vacio = usa name. */
        public String display = "";
        public UUID owner;
        public final Set<UUID> members = new LinkedHashSet<>();
        public int points;
        public int kills;
        public long created;

        private boolean noDisplay() {
            return display == null || display.isBlank();
        }

        /** Para meter dentro de mensajes MiniMessage del plugin. */
        public String displayMini() {
            return noDisplay() ? name : Colors.mini(display);
        }

        /** Para PlaceholderAPI (formato clasico con hex incluido). */
        public String displayLegacy() {
            return noDisplay() ? name : Colors.legacy(display);
        }

        /** Sin colores. */
        public String displayPlain() {
            return noDisplay() ? name : Colors.plain(display);
        }
    }

    private record Invite(Clan clan, long expires) {}

    private final VegaCore plugin;
    private final DataFile file;
    private final Map<String, Clan> byKey = new LinkedHashMap<>();
    private final Map<UUID, Clan> byMember = new HashMap<>();
    private final Map<UUID, Invite> invites = new HashMap<>();
    private final Set<UUID> chatToggle = new HashSet<>();

    public ClanModule(VegaCore plugin) {
        this.plugin = plugin;
        this.file = plugin.dataFile("clans.yml");
        load();
        file.beforeSave(this::write);
        plugin.cmd("clan", this);
        plugin.cmd("cc", (s, c, l, a) -> {
            if (!(s instanceof Player p)) return true;
            Clan clan = byMember.get(p.getUniqueId());
            if (clan == null) {
                Msg.send(p, "<red>No estas en un clan.");
            } else if (a.length == 0) {
                Msg.send(p, "<red>Uso: /cc <mensaje>");
            } else {
                clanChat(p, clan, String.join(" ", a));
            }
            return true;
        });
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void disable() {
    }

    // ---------- Persistencia ----------

    private void load() {
        ConfigurationSection root = file.yaml().getConfigurationSection("clans");
        if (root == null) return;
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s == null) continue;
            try {
                Clan c = new Clan();
                c.name = s.getString("name", key);
                c.tag = s.getString("tag", "???");
                c.display = s.getString("display", "");
                c.owner = UUID.fromString(s.getString("owner", ""));
                for (String m : s.getStringList("members")) c.members.add(UUID.fromString(m));
                c.points = s.getInt("points");
                c.kills = s.getInt("kills");
                c.created = s.getLong("created");
                c.members.add(c.owner);
                byKey.put(key, c);
                for (UUID m : c.members) byMember.put(m, c);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void write() {
        YamlConfiguration y = file.yaml();
        y.set("clans", null);
        for (Map.Entry<String, Clan> e : byKey.entrySet()) {
            String p = "clans." + e.getKey() + ".";
            Clan c = e.getValue();
            y.set(p + "name", c.name);
            y.set(p + "tag", c.tag);
            y.set(p + "display", c.display);
            y.set(p + "owner", c.owner.toString());
            List<String> ms = new ArrayList<>();
            for (UUID m : c.members) ms.add(m.toString());
            y.set(p + "members", ms);
            y.set(p + "points", c.points);
            y.set(p + "kills", c.kills);
            y.set(p + "created", c.created);
        }
    }

    // ---------- API para otros modulos ----------

    public Clan clanOf(UUID id) {
        return byMember.get(id);
    }

    public List<Clan> top(int n) {
        List<Clan> l = new ArrayList<>(byKey.values());
        l.sort(Comparator.comparingInt((Clan c) -> c.points).reversed());
        return l.subList(0, Math.min(n, l.size()));
    }

    public void onKill(Player killer) {
        Clan c = byMember.get(killer.getUniqueId());
        if (c == null) return;
        c.kills++;
        c.points += plugin.getConfig().getInt("clans.points-per-kill", 1);
        file.dirty();
    }

    // ---------- Eventos ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (plugin.getConfig().getBoolean("clans.friendly-fire", false)) return;
        if (!(e.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player direct) {
            attacker = direct;
        } else if (e.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player shooter) {
            attacker = shooter;
        }
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) return;
        Clan a = byMember.get(attacker.getUniqueId());
        if (a != null && a == byMember.get(victim.getUniqueId())) {
            e.setCancelled(true);
            attacker.sendActionBar(Msg.parse("<red>No puedes golpear a tu compañero de clan"));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!chatToggle.contains(p.getUniqueId())) return;
        Clan clan = byMember.get(p.getUniqueId());
        if (clan == null) {
            chatToggle.remove(p.getUniqueId());
            return;
        }
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message());
        Bukkit.getScheduler().runTask(plugin, () -> clanChat(p, clan, text));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        chatToggle.remove(e.getPlayer().getUniqueId());
        invites.remove(e.getPlayer().getUniqueId());
    }

    private void clanChat(Player from, Clan clan, String text) {
        Component line = Msg.parse("<dark_aqua>[Clan] <white>" + from.getName() + "<gray>: ")
                .append(Component.text(text, NamedTextColor.GRAY));
        for (UUID m : clan.members) {
            Player pl = Bukkit.getPlayer(m);
            if (pl != null) pl.sendMessage(line);
        }
    }

    private void tellClan(Clan clan, String msg) {
        for (UUID m : clan.members) {
            Player pl = Bukkit.getPlayer(m);
            if (pl != null) Msg.send(pl, msg);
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
            help(p);
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "create" -> create(p, a);
            case "disband" -> disband(p);
            case "invite" -> invite(p, a);
            case "accept" -> accept(p);
            case "leave" -> leave(p);
            case "kick" -> kick(p, a);
            case "transfer" -> transfer(p, a);
            case "displayname", "display" -> displayName(p, a);
            case "info" -> info(p, a);
            case "top" -> top(p);
            case "chat" -> {
                if (byMember.get(p.getUniqueId()) == null) {
                    Msg.send(p, "<red>No estas en un clan.");
                } else if (chatToggle.remove(p.getUniqueId())) {
                    Msg.send(p, "<gray>Chat de clan <red>desactivado</red>.");
                } else {
                    chatToggle.add(p.getUniqueId());
                    Msg.send(p, "<gray>Chat de clan <green>activado</green>. Todo lo que escribas va al clan.");
                }
            }
            default -> help(p);
        }
        return true;
    }

    private void help(Player p) {
        Msg.send(p, "<yellow>/clan create <nombre> <tag> <dark_gray>| <yellow>/clan invite <jugador> <dark_gray>| <yellow>/clan accept");
        Msg.send(p, "<yellow>/clan leave <dark_gray>| <yellow>/clan kick <jugador> <dark_gray>| <yellow>/clan transfer <jugador> <dark_gray>| <yellow>/clan disband");
        Msg.send(p, "<yellow>/clan info [clan] <dark_gray>| <yellow>/clan top <dark_gray>| <yellow>/clan chat <dark_gray>| <yellow>/cc <mensaje>");
        Msg.send(p, "<yellow>/clan displayname <texto|reset> <gray>- nombre visible con colores (&a, &l, &#RRGGBB)");
    }

    private void create(Player p, String[] a) {
        if (byMember.containsKey(p.getUniqueId())) {
            Msg.send(p, "<red>Ya estas en un clan.");
            return;
        }
        if (a.length < 3) {
            Msg.send(p, "<red>Uso: /clan create <nombre> <tag>");
            return;
        }
        String name = a[1];
        String tag = a[2];
        int maxName = plugin.getConfig().getInt("clans.max-name-length", 16);
        int maxTag = plugin.getConfig().getInt("clans.max-tag-length", 5);
        if (!name.matches("[A-Za-z0-9_]{3," + maxName + "}")) {
            Msg.send(p, "<red>Nombre invalido (3-" + maxName + " letras, numeros o _).");
            return;
        }
        if (!tag.matches("[A-Za-z0-9]{2," + maxTag + "}")) {
            Msg.send(p, "<red>Tag invalido (2-" + maxTag + " letras o numeros).");
            return;
        }
        if (byKey.containsKey(name.toLowerCase())) {
            Msg.send(p, "<red>Ya existe un clan con ese nombre.");
            return;
        }
        for (Clan other : byKey.values()) {
            if (other.tag.equalsIgnoreCase(tag)) {
                Msg.send(p, "<red>Ya existe un clan con ese tag.");
                return;
            }
        }
        Clan clan = new Clan();
        clan.name = name;
        clan.tag = tag.toUpperCase();
        clan.owner = p.getUniqueId();
        clan.members.add(p.getUniqueId());
        clan.created = System.currentTimeMillis();
        byKey.put(name.toLowerCase(), clan);
        byMember.put(p.getUniqueId(), clan);
        file.dirty();
        Msg.broadcast("<green>" + p.getName() + " <gray>fundo el clan <gold>" + clan.displayMini() + " <gray>[" + clan.tag + "]");
    }

    private void disband(Player p) {
        Clan clan = byMember.get(p.getUniqueId());
        if (clan == null || !clan.owner.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Solo el lider puede disolver el clan.");
            return;
        }
        tellClan(clan, "<red>El clan fue disuelto por el lider.");
        for (UUID m : clan.members) {
            byMember.remove(m);
            chatToggle.remove(m);
        }
        byKey.remove(clan.name.toLowerCase());
        file.dirty();
    }

    private void invite(Player p, String[] a) {
        Clan clan = byMember.get(p.getUniqueId());
        if (clan == null || !clan.owner.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Solo el lider puede invitar.");
            return;
        }
        if (a.length < 2) {
            Msg.send(p, "<red>Uso: /clan invite <jugador>");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[1]);
        if (t == null) {
            Msg.send(p, "<red>Ese jugador no esta conectado.");
            return;
        }
        if (byMember.containsKey(t.getUniqueId())) {
            Msg.send(p, "<red>Ese jugador ya esta en un clan.");
            return;
        }
        if (clan.members.size() >= plugin.getConfig().getInt("clans.max-members", 10)) {
            Msg.send(p, "<red>Tu clan esta lleno.");
            return;
        }
        long timeout = plugin.getConfig().getLong("clans.invite-timeout-seconds", 60) * 1000L;
        invites.put(t.getUniqueId(), new Invite(clan, System.currentTimeMillis() + timeout));
        Msg.send(p, "<green>Invitacion enviada a " + t.getName() + ".");
        Msg.send(t, "<yellow>" + p.getName() + " te invito al clan <gold>" + clan.name + "<yellow>. Usa <white>/clan accept");
    }

    private void accept(Player p) {
        Invite inv = invites.remove(p.getUniqueId());
        if (inv == null || inv.expires() < System.currentTimeMillis()) {
            Msg.send(p, "<red>No tienes invitaciones pendientes.");
            return;
        }
        Clan clan = inv.clan();
        if (!byKey.containsKey(clan.name.toLowerCase())) {
            Msg.send(p, "<red>Ese clan ya no existe.");
            return;
        }
        if (byMember.containsKey(p.getUniqueId())) {
            Msg.send(p, "<red>Ya estas en un clan.");
            return;
        }
        if (clan.members.size() >= plugin.getConfig().getInt("clans.max-members", 10)) {
            Msg.send(p, "<red>Ese clan esta lleno.");
            return;
        }
        clan.members.add(p.getUniqueId());
        byMember.put(p.getUniqueId(), clan);
        file.dirty();
        tellClan(clan, "<green>" + p.getName() + " se unio al clan.");
    }

    private void leave(Player p) {
        Clan clan = byMember.get(p.getUniqueId());
        if (clan == null) {
            Msg.send(p, "<red>No estas en un clan.");
            return;
        }
        if (clan.owner.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Eres el lider: usa /clan transfer <jugador> o /clan disband.");
            return;
        }
        clan.members.remove(p.getUniqueId());
        byMember.remove(p.getUniqueId());
        chatToggle.remove(p.getUniqueId());
        file.dirty();
        Msg.send(p, "<gray>Saliste del clan.");
        tellClan(clan, "<yellow>" + p.getName() + " salio del clan.");
    }

    private void kick(Player p, String[] a) {
        Clan clan = byMember.get(p.getUniqueId());
        if (clan == null || !clan.owner.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Solo el lider puede expulsar.");
            return;
        }
        UUID t = a.length >= 2 ? plugin.stats().findByName(a[1]) : null;
        if (t == null || !clan.members.contains(t) || t.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Uso: /clan kick <miembro>");
            return;
        }
        clan.members.remove(t);
        byMember.remove(t);
        chatToggle.remove(t);
        file.dirty();
        tellClan(clan, "<yellow>" + plugin.stats().nameOf(t) + " fue expulsado del clan.");
        Player tp = Bukkit.getPlayer(t);
        if (tp != null) Msg.send(tp, "<red>Fuiste expulsado del clan " + clan.name + ".");
    }

    private void transfer(Player p, String[] a) {
        Clan clan = byMember.get(p.getUniqueId());
        if (clan == null || !clan.owner.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Solo el lider puede transferir el clan.");
            return;
        }
        UUID t = a.length >= 2 ? plugin.stats().findByName(a[1]) : null;
        if (t == null || !clan.members.contains(t) || t.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Uso: /clan transfer <miembro>");
            return;
        }
        clan.owner = t;
        file.dirty();
        tellClan(clan, "<gold>" + plugin.stats().nameOf(t) + " es el nuevo lider del clan.");
    }

    private void displayName(Player p, String[] a) {
        Clan clan = byMember.get(p.getUniqueId());
        if (clan == null || !clan.owner.equals(p.getUniqueId())) {
            Msg.send(p, "<red>Solo el lider puede cambiar el nombre visible del clan.");
            return;
        }
        if (a.length < 2) {
            Msg.send(p, "<red>Uso: /clan displayname <texto|reset> <gray>(acepta &a, &l, &#RRGGBB)");
            return;
        }
        String raw = String.join(" ", Arrays.copyOfRange(a, 1, a.length)).trim();
        if (raw.equalsIgnoreCase("reset")) {
            clan.display = "";
            file.dirty();
            Msg.send(p, "<gray>Nombre visible restablecido.");
            return;
        }

        String perm = plugin.getConfig().getString("clans.color-permission", "");
        boolean canColor = plugin.getConfig().getBoolean("clans.allow-colors", true)
                && (perm.isEmpty() || p.hasPermission(perm));
        if (Colors.hasColor(raw) && !canColor) {
            Msg.send(p, "<red>No tienes permiso para usar colores en el nombre del clan.");
            return;
        }

        String plain = Colors.plain(raw);
        int max = plugin.getConfig().getInt("clans.max-displayname-length", 24);
        if (plain.length() < 2 || plain.length() > max) {
            Msg.send(p, "<red>El nombre visible debe tener entre 2 y " + max + " caracteres (sin contar los colores).");
            return;
        }
        if (!plain.matches("[\\p{L}\\p{N} _.\\-]+")) {
            Msg.send(p, "<red>Solo letras, numeros, espacios, _ . y -");
            return;
        }
        for (Clan other : byKey.values()) {
            if (other != clan && (other.name.equalsIgnoreCase(plain) || other.displayPlain().equalsIgnoreCase(plain))) {
                Msg.send(p, "<red>Ya existe otro clan con ese nombre.");
                return;
            }
        }
        clan.display = raw;
        file.dirty();
        Msg.send(p, "<green>Nombre visible actualizado: <white>" + clan.displayMini());
    }

    private void info(Player p, String[] a) {
        Clan clan = a.length >= 2 ? byKey.get(a[1].toLowerCase()) : byMember.get(p.getUniqueId());
        if (clan == null) {
            Msg.send(p, "<red>Clan no encontrado.");
            return;
        }
        Msg.raw(p, "<gold><bold>" + clan.displayMini() + "</bold> <gray>[" + clan.tag + "]");
        Msg.raw(p, "<gray>Lider: <white>" + plugin.stats().nameOf(clan.owner));
        Msg.raw(p, "<gray>Puntos: <yellow>" + clan.points + " <gray>Kills: <green>" + clan.kills);
        StringBuilder sb = new StringBuilder();
        for (UUID m : clan.members) {
            boolean online = Bukkit.getPlayer(m) != null;
            sb.append(online ? "<green>" : "<dark_gray>").append(plugin.stats().nameOf(m)).append("<gray>, ");
        }
        Msg.raw(p, "<gray>Miembros (" + clan.members.size() + "): " + sb);
    }

    private void top(Player p) {
        Msg.send(p, "<gold>Top clanes");
        int i = 1;
        for (Clan c : top(10)) {
            Msg.raw(p, "<gray>" + i++ + ". <white>" + c.displayMini() + " <gray>[" + c.tag + "] <dark_gray>- <yellow>" + c.points + " pts");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.addAll(List.of("create", "disband", "invite", "accept", "leave", "kick", "transfer", "displayname", "info", "top", "chat"));
        } else if (a.length == 2) {
            switch (a[0].toLowerCase()) {
                case "invite" -> Bukkit.getOnlinePlayers().forEach(pl -> out.add(pl.getName()));
                case "kick", "transfer" -> out.addAll(plugin.stats().allNames());
                case "info" -> byKey.values().forEach(cl -> out.add(cl.name));
                default -> {
                }
            }
        }
        out.removeIf(x -> !x.toLowerCase().startsWith(a[a.length - 1].toLowerCase()));
        return out;
    }
}
