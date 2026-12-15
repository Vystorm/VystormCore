package Vystorm.vystorm_core.assistant;

/**
 * An action as offered to the model: the tool name ({@code <plugin>__<id>}, at most 64 characters of
 * {@code [a-z0-9_-]}), the owning plugin and the action.
 *
 * @since 0.88.0
 */
public record AssistantTool(String name, String plugin, AssistantAction action) {}
