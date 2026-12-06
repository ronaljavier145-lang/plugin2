package net.vegamc.core.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

public final class Locs {
    private Locs() {}

    public static void put(ConfigurationSection s, String path, Location l) {
        s.set(path + ".world", l.getWorld().getName());
        s.set(path + ".x", l.getX());
        s.set(path + ".y", l.getY());
        s.set(path + ".z", l.getZ());
        s.set(path + ".yaw", l.getYaw());
        s.set(path + ".pitch", l.getPitch());
    }

    public static Location get(ConfigurationSection s, String path) {
        String w = s.getString(path + ".world");
        if (w == null) return null;
        World world = Bukkit.getWorld(w);
        if (world == null) return null;
        return new Location(world,
                s.getDouble(path + ".x"), s.getDouble(path + ".y"), s.getDouble(path + ".z"),
                (float) s.getDouble(path + ".yaw"), (float) s.getDouble(path + ".pitch"));
    }

    public static String pretty(Location l) {
        return l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ() + " (" + l.getWorld().getName() + ")";
    }

    public static String mmss(int seconds) {
        if (seconds < 0) seconds = 0;
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }
}
