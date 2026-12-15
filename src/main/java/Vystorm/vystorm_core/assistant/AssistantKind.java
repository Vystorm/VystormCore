package Vystorm.vystorm_core.assistant;

/**
 * What an {@link AssistantAction} does. Core treats the kinds differently when the assistant calls an action.
 *
 * @since 0.88.0
 */
public enum AssistantKind {
    /** Only reads (lists, stats, where to find something). Runs at once. */
    READ,
    /** Changes something (joins an arena, sets a fee, edits a config value). Runs only after the asker clicked confirm. */
    CHANGE,
    /** A small help step for the asker himself (unstuck, resend the pack, open a ticket). Runs at once. */
    SUPPORT
}
