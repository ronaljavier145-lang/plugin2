package net.vegamc.core.util;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;

/** Archivo YAML de datos con guardado diferido ("dirty"). */
public final class DataFile {
    private final JavaPlugin plugin;
    private final File file;
    private final YamlConfiguration yaml;
    private Runnable beforeSave;
    private boolean dirty;

    public DataFile(JavaPlugin plugin, String name) {
        this.plugin = plugin;
        plugin.getDataFolder().mkdirs();
        this.file = new File(plugin.getDataFolder(), name);
        this.yaml = YamlConfiguration.loadConfiguration(file);
    }

    public YamlConfiguration yaml() {
        return yaml;
    }

    /** Se ejecuta justo antes de escribir el archivo (para volcar datos en memoria al YAML). */
    public void beforeSave(Runnable r) {
        this.beforeSave = r;
    }

    public void dirty() {
        dirty = true;
    }

    public void saveIfDirty() {
        if (dirty) saveNow();
    }

    public void saveNow() {
        try {
            if (beforeSave != null) beforeSave.run();
            yaml.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().severe("No se pudo guardar " + file.getName() + ": " + ex.getMessage());
        }
    }
}
