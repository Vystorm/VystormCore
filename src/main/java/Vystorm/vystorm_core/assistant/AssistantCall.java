package Vystorm.vystorm_core.assistant;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Optional;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * One call of an {@link AssistantAction}. Core has already checked the asker's permission (and the confirm click for
 * {@link AssistantKind#CHANGE}) before the executor sees it. The parameters come from the model: treat them as user
 * input and check every value again (ownership, ranges, names).
 *
 * @param asker who asked (a player or the console)
 * @param language the asker's language code ({@code en}, {@code de}, ...)
 * @param params the parameters, never null
 * @since 0.88.0
 */
public record AssistantCall(CommandSender asker, String language, JsonObject params) {
    public AssistantCall {
        params = params == null ? new JsonObject() : params;
        language = language == null || language.isBlank() ? "en" : language;
    }

    /** The asker as a player, empty for the console. */
    public Optional<Player> player() { return asker instanceof Player p ? Optional.of(p) : Optional.empty(); }

    /** A text parameter, or {@code fallback} when missing or not a plain value. Cut to 256 characters. */
    public String string(String name, String fallback) {
        JsonElement value = params.get(name);
        if (value == null || !value.isJsonPrimitive()) return fallback;
        String text = value.getAsString();
        return text.length() > 256 ? text.substring(0, 256) : text;
    }

    /** A whole-number parameter, or {@code fallback} when missing or not a number. */
    public long number(String name, long fallback) {
        JsonElement value = params.get(name);
        try { return value != null && value.isJsonPrimitive() ? value.getAsJsonPrimitive().getAsNumber().longValue() : fallback; }
        catch (RuntimeException notANumber) {
            try { return Long.parseLong(value.getAsString().trim()); } catch (RuntimeException alsoNot) { return fallback; }
        }
    }

    /** A yes/no parameter, or {@code fallback}. */
    public boolean flag(String name, boolean fallback) {
        JsonElement value = params.get(name);
        if (value == null || !value.isJsonPrimitive()) return fallback;
        return value.getAsJsonPrimitive().isBoolean() ? value.getAsBoolean() : "true".equalsIgnoreCase(value.getAsString().trim());
    }
}
