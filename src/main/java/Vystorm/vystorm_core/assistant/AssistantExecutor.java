package Vystorm.vystorm_core.assistant;

/**
 * Runs an {@link AssistantAction} on the thread its {@link AssistantAction.Runs} names. Exceptions are caught by Core,
 * logged through {@code ProviderFailures} and answered as a failed result.
 *
 * @since 0.88.0
 */
@FunctionalInterface
public interface AssistantExecutor {
    AssistantResult run(AssistantCall call);
}
