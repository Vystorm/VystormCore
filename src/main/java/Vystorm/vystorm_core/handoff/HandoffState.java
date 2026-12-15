package Vystorm.vystorm_core.handoff;

/**
 * Where a player's hand-off data stands on this server. See {@link PlayerHandoff#state(java.util.UUID)}.
 *
 * @since 0.88.0
 */
public enum HandoffState {
    /** No shared database (or {@code player-handoff.enabled: false}): plugins use their local storage, as before. */
    OFF,
    /** The player is not online on this server and no load is running for him. */
    OFFLINE,
    /** Waiting for the previous server to release the player, or reading his data. */
    LOADING,
    /** Data loaded, this server owns the player: sections are saved on autosave, switch and quit. */
    READY,
    /** The proxy moves the player to another server; his data was saved and released. Nothing is saved any more. */
    HANDED_OFF,
    /** Another server still owns the player (or took him over); this server must not write his data. */
    LOCKED_ELSEWHERE,
    /** The shared database is configured but not reachable. Nothing is loaded or saved (fail closed); retried. */
    UNAVAILABLE,
    /**
     * Stored data could not be used here (written by a newer Minecraft or section schema, or unreadable), or the last
     * save failed and a recovery file was written. Nothing is saved for this player on this server.
     */
    RECOVERY;

    /** True when this server may write the player's sections. */
    public boolean writable() { return this == READY; }

    /** True when the load is finished one way or another ({@link PlayerHandoff#whenReady} completes). */
    public boolean settled() { return this != LOADING; }
}
