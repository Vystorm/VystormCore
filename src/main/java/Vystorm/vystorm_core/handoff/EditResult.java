package Vystorm.vystorm_core.handoff;

/**
 * Outcome of {@link PlayerHandoff#offlineEdit}.
 *
 * @since 0.88.0
 */
public enum EditResult {
    /** The edit was written. */
    SAVED,
    /** The player is online (here or on another server) or another edit holds him; nothing was written. Try later. */
    ONLINE,
    /** Hand-off is off on this server (no shared database): edit your local storage instead. */
    NOT_ACTIVE,
    /** The stored row was written by a newer section schema or Minecraft version, or could not be read; untouched. */
    REFUSED,
    /** A database error; nothing was written. */
    FAILED
}
