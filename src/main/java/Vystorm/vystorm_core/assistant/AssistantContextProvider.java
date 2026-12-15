package Vystorm.vystorm_core.assistant;

import java.util.Map;
import org.bukkit.command.CommandSender;

/**
 * What a plugin knows about the asker right now (the arena he is in, his party, his market listings), as short
 * name/value lines for the model. Only data about the asker himself or public server facts: never other players'
 * private data, addresses, id lists or config secrets. Called on the asker's thread (console: main thread); keep it
 * cheap. Return an empty map when there is nothing to say.
 *
 * @since 0.88.0
 */
@FunctionalInterface
public interface AssistantContextProvider {
    Map<String, String> describe(CommandSender asker);
}
