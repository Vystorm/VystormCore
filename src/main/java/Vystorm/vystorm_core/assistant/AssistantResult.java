package Vystorm.vystorm_core.assistant;

import com.google.gson.JsonObject;
import java.util.Objects;

/**
 * The answer of an {@link AssistantAction}: a short text (what the assistant tells the asker; plain text, already in the
 * asker's language or neutral), optional structured data for the model, and an optional undo that admins can run
 * later from the audit menu.
 *
 * @param ok whether the action did what was asked
 * @param text short result text, never null
 * @param data extra facts for the model, or null
 * @param undo puts the old state back (server thread), or null when the action cannot be undone
 * @since 0.88.0
 */
public record AssistantResult(boolean ok, String text, JsonObject data, Runnable undo) {
    public AssistantResult {
        text = Objects.requireNonNullElse(text, "");
    }

    public static AssistantResult ok(String text) { return new AssistantResult(true, text, null, null); }

    public static AssistantResult ok(String text, JsonObject data) { return new AssistantResult(true, text, data, null); }

    public static AssistantResult error(String text) { return new AssistantResult(false, text, null, null); }

    /** The same result with an undo step for the audit log. */
    public AssistantResult withUndo(Runnable undo) { return new AssistantResult(ok, text, data, undo); }
}
