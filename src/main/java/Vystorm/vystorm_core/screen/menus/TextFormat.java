package Vystorm.vystorm_core.screen.menus;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * Colour codes that another plugin left unparsed in a menu title or item text ({@code &c}, {@code &#ff8800},
 * {@code {#ff8800}}, {@code <#ff8800>}, {@code &x&f&f&8&8&0&0}, MiniMessage colour tags such as {@code <gradient>}).
 * The chest shows them as raw text too, but most plugins that do this expect a chat-style parser in between, so the
 * screen shows the colours meant. Only colours and text styles are parsed: no click, hover, insertion or other tags,
 * so text that players wrote (renamed items in an auction house) can never become a command or a link. Pure.
 */
final class TextFormat {
    private TextFormat() {}

    /** Something that looks like a colour code or a MiniMessage style tag. */
    static final Pattern RAW = Pattern.compile("[&§][0-9a-fk-orA-FK-OR]|[&§]#[0-9a-fA-F]{6}|\\{#[0-9a-fA-F]{6}}|[&§][xX]([&§][0-9a-fA-F]){6}"
            + "|</?(?:#[0-9a-fA-F]{6}|gradient|rainbow|color|colour|c|bold|b|italic|i|em|underlined|u|strikethrough|st|obfuscated|obf|reset"
            + "|black|dark_blue|dark_green|dark_aqua|dark_red|dark_purple|gold|gray|grey|dark_gray|dark_grey|blue|green|aqua|red"
            + "|light_purple|yellow|white)(?::[^<>]*)?>");

    private static final MiniMessage STYLES = MiniMessage.builder()
            .tags(TagResolver.resolver(StandardTags.color(), StandardTags.decorations(), StandardTags.gradient(),
                    StandardTags.rainbow(), StandardTags.reset()))
            .build();

    private static final Pattern BUNGEE_HEX = Pattern.compile("[&§][xX]((?:[&§][0-9a-fA-F]){6})");
    private static final Pattern HEX = Pattern.compile("[&§]#([0-9a-fA-F]{6})|\\{#([0-9a-fA-F]{6})}");
    private static final Pattern LEGACY = Pattern.compile("[&§]([0-9a-fk-orA-FK-OR])");

    /** Spigot's titles: legacy text with § codes, hex colours as §x§r§r§g§g§b§b. */
    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.builder()
            .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    /** True when the plain text of {@code text} holds a colour code or a style tag. */
    static boolean hasRawCodes(Component text) {
        return text != null && RAW.matcher(plain(text)).find();
    }

    /** The component with its raw codes parsed; unchanged (same object) when it has none. */
    static Component format(Component text) {
        if (text == null || text instanceof TranslatableComponent || !hasRawCodes(text)) return text;
        Component parsed = STYLES.deserialize(toMiniMessage(plain(text)));
        return parsed.applyFallbackStyle(text.style());
    }

    /**
     * Legacy codes as MiniMessage tags. A legacy colour also ends bold, italic and the other styles, so every colour
     * starts with {@code <reset>} as in the chest.
     */
    static String toMiniMessage(String text) {
        String out = replace(BUNGEE_HEX, text, m -> "<reset><#" + m.group(1).replaceAll("[&§]", "") + ">");
        out = replace(HEX, out, m -> "<reset><#" + (m.group(1) != null ? m.group(1) : m.group(2)) + ">");
        return replace(LEGACY, out, m -> tag(m.group(1).toLowerCase(Locale.ROOT).charAt(0)));
    }

    private static String tag(char code) {
        return switch (code) {
            case '0' -> "<reset><black>"; case '1' -> "<reset><dark_blue>"; case '2' -> "<reset><dark_green>";
            case '3' -> "<reset><dark_aqua>"; case '4' -> "<reset><dark_red>"; case '5' -> "<reset><dark_purple>";
            case '6' -> "<reset><gold>"; case '7' -> "<reset><gray>"; case '8' -> "<reset><dark_gray>";
            case '9' -> "<reset><blue>"; case 'a' -> "<reset><green>"; case 'b' -> "<reset><aqua>";
            case 'c' -> "<reset><red>"; case 'd' -> "<reset><light_purple>"; case 'e' -> "<reset><yellow>";
            case 'f' -> "<reset><white>"; case 'k' -> "<obfuscated>"; case 'l' -> "<bold>";
            case 'm' -> "<strikethrough>"; case 'n' -> "<underlined>"; case 'o' -> "<italic>";
            default -> "<reset>";
        };
    }

    private static String replace(Pattern pattern, String text, java.util.function.Function<Matcher, String> with) {
        Matcher m = pattern.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(with.apply(m)));
        m.appendTail(out);
        return out.toString();
    }

    /**
     * Spigot has no component titles: Core then gets the plain chest name ("container.chest"). The legacy title
     * string of the view, with its § colours, is the real one.
     */
    static boolean isFallbackTitle(Component title) {
        return title instanceof TranslatableComponent t && t.key().equals("container.chest") && t.children().isEmpty();
    }

    /** A legacy (§) title as a component; null when it is empty or only the default chest name. */
    static Component legacyTitle(String legacy) {
        if (legacy == null || legacy.isBlank()) return null;
        Component title = SECTION.deserialize(legacy);
        String plain = plain(title).strip();
        if (plain.isEmpty() || plain.equals("container.chest") || plain.equalsIgnoreCase("Chest")) return null;
        return title;
    }

    static String plain(Component text) {
        if (text instanceof TextComponent t && t.children().isEmpty()) return t.content();
        return PlainTextComponentSerializer.plainText().serialize(text);
    }
}
