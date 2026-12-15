package Vystorm.vystorm_core.handoff;

import org.bukkit.plugin.Plugin;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;

/**
 * Player data that follows the player from server to server (capability {@code player-handoff}, since 0.88.0).
 * Get it with {@code CoreApi.handoff()} or {@code api.database().handoff()}; it is never null.
 *
 * <p>Active when Core's shared database ({@code database.shared}) is on and reachable, unless
 * {@code player-handoff.enabled: false}. One server at a time owns a player: a lock row with a fencing epoch in the
 * shared database decides, by database time. A joining player waits until the previous server released him; his
 * sections are loaded before the join handlers run, saved on autosave, server switch and quit, and a server that lost
 * the lock can never overwrite newer data. Without a shared database everything is local: {@link #active()} is
 * false, load handlers run with {@link LoadSource#LOCAL} and nothing is written.
 *
 * <p>When the database is configured but down, nothing is loaded or written for a player (fail closed): his state is
 * {@link HandoffState#UNAVAILABLE} and Core retries. Never fall back to local files in that case.
 *
 * @since 0.88.0
 */
public interface PlayerHandoff {
    /** True when this server hands player data over through the shared database. */
    boolean active();

    /** This server's id in the lock table (the proxy's name for it when known). */
    String serverId();

    /**
     * Registers a section (once, in {@code onEnable}). Players already online get their load call at once.
     *
     * @param plugin owner (its name in lower case is the owner column)
     * @param key    section key, {@code [a-z0-9_.-]{1,64}}, unique per plugin
     * @param schema schema number of the values you write now (>= 1); rows with a higher number are never read
     * @param codec  turns values into bytes and back, migrating older schemas
     * @throws IllegalArgumentException for a bad key or schema, or when the key is already registered by this plugin
     */
    <T> HandoffSection<T> register(Plugin plugin, String key, int schema, SectionCodec<T> codec);

    /** Where the player's data stands on this server. */
    HandoffState state(UUID player);

    /**
     * Completes once the player's load is settled ({@link HandoffState#settled()}), with the state at that moment;
     * at once for players that are not loading. Never completes exceptionally. Callbacks may run on any thread.
     */
    CompletableFuture<HandoffState> whenReady(UUID player);

    /**
     * Reads the stored value of a section without taking the player (any thread, never writes). Empty when there is
     * no row, hand-off is off, or the row cannot be read (newer schema or Minecraft version, broken data).
     */
    <T> CompletableFuture<Optional<T>> offlineRead(UUID player, HandoffSection<T> section);

    /**
     * Changes a section of a player who is not online anywhere: Core takes the player's lock for a moment like a
     * server would, reads, applies {@code edit} (on a database thread; return {@code null} to write nothing) and
     * writes with fencing. While the player is online, the edit is not written and {@link EditResult#ONLINE} is
     * returned: change his live data instead, or try again later.
     */
    <T> CompletableFuture<EditResult> offlineEdit(UUID player, HandoffSection<T> section, UnaryOperator<T> edit);

    /**
     * Saves every section of {@code plugin} for all players this server owns, now, and waits up to 10 seconds.
     * Call it first in {@code onDisable}, before you clear your data: Core cannot ask a disabled plugin for snapshots,
     * and Paper disables plugins before it kicks the players on a stop. Returns the number of players written.
     */
    int saveNow(Plugin plugin);
}
