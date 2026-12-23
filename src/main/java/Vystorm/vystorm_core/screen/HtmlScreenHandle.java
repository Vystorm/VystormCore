package Vystorm.vystorm_core.screen;

import org.bukkit.entity.Player;

import java.util.Map;

/** An open HTML screen of one player (since 0.90.0). Any thread; changes are rendered off the server thread. */
public interface HtmlScreenHandle {
    Player player();

    /** Replaces or adds placeholder values and renders the screen again (only changed map pixels are sent). */
    void update(Map<String, Object> values);

    /** Replaces the whole document (values and field contents stay) and renders again. */
    void setHtml(String html);

    void close();

    boolean isOpen();
}
