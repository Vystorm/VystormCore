package Vystorm.vystorm_core.offer.internal;

import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import Vystorm.vystorm_core.offer.Contract;
import Vystorm.vystorm_core.offer.GatherEvent;
import Vystorm.vystorm_core.offer.LinkInfo;
import Vystorm.vystorm_core.offer.OfferHandle;
import Vystorm.vystorm_core.offer.OfferInfo;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;

/**
 * Core's registry behind {@code api.offers()}. Thread-safe (copy-on-write lists; lookups never lock).
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class OfferRegistry {
    private static final OfferRegistry SHARED = new OfferRegistry();
    private static final Comparator<Entry> ORDER = Comparator.comparingInt((Entry entry) -> -entry.priority).thenComparingLong(entry -> entry.sequence);

    private final CopyOnWriteArrayList<Entry> entries = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Link> links = new CopyOnWriteArrayList<>();
    private final Map<String, Class<?>> types = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    /** Fires Bukkit events; replaced in tests. */
    volatile Consumer<Event> events = event -> org.bukkit.Bukkit.getPluginManager().callEvent(event);
    /** Whether the current thread is the server thread; replaced in tests. */
    volatile BooleanSupplier serverThread = org.bukkit.Bukkit::isPrimaryThread;

    public static OfferRegistry shared() { return SHARED; }

    /** A fresh registry for tests. */
    public static OfferRegistry detached(Consumer<Event> events) {
        OfferRegistry registry = new OfferRegistry();
        registry.events = events;
        registry.serverThread = () -> true;
        return registry;
    }

    private final class Entry implements OfferHandle {
        final Plugin owner;
        final Contract<?> contract;
        final Object provider;
        final Object wrapped;
        final int priority;
        final BooleanSupplier available;
        final long sequence;
        final AtomicBoolean active = new AtomicBoolean(true);

        Entry(Plugin owner, Contract<?> contract, Object provider, int priority, BooleanSupplier available) {
            this.owner = owner;
            this.contract = contract;
            this.provider = provider;
            this.priority = priority;
            this.available = available;
            this.sequence = OfferRegistry.this.sequence.incrementAndGet();
            this.wrapped = wrap(this);
        }

        boolean usable() {
            if (!active.get() || !owner.isEnabled()) return false;
            if (available == null) return true;
            try { return available.getAsBoolean(); }
            catch (RuntimeException | LinkageError failure) {
                ProviderFailures.report("Offers " + contract.id(), owner.getName(), "available", failure);
                return false;
            }
        }

        @Override public void withdraw() { if (active.getAndSet(false)) entries.remove(this); }

        @Override public boolean active() { return active.get() && owner.isEnabled(); }
    }

    private record Link(Plugin consumer, Contract<?> contract, String description, BooleanSupplier switchedOn) {}

    public <T> OfferHandle offer(Plugin owner, Contract<T> contract, T provider, int priority, BooleanSupplier available) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(contract, "contract");
        Objects.requireNonNull(provider, "provider");
        if (!contract.type().isInstance(provider))
            throw new IllegalArgumentException(provider.getClass().getName() + " does not implement " + contract.type().getName());
        checkType(contract);
        Entry entry = new Entry(owner, contract, provider, priority, available);
        // A reload offers again: the same plugin, contract and provider class replace the old offer.
        for (Entry old : entries)
            if (old.owner == owner && old.contract.equals(contract) && old.provider.getClass() == provider.getClass()) old.withdraw();
        entries.add(entry);
        return entry;
    }

    private void checkType(Contract<?> contract) {
        Class<?> known = types.putIfAbsent(contract.id(), contract.type());
        if (known != null && known != contract.type())
            throw new IllegalArgumentException("Contract " + contract.id() + " is already used with " + known.getName()
                    + " (from another class loader or plugin), not " + contract.type().getName());
    }

    public void withdraw(Plugin owner, Contract<?> contract) {
        for (Entry entry : entries) if (entry.owner == owner && entry.contract.equals(contract)) entry.withdraw();
    }

    public void release(Plugin owner) {
        if (owner == null) return;
        for (Entry entry : entries) if (entry.owner == owner) entry.withdraw();
        links.removeIf(link -> link.consumer == owner);
        // A plugin's own contract types go with it, so its next class loader may register them again.
        types.keySet().removeIf(id -> entries.stream().noneMatch(entry -> entry.contract.id().equals(id))
                && links.stream().noneMatch(link -> link.contract.id().equals(id)));
    }

    @SuppressWarnings("unchecked")
    public <T> List<T> all(Contract<T> contract) {
        if (contract == null) return List.of();
        List<Entry> found = new ArrayList<>();
        for (Entry entry : entries) if (entry.contract.equals(contract) && entry.contract.version() >= contract.version() && entry.usable()) found.add(entry);
        if (found.isEmpty()) return List.of();
        found.sort(ORDER);
        List<T> result = new ArrayList<>(found.size());
        for (Entry entry : found) {
            if (!contract.type().isInstance(entry.wrapped)) continue;
            result.add((T) entry.wrapped);
        }
        return List.copyOf(result);
    }

    public <T> Optional<T> first(Contract<T> contract) {
        List<T> all = all(contract);
        return all.isEmpty() ? Optional.empty() : Optional.of(all.getFirst());
    }

    public boolean has(Contract<?> contract) {
        if (contract == null) return false;
        for (Entry entry : entries) if (entry.contract.equals(contract) && entry.contract.version() >= contract.version() && entry.usable()) return true;
        return false;
    }

    public List<OfferInfo> offers() {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing((Entry entry) -> entry.contract.id()).thenComparing(ORDER));
        List<OfferInfo> result = new ArrayList<>();
        for (Entry entry : sorted)
            result.add(new OfferInfo(entry.contract.id(), entry.owner.getName(), entry.priority, entry.contract.version(), entry.usable()));
        return List.copyOf(result);
    }

    public void uses(Plugin consumer, Contract<?> contract, String description, BooleanSupplier switchedOn) {
        Objects.requireNonNull(consumer, "consumer");
        Objects.requireNonNull(contract, "contract");
        checkType(contract);
        links.removeIf(link -> link.consumer == consumer && link.contract.equals(contract));
        links.add(new Link(consumer, contract, description == null ? "" : description, switchedOn));
    }

    public List<LinkInfo> links() {
        List<LinkInfo> result = new ArrayList<>();
        for (Link link : links) {
            boolean on = true;
            if (link.switchedOn != null) {
                try { on = link.switchedOn.getAsBoolean(); }
                catch (RuntimeException | LinkageError failure) {
                    ProviderFailures.report("Offers " + link.contract.id(), link.consumer.getName(), "switch", failure);
                    on = false;
                }
            }
            List<String> providers = new ArrayList<>();
            for (Entry entry : entries)
                if (entry.contract.equals(link.contract) && entry.usable() && !providers.contains(entry.owner.getName())) providers.add(entry.owner.getName());
            result.add(new LinkInfo(link.consumer.getName(), link.contract.id(), link.description, on, providers));
        }
        result.sort(Comparator.comparing(LinkInfo::consumer).thenComparing(LinkInfo::contract));
        return List.copyOf(result);
    }

    public GatherEvent gathered(Plugin source, Player player, GatherEvent.Kind kind, Material material, int amount, List<Location> blocks) {
        if (player == null || kind == null || material == null || !player.isOnline()) return null;
        if (amount < 1 && (blocks == null || blocks.isEmpty())) return null;
        if (!serverThread.getAsBoolean()) throw new IllegalStateException("GatherEvent must be fired on the server thread");
        GatherEvent event = new GatherEvent(player, kind, material, amount, blocks, source == null ? "" : source.getName());
        events.accept(event);
        return event;
    }

    /** Every offer is handed out behind this proxy: failures are contained, a disabled owner answers neutrally. */
    private Object wrap(Entry entry) {
        Contract<?> contract = entry.contract;
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return objectMethod(entry, proxy, method, args);
            if (!entry.active.get() || !entry.owner.isEnabled()) return call(contract.neutral(), method, args);
            try {
                return method.invoke(entry.provider, args);
            } catch (InvocationTargetException thrown) {
                Throwable cause = thrown.getCause();
                if (cause instanceof RuntimeException || cause instanceof LinkageError) {
                    ProviderFailures.report("Offers " + contract.id(), entry.owner.getName(), method.getName(), cause);
                    return call(contract.neutral(), method, args);
                }
                throw cause;
            } catch (IllegalAccessException denied) {
                ProviderFailures.report("Offers " + contract.id(), entry.owner.getName(), method.getName(), denied);
                return call(contract.neutral(), method, args);
            }
        };
        return Proxy.newProxyInstance(contract.type().getClassLoader(), new Class<?>[] {contract.type()}, handler);
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException thrown) { throw thrown.getCause(); }
    }

    private static Object objectMethod(Entry entry, Object proxy, Method method, Object[] args) {
        return switch (method.getName()) {
            case "equals" -> args != null && args.length == 1 && proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> "Offer " + entry.contract.id() + " of " + entry.owner.getName();
        };
    }

    /** Test helper: forget everything. */
    public void clear() {
        for (Entry entry : entries) entry.active.set(false);
        entries.clear();
        links.clear();
        types.clear();
    }
}
