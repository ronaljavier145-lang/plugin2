package net.vegamc.core.effects;

import net.vegamc.core.VegaCore;
import net.vegamc.core.util.Gui;
import net.vegamc.core.util.Items;
import net.vegamc.core.util.Msg;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** Efectos al matar. Cada efecto se define en config.yml (killeffects.effects). */
public final class EffectsModule implements CommandExecutor, TabCompleter {
    private final VegaCore plugin;

    public EffectsModule(VegaCore plugin) {
        this.plugin = plugin;
        plugin.cmd("killeffect", this);
    }

    private ConfigurationSection effects() {
        return plugin.getConfig().getConfigurationSection("killeffects.effects");
    }

    private boolean has(Player p, String id) {
        ConfigurationSection e = effects() == null ? null : effects().getConfigurationSection(id);
        if (e == null) return false;
        String perm = e.getString("permission", "");
        return perm.isEmpty() || p.hasPermission(perm);
    }

    /** Reproduce el efecto elegido por el killer en la posicion de la victima. */
    public void play(Player killer, Location loc) {
        if (effects() == null) return;
        String id = plugin.stats().get(killer).effect;
        if (id == null || id.isEmpty()) id = plugin.getConfig().getString("killeffects.default", "");
        if (id.isEmpty() || !has(killer, id)) return;
        ConfigurationSection e = effects().getConfigurationSection(id);
        if (e == null) return;

        World w = loc.getWorld();
        if (e.getBoolean("lightning")) w.strikeLightningEffect(loc);

        String particleName = e.getString("particle");
        if (particleName != null && !particleName.isBlank()) {
            Particle particle = Registry.PARTICLE_TYPE.get(NamespacedKey.minecraft(particleName.toLowerCase()));
            if (particle != null) {
                try {
                    w.spawnParticle(particle, loc.clone().add(0, 1, 0), e.getInt("count", 40), 0.4, 0.8, 0.4, 0.05);
                } catch (IllegalArgumentException ignored) {
                    // particula que requiere datos extra: se ignora
                }
            }
        }
        String sound = e.getString("sound");
        if (sound != null && !sound.isBlank()) w.playSound(loc, sound, 1f, 1f);
    }

    private void select(Player p, String id) {
        plugin.stats().get(p).effect = id;
        plugin.stats().dirty();
        if (id.isEmpty()) {
            Msg.send(p, "<gray>Efecto de kill desactivado.");
        } else {
            ConfigurationSection e = effects().getConfigurationSection(id);
            Msg.send(p, "<green>Efecto seleccionado: <white>" + (e == null ? id : e.getString("name", id)));
        }
    }

    private void openGui(Player p) {
        ConfigurationSection all = effects();
        if (all == null || all.getKeys(false).isEmpty()) {
            Msg.send(p, "<red>No hay efectos configurados.");
            return;
        }
        List<String> ids = new ArrayList<>(all.getKeys(false));
        int size = Math.min(54, ((ids.size() + 1 + 8) / 9) * 9);
        Gui gui = new Gui(size, Msg.parse("<dark_gray>Efectos de kill"));
        String current = plugin.stats().get(p).effect;

        for (int i = 0; i < ids.size() && i < size - 1; i++) {
            String id = ids.get(i);
            ConfigurationSection e = all.getConfigurationSection(id);
            if (e == null) continue;
            Material icon = Material.matchMaterial(e.getString("icon", "NETHER_STAR"));
            if (icon == null) icon = Material.NETHER_STAR;
            boolean owned = has(p, id);
            boolean selected = id.equals(current);
            String status = selected ? "<green>Seleccionado" : owned ? "<yellow>Click para seleccionar" : "<red>Bloqueado";
            gui.getInventory().setItem(i, Items.icon(icon, e.getString("name", id), List.of("", status), selected));
        }
        gui.getInventory().setItem(size - 1, Items.icon(Material.BARRIER, "<red>Sin efecto", List.of("<gray>Click para desactivar"), false));

        gui.onClick(ev -> {
            if (!(ev.getWhoClicked() instanceof Player pl)) return;
            int slot = ev.getSlot();
            if (slot == size - 1) {
                select(pl, "");
                pl.closeInventory();
            } else if (slot >= 0 && slot < ids.size()) {
                String id = ids.get(slot);
                if (has(pl, id)) {
                    select(pl, id);
                    pl.closeInventory();
                } else {
                    Msg.send(pl, "<red>No tienes ese efecto.");
                }
            }
        });
        p.openInventory(gui.getInventory());
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Solo jugadores.");
            return true;
        }
        if (a.length == 0) {
            openGui(p);
            return true;
        }
        if (a[0].equalsIgnoreCase("none") || a[0].equalsIgnoreCase("off")) {
            select(p, "");
            return true;
        }
        String id = a[0].toLowerCase();
        if (effects() == null || !effects().isConfigurationSection(id)) {
            Msg.send(p, "<red>Ese efecto no existe. Usa /killeffect para ver la lista.");
        } else if (!has(p, id)) {
            Msg.send(p, "<red>No tienes ese efecto.");
        } else {
            select(p, id);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.add("none");
            if (effects() != null) out.addAll(effects().getKeys(false));
        }
        out.removeIf(x -> !x.toLowerCase().startsWith(a[a.length - 1].toLowerCase()));
        return out;
    }
}
