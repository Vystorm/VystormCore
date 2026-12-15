package Vystorm.vystorm_core.assistant;

import Vystorm.vystorm_core.assistant.internal.AssistantRuntime;
import java.util.List;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The audit log of assistant actions: {@code api.assistant().audit()}. Every action that ran, was refused or cancelled
 * is written to {@code plugins/vystorm_core/assistant-audit/audit-<date>.jsonl} (one file per day, 30 days kept).
 * Admins with {@link #PERMISSION} see it in a menu and can undo entries whose action left an undo step.
 *
 * @since 0.88.0
 */
public interface AssistantAuditInterface {
    AssistantAuditInterface DEFAULT = new AssistantAuditInterface() {};

    /** Node for the audit menu and undo (default op). */
    String PERMISSION = "vystorm_core.assistant.audit";

    /** The newest entries of this server start, newest first. */
    default List<AssistantAuditEntry> recent(int limit) { return AssistantRuntime.shared().audit().recent(limit); }

    /** Runs the undo of entry {@code id}. Returns null when done, else the problem (plain English). Server thread. */
    default String undo(CommandSender admin, long id) { return AssistantRuntime.shared().undo(admin, id); }

    /** Opens the audit menu (screen, client panel or dialog). Server thread. */
    default void open(Player admin) { AssistantRuntime.shared().openAudit(admin); }
}
