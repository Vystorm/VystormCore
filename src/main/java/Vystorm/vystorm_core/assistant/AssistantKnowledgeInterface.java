package Vystorm.vystorm_core.assistant;

import Vystorm.vystorm_core.assistant.internal.AssistantRuntime;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

/**
 * Short help texts per plugin for the assistant: {@code api.assistant().knowledge()}. Keep each text short (a README
 * section, the commands a player can use, the settings that matter); the assistant cuts long texts. Texts must not
 * contain secrets. Thread-safe; released on disable.
 *
 * @since 0.88.0
 */
public interface AssistantKnowledgeInterface {
    AssistantKnowledgeInterface DEFAULT = new AssistantKnowledgeInterface() {};

    /** A text that is the same for everybody. {@code topic}: short key such as {@code basics} or {@code commands}. */
    default void register(Plugin owner, String topic, Supplier<String> text) { AssistantRuntime.shared().knowledge(owner, topic, asker -> text.get()); }

    /** A text written for the asker (his language, the commands he may use). */
    default void register(Plugin owner, String topic, Function<CommandSender, String> text) { AssistantRuntime.shared().knowledge(owner, topic, text); }

    /** All texts for {@code asker}: key {@code <plugin>/<topic>}. Failing suppliers are left out and logged. */
    default Map<String, String> collect(CommandSender asker) { return AssistantRuntime.shared().knowledge(asker); }
}
