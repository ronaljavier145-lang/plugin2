package net.vegamc.core.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

public final class Items {
    private Items() {}

    /** Convierte "DIAMOND:5" (o "DIAMOND") en un ItemStack. Devuelve null si es invalido. */
    public static ItemStack parse(String spec) {
        if (spec == null || spec.isBlank()) return null;
        String[] p = spec.trim().split(":");
        Material m = Material.matchMaterial(p[0]);
        if (m == null || m.isAir() || !m.isItem()) return null;
        int amount = 1;
        if (p.length > 1) {
            try {
                amount = Math.max(1, Integer.parseInt(p[1].trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return new ItemStack(m, amount);
    }

    /** Item decorativo para GUIs: nombre y lore en MiniMessage, sin cursiva por defecto. */
    public static ItemStack icon(Material material, String name, List<String> lore, boolean glow) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        meta.displayName(Msg.parse(name).decoration(TextDecoration.ITALIC, false));
        List<Component> lines = new ArrayList<>();
        if (lore != null) {
            for (String l : lore) lines.add(Msg.parse(l).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lines);
        if (glow) meta.setEnchantmentGlintOverride(true);
        item.setItemMeta(meta);
        return item;
    }

    public static boolean isEmpty(ItemStack i) {
        return i == null || i.getType().isAir() || i.getAmount() <= 0;
    }

    /** Filtra una lista cruda de YAML dejando solo ItemStacks validos. */
    public static List<ItemStack> readList(List<?> raw) {
        List<ItemStack> out = new ArrayList<>();
        if (raw == null) return out;
        for (Object o : raw) {
            if (o instanceof ItemStack it && !isEmpty(it)) out.add(it);
        }
        return out;
    }

    /** Todos los items no vacios de un inventario. */
    public static List<ItemStack> contents(Inventory inv) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack it : inv.getContents()) {
            if (!isEmpty(it)) out.add(it.clone());
        }
        return out;
    }
}
