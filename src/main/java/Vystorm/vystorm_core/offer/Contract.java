package Vystorm.vystorm_core.offer;

import java.util.Locale;
import java.util.Objects;

/**
 * A named, typed contract that plugins offer to each other through {@code api.offers()}: an id
 * ({@code namespace:name}), the Java interface providers implement, a neutral implementation that answers when no
 * provider is there or a provider fails, and a version.
 *
 * <p>Contracts that more than one plugin uses are defined in Core (see {@link RegionMembers#CONTRACT},
 * {@link WorkPlaces#CONTRACT}), so neither side compiles against the other. Methods are only ever added to a contract
 * interface with a default body; a provider that implements a newer version raises {@link #version()}.
 *
 * <p>Two contracts are equal when their ids are equal. Immutable and thread-safe.
 *
 * @param <T> the interface providers implement
 * @since 0.88.2
 */
public final class Contract<T> {
    private final String id;
    private final Class<T> type;
    private final T neutral;
    private final int version;

    private Contract(String id, Class<T> type, T neutral, int version) {
        this.id = id;
        this.type = type;
        this.neutral = neutral;
        this.version = version;
    }

    /** Version 1 of a contract. */
    public static <T> Contract<T> of(String id, Class<T> type, T neutral) { return of(id, type, neutral, 1); }

    /**
     * @param id {@code namespace:name}, lower case letters, digits, {@code -} and {@code _}
     * @param type an interface
     * @param neutral the answer when nobody offers the contract (never null)
     * @param version at least 1
     */
    public static <T> Contract<T> of(String id, Class<T> type, T neutral, int version) {
        Objects.requireNonNull(id, "id");
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9_-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("Contract id must be namespace:name: " + id);
        Objects.requireNonNull(type, "type");
        if (!type.isInterface()) throw new IllegalArgumentException("Contract type must be an interface: " + type.getName());
        Objects.requireNonNull(neutral, "neutral");
        if (!type.isInstance(neutral)) throw new IllegalArgumentException("Neutral answer does not implement " + type.getName());
        if (version < 1) throw new IllegalArgumentException("Contract version must be at least 1");
        return new Contract<>(normalized, type, neutral, version);
    }

    public String id() { return id; }

    public Class<T> type() { return type; }

    /** The answer when no provider is there; also used for a single call when a provider fails. */
    public T neutral() { return neutral; }

    public int version() { return version; }

    @Override public boolean equals(Object other) { return other instanceof Contract<?> contract && contract.id.equals(id); }

    @Override public int hashCode() { return id.hashCode(); }

    @Override public String toString() { return id + " v" + version; }
}
