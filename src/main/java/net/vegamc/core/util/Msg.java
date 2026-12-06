package net.vegamc.core.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;

/** Mensajes con MiniMessage y prefijo configurable. */
public final class Msg {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static String prefix = "";

    private Msg() {}

    public static void init(FileConfiguration cfg) {
        prefix = cfg.getString("prefix", "");
    }

    public static Component parse(String s) {
        return MM.deserialize(s);
    }

    public static Component pre(String s) {
        return MM.deserialize(prefix + s);
    }

    public static void send(CommandSender to, String s) {
        to.sendMessage(pre(s));
    }

    public static void raw(CommandSender to, String s) {
        to.sendMessage(parse(s));
    }

    public static void broadcast(String s) {
        Bukkit.broadcast(pre(s));
    }

    public static void broadcast(Component c) {
        Bukkit.broadcast(c);
    }
}
