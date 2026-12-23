package Vystorm.vystorm_core.screen;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * A screen described as an HTML document with CSS (since 0.90.0, capability {@code screen-html}), opened with
 * {@code api.gui().screens().openHtml(plugin, player, screen)}. Core renders it on the screen's map canvas so it looks
 * as in a browser, keeps links, buttons and fields working, and scrolls long pages.
 *
 * <p>Placeholders: {@code {name}} is replaced by {@link #values()} (HTML-escaped), {@code {lang:namespace:key}} by the
 * viewer's language. No JavaScript runs and nothing is loaded from the network: images, stylesheets and fonts come from
 * {@code data:} URIs, the plugin's data folder or its jar (relative paths). See docs/API.md "HTML screens".
 *
 * @param id       screen id, unique per plugin (Back history key {@code html:<plugin>:<id>})
 * @param html     the document (HTML5; markup errors are repaired)
 * @param css      extra CSS, applied after the document's own styles; may be empty
 * @param grid     canvas size in map tiles (each 128 x 127 pixels; at most 8 x 8)
 * @param values   placeholder values (null counts as empty text)
 * @param onAction called on the player's thread for link, button and submit clicks
 * @param fallback called when the screen cannot be shown or rendered; null = just close
 */
public record HtmlScreen(String id, String html, String css, ScreenWidget.MapGrid grid, Map<String, Object> values,
                         BiConsumer<HtmlScreenHandle, HtmlAction> onAction, Consumer<Player> fallback) {
    public static final ScreenWidget.MapGrid DEFAULT_GRID = new ScreenWidget.MapGrid(6, 4);

    public HtmlScreen {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(html, "html");
        css = css == null ? "" : css;
        grid = grid == null ? DEFAULT_GRID : grid;
        Map<String, Object> copy = new java.util.LinkedHashMap<>();
        if (values != null) values.forEach((k, v) -> copy.put(k, v == null ? "" : v));
        values = java.util.Collections.unmodifiableMap(copy);
        onAction = onAction == null ? (handle, action) -> { } : onAction;
    }

    public static Builder builder(String id, String html) { return new Builder(id, html); }

    /** A builder whose document is the resource {@code path} of {@code plugin}'s jar. */
    public static Builder fromResource(String id, Plugin plugin, String path) { return new Builder(id, resource(plugin, path)); }

    public static final class Builder {
        private final String id;
        private String html;
        private String css = "";
        private ScreenWidget.MapGrid grid = DEFAULT_GRID;
        private final Map<String, Object> values = new LinkedHashMap<>();
        private BiConsumer<HtmlScreenHandle, HtmlAction> onAction;
        private Consumer<Player> fallback;

        private Builder(String id, String html) { this.id = id; this.html = html; }

        public Builder html(String document) { this.html = document; return this; }
        public Builder css(String extra) { this.css = extra == null ? "" : extra; return this; }
        public Builder cssResource(Plugin plugin, String path) { this.css = resource(plugin, path); return this; }
        public Builder grid(ScreenWidget.MapGrid size) { this.grid = size; return this; }
        public Builder value(String name, Object value) { values.put(name, value); return this; }
        public Builder values(Map<String, ?> all) { values.putAll(all); return this; }
        public Builder onAction(BiConsumer<HtmlScreenHandle, HtmlAction> handler) { this.onAction = handler; return this; }
        public Builder fallback(Consumer<Player> classic) { this.fallback = classic; return this; }
        public HtmlScreen build() { return new HtmlScreen(id, html, css, grid, values, onAction, fallback); }
    }

    private static String resource(Plugin plugin, String path) {
        try (InputStream in = plugin.getResource(path)) {
            if (in == null) throw new IllegalArgumentException(plugin.getName() + " has no resource " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalArgumentException(plugin.getName() + " resource " + path + " unreadable", e);
        }
    }
}
