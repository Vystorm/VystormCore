package Vystorm.vystorm_core.assistant;

import Vystorm.vystorm_core.assistant.internal.AssistantRuntime;
import java.util.List;
import java.util.Optional;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

/**
 * The actions plugins offer to the assistant: {@code api.assistant().actions()}. Registering costs nothing; without an
 * assistant plugin nothing is ever called. All methods are thread-safe. Registrations are released when the plugin is
 * disabled.
 *
 * @since 0.88.0
 */
public interface AssistantActionsInterface {
    AssistantActionsInterface DEFAULT = new AssistantActionsInterface() {};

    /** Adds (or replaces, same id) an action of {@code owner}. Returns the tool name the model sees. */
    default String register(Plugin owner, AssistantAction action) { return AssistantRuntime.shared().register(owner, action); }

    /** Removes one action of {@code owner}. */
    default void unregister(Plugin owner, String id) { AssistantRuntime.shared().unregister(owner, id); }

    /** Removes every action, knowledge text and context provider of {@code owner} (automatic on disable). */
    default void unregisterAll(Plugin owner) { AssistantRuntime.shared().release(owner); }

    /** The tools {@code asker} may use right now: only actions of enabled plugins whose permission he has. */
    default List<AssistantTool> toolsFor(CommandSender asker) { return AssistantRuntime.shared().toolsFor(asker); }

    /** Every registered tool (for admin lists). */
    default List<AssistantTool> all() { return AssistantRuntime.shared().all(); }

    /** The tool of that name. */
    default Optional<AssistantTool> find(String toolName) { return AssistantRuntime.shared().find(toolName); }
}
