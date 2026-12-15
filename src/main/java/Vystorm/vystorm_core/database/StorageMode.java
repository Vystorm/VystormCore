package Vystorm.vystorm_core.database;

import java.util.Locale;
import java.util.Set;

/**
 * What a plugin's {@code storage.type} means on this server, for {@code storage.type: auto} (the default for network
 * ready plugins). Resolve it with {@code api.database().storageMode(type)} after Core's database test finished.
 *
 * <ul>
 *   <li>{@code auto} (or empty): {@link #SHARED} when {@code database.shared} is on and reachable, {@link #LOCAL} when
 *       it is off, {@link #SHARED_UNAVAILABLE} when it is on but failed (do not fall back to files: that forks data).</li>
 *   <li>{@code mysql}, {@code mariadb}, {@code shared}, {@code network}: {@link #SHARED} or {@link #SHARED_UNAVAILABLE}
 *       (as before: never files).</li>
 *   <li>anything else ({@code yaml}, {@code json}, {@code file}, {@code flatfile}, {@code local} ...): {@link #LOCAL}.</li>
 * </ul>
 *
 * @since 0.88.0
 */
public enum StorageMode {
    /** Use your own local files. */
    LOCAL,
    /** Use the shared database (Core's pool). */
    SHARED,
    /** The shared database is wanted but not reachable: keep player data locked, do not write local files instead. */
    SHARED_UNAVAILABLE;

    private static final Set<String> SHARED_TYPES = Set.of("mysql", "mariadb", "shared", "network");

    /** Pure rule behind {@code api.database().storageMode(type)}; {@code status} is Core's pool status. */
    public static StorageMode resolve(String configured, SharedDatabase.Status status) {
        String type = configured == null ? "" : configured.trim().toLowerCase(Locale.ROOT);
        boolean reachable = status == SharedDatabase.Status.AVAILABLE;
        if (type.isEmpty() || type.equals("auto")) {
            if (status == null || status == SharedDatabase.Status.DISABLED) return LOCAL;
            return reachable ? SHARED : SHARED_UNAVAILABLE;
        }
        if (SHARED_TYPES.contains(type)) return reachable ? SHARED : SHARED_UNAVAILABLE;
        return LOCAL;
    }
}
