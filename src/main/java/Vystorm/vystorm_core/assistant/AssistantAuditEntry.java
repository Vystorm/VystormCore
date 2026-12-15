package Vystorm.vystorm_core.assistant;

import java.util.UUID;

/**
 * One line of the assistant audit log ({@code plugins/vystorm_core/assistant-audit/}): an action that ran or was refused.
 * Questions and answers are never stored here, only actions.
 *
 * @param id running number of this server start
 * @param time epoch milliseconds
 * @param asker name of the asker ("CONSOLE" for the console)
 * @param askerId player id, or null for the console
 * @param tool tool name ({@code plugin__action})
 * @param params the parameters as JSON (cut to 500 characters)
 * @param status DONE, FAILED, REFUSED, CANCELLED, UNDONE
 * @param result the result text (cut to 500 characters)
 * @param undoable whether the undo of this entry can still run
 * @since 0.88.0
 */
public record AssistantAuditEntry(long id, long time, String asker, UUID askerId, String tool, String params, String status,
                                  String result, boolean undoable) {}
