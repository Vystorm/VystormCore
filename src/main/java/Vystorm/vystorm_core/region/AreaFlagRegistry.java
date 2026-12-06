package Vystorm.vystorm_core.region;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Core's {@link AreaFlags}. Reads are lock-free (the flag list and the resolvers are replaced as a whole); a resolver
 * that throws has no opinion for that ask and is logged once per registration.
 */
final class AreaFlagRegistry implements AreaFlags {
    private static final AreaFlagRegistry SHARED = new AreaFlagRegistry(RegionService.get(), null, null);
    /** Milliseconds between two deny notices for one player. */
    static final long TELL_GAP = 3000;

    private record Entry(Plugin owner, Resolver resolver, AtomicBoolean logged) {}

    private final RegionService regions;
    private final BiConsumer<String, Throwable> log;
    private final BiConsumer<Player, AreaFlag> teller;
    private final Map<String, AreaFlag> byKey = new ConcurrentHashMap<>();
    private volatile List<AreaFlag> ordered = List.of();
    private final List<Entry> resolvers = new CopyOnWriteArrayList<>();
    /** Names of the plugins with a resolver; replaced as a whole. */
    private volatile Set<String> resolverOwners = Set.of();
    private final Map<UUID, Long> told = new ConcurrentHashMap<>();
    private volatile long revision;

    /** @param log null on a server (Core's debug log); @param teller null on a server (Core's action bar text) */
    AreaFlagRegistry(RegionService regions, BiConsumer<String, Throwable> log, BiConsumer<Player, AreaFlag> teller) {
        this.regions = regions;
        this.log = log;
        this.teller = teller;
    }

    static AreaFlagRegistry shared() { return SHARED; }

    @Override public synchronized AreaFlag register(Plugin owner, String id, AreaFlag.Kind kind, String label, String description) {
        Objects.requireNonNull(owner, "owner");
        AreaFlag flag = new AreaFlag(this, owner.getName(), id, kind, label, description);
        List<AreaFlag> next = new ArrayList<>(ordered);
        int at = -1;
        for (int i = 0; i < next.size(); i++) if (next.get(i).key().equals(flag.key())) at = i;
        if (at >= 0) next.set(at, flag); else next.add(flag);
        // stable: plugins by name, inside a plugin the order of registration
        next.sort(Comparator.comparing(f -> f.plugin().toLowerCase(Locale.ROOT)));
        byKey.put(flag.key(), flag);
        ordered = List.copyOf(next);
        revision++;
        return flag;
    }

    @Override public List<AreaFlag> all() { return ordered; }

    @Override public List<AreaFlag> of(String plugin) {
        if (plugin == null) return List.of();
        return ordered.stream().filter(f -> f.plugin().equalsIgnoreCase(plugin)).toList();
    }

    @Override public Optional<AreaFlag> get(String key) { return key == null ? Optional.empty() : Optional.ofNullable(byKey.get(key)); }

    @Override public long revision() { return revision; }

    @Override public synchronized AutoCloseable resolver(Plugin owner, Resolver resolver) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(resolver, "resolver");
        Entry entry = new Entry(owner, resolver, new AtomicBoolean());
        resolvers.add(entry);
        owners();
        return () -> { synchronized (AreaFlagRegistry.this) { resolvers.remove(entry); owners(); } };
    }

    private void owners() {
        Set<String> names = new HashSet<>();
        for (Entry e : resolvers) names.add(e.owner().getName());
        resolverOwners = Set.copyOf(names);
    }

    /** The flags and the resolvers of a plugin that was disabled. */
    synchronized void unregisterOwner(Plugin owner) {
        if (owner == null) return;
        String name = owner.getName();
        if (resolvers.removeIf(e -> e.owner() == owner || e.owner().getName().equals(name))) owners();
        List<AreaFlag> next = new ArrayList<>(ordered);
        if (!next.removeIf(f -> f.plugin().equals(name))) return;
        byKey.values().removeIf(f -> f.plugin().equals(name));
        ordered = List.copyOf(next);
        revision++;
    }

    boolean allowed(AreaFlag flag, Player player, Location at) {
        return answer(flag, player, at).orElse(true);
    }

    /** Only an explicit answer: a deny of any resolver, else an allow of one, else the first region that sets it. */
    Optional<Boolean> explicit(AreaFlag flag, Location at) { return answer(flag, null, at); }

    private Optional<Boolean> answer(AreaFlag flag, Player player, Location at) {
        if (at == null || at.getWorld() == null) return Optional.empty();
        boolean allow = false;
        for (Entry e : resolvers) {
            Boolean answer;
            try {
                answer = e.resolver().allowed(flag, player, at);
            } catch (RuntimeException | LinkageError ex) {
                if (e.logged().compareAndSet(false, true)) log("Area flag resolver of " + e.owner().getName() + " failed for " + flag.key() + "; it has no say until it works again", ex);
                continue;
            }
            if (answer == null) continue;
            if (!answer) return Optional.of(false);
            allow = true;
        }
        if (allow) return Optional.of(true);
        Set<String> skip = resolverOwners;
        for (Region region : regions.at(at)) {
            if (skip.contains(region.owner())) continue;
            Boolean value = region.flags().get(flag.key());
            if (value != null) return Optional.of(value);
        }
        return Optional.empty();
    }

    void tell(Player player, AreaFlag flag) {
        long now = System.currentTimeMillis();
        Long last = told.get(player.getUniqueId());
        if (last != null && now - last < TELL_GAP) return;
        if (told.size() > 512) told.values().removeIf(t -> now - t >= TELL_GAP);
        told.put(player.getUniqueId(), now);
        if (teller != null) { teller.accept(player, flag); return; }
        var localization = Vystorm.vystorm_core.lang.Localization.get();
        localization.core().actionBar(player, "area-flags.denied", "feature", localization.resolve(player, flag.label()));
    }

    private void log(String message, Throwable error) {
        if (log != null) { log.accept(message, error); return; }
        Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages.high(message, error);
    }
}
