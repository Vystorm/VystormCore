package Vystorm.vystorm_core.assistant;

/**
 * What became of one tool call.
 *
 * @param status what happened
 * @param text text for the model (and the asker): the result, or why it was refused
 * @param result the action's result when it ran, else null
 * @param pending the confirm id when {@link Status#NEEDS_CONFIRM}, else null
 * @since 0.88.0
 */
public record AssistantOutcome(Status status, String text, AssistantResult result, String pending) {
    public enum Status {
        /** The action ran and reported success. */
        DONE,
        /** The action ran and reported a failure, or threw. */
        FAILED,
        /** Not allowed or unknown: the asker lacks the permission, the tool does not exist, the plugin is off. */
        REFUSED,
        /** A CHANGE action waits for the asker's confirm click. */
        NEEDS_CONFIRM,
        /** The asker said no, or the confirm ran out. */
        CANCELLED
    }

    public static AssistantOutcome refused(String text) { return new AssistantOutcome(Status.REFUSED, text, null, null); }

    public boolean ran() { return status == Status.DONE || status == Status.FAILED; }
}
