package Vystorm.vystorm_core.assistant;

import Vystorm.vystorm_core.assistant.internal.AssistantRuntime;
import java.util.Map;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

/**
 * What plugins know about the asker right now: {@code api.assistant().context()}. Thread-safe to register; released on
 * disable. {@link #collect} runs the providers on the calling thread.
 *
 * @since 0.88.0
 */
public interface AssistantContextInterface {
    AssistantContextInterface DEFAULT = new AssistantContextInterface() {};

    /** Adds a provider of {@code owner} (several per plugin are fine). */
    default void register(Plugin owner, AssistantContextProvider provider) { AssistantRuntime.shared().context(owner, provider); }

    /** Every provider's lines for {@code asker}, keyed by plugin name. Failing providers are left out and logged. */
    default Map<String, Map<String, String>> collect(CommandSender asker) { return AssistantRuntime.shared().context(asker); }
}
