package net.vegamc.core.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.regex.Pattern;

/**
 * Colores escritos por jugadores o admins: acepta &amp;a, &amp;l, &amp;#RRGGBB, #RRGGBB y &lt;#RRGGBB&gt;.
 * Se convierte siempre a Component (nunca se interpreta como MiniMessage crudo), asi que es seguro.
 */
public final class Colors {
    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.builder()
            .character('&').hexColors().build();
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.builder()
            .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private static final Pattern BRACE_HEX = Pattern.compile("<#([0-9a-fA-F]{6})>");
    private static final Pattern BARE_HEX = Pattern.compile("(?<!&)#([0-9a-fA-F]{6})");
    private static final Pattern OBFUSCATED = Pattern.compile("&[kK]");
    private static final Pattern HAS_COLOR = Pattern.compile("&[0-9a-fA-FlLmMnNoOrR]|&#[0-9a-fA-F]{6}|#[0-9a-fA-F]{6}|<#[0-9a-fA-F]{6}>");

    private Colors() {}

    private static String normalize(String raw) {
        String s = raw == null ? "" : raw.trim();
        s = BRACE_HEX.matcher(s).replaceAll("&#$1");
        s = BARE_HEX.matcher(s).replaceAll("&#$1");
        s = OBFUSCATED.matcher(s).replaceAll(""); // sin texto "glitch" (&k)
        return s;
    }

    public static boolean hasColor(String raw) {
        return raw != null && HAS_COLOR.matcher(raw).find();
    }

    public static Component component(String raw) {
        return AMP.deserialize(normalize(raw));
    }

    /** Texto sin colores (para contar largo, comparar o mostrar donde no hay color). */
    public static String plain(String raw) {
        return PlainTextComponentSerializer.plainText().serialize(component(raw));
    }

    /** Para meter dentro de otros mensajes MiniMessage del plugin. */
    public static String mini(String raw) {
        return MiniMessage.miniMessage().serialize(component(raw));
    }

    /** Formato clasico con simbolo de seccion, listo para devolver desde PlaceholderAPI (hex incluido). */
    public static String legacy(String raw) {
        return SECTION.serialize(component(raw));
    }
}
