package Vystorm.vystorm_core.assistant;

import Vystorm.vystorm_core.assistant.internal.AssistantRuntime;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

/**
 * The assistant building block, reached through {@code api.assistant()} (capability
 * {@link Vystorm.vystorm_core.CoreApi.Capability#ASSISTANT}).
 * <p>
 * Plugins describe what the assistant may do and know: {@link #actions()} (steps it can run for the asker),
 * {@link #knowledge()} (short help texts) and {@link #context()} (what the plugin knows about the asker now). An
 * assistant plugin (Vystorm Assistant) talks to the language model and calls {@link #call} for each tool call of the
 * model. Core decides, not the model: it offers only the tools the asker has the permission for, checks the
 * permission again on every call, refuses calls on behalf of other players without the extra node, asks the asker to
 * confirm every {@link AssistantKind#CHANGE} action, runs actions through Core's task groups (the asker's thread, or
 * the main/global thread for the console) and writes every action to the {@link #audit()} log.
 * <p>
 * Without an assistant plugin installed nothing of this runs; registering costs nothing.
 *
 * @since 0.88.0
 */
public interface AssistantInterface {
    AssistantInterface DEFAULT = new AssistantInterface() {};

    default AssistantActionsInterface actions() { return AssistantActionsInterface.DEFAULT; }

    default AssistantKnowledgeInterface knowledge() { return AssistantKnowledgeInterface.DEFAULT; }

    default AssistantContextInterface context() { return AssistantContextInterface.DEFAULT; }

    default AssistantAuditInterface audit() { return AssistantAuditInterface.DEFAULT; }

    /**
     * Runs one tool call of the model for {@code asker}. The future completes with
     * <ul>
     *   <li>{@code REFUSED} when the tool is unknown, its plugin is off, or the asker lacks a permission;</li>
     *   <li>{@code NEEDS_CONFIRM} at once for a CHANGE action: Core shows the asker a confirm dialog and chat buttons;
     *       when he confirms, the action runs and {@code afterConfirm} gets its outcome (also {@code CANCELLED} on no or
     *       after two minutes);</li>
     *   <li>{@code DONE} or {@code FAILED} after the action ran.</li>
     * </ul>
     * Any thread. {@code caller} is the assistant plugin (for its task group).
     */
    default CompletableFuture<AssistantOutcome> call(Plugin caller, CommandSender asker, String toolName, JsonObject params,
                                                     Consumer<AssistantOutcome> afterConfirm) {
        return AssistantRuntime.shared().call(caller, asker, toolName, params, afterConfirm);
    }

    /** Confirms a waiting CHANGE action of {@code asker} (what the confirm button does). False when it is gone. */
    default boolean confirm(CommandSender asker, String pendingId) { return AssistantRuntime.shared().confirm(asker, pendingId); }

    /** Cancels a waiting CHANGE action of {@code asker}. False when it is gone. */
    default boolean cancel(CommandSender asker, String pendingId) { return AssistantRuntime.shared().cancel(asker, pendingId); }

    /** Ids of the actions that wait for {@code asker}'s confirm. */
    default List<String> pending(CommandSender asker) { return AssistantRuntime.shared().pending(asker); }

    /** Marks {@code plugin} as the installed assistant (shown in Core's menus). Released on disable. */
    default void provide(Plugin plugin) { AssistantRuntime.shared().provide(plugin); }

    /** The installed assistant plugin, if one is enabled. */
    default Optional<Plugin> provider() { return AssistantRuntime.shared().provider(); }
}
