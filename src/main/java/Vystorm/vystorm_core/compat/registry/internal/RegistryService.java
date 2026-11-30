package Vystorm.vystorm_core.compat.registry.internal;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The registry lists of this server (0.74.0): read once per kind on first use (server thread), kept until
 * {@link #refresh()} (a datapack reload can change data-driven registries). Core-internal.
 */
public final class RegistryService {
    private static volatile RegistryService current;

    private final RegistryReader reader;
    private final VanillaLanguage language;
    private final Map<RegistryKind, List<RegistryEntry>> lists = new EnumMap<>(RegistryKind.class);
    private final Map<RegistryKind, Map<String, RegistryEntry>> byId = new EnumMap<>(RegistryKind.class);

    public RegistryService(RegistryReader reader, VanillaLanguage language) {
        this.reader = reader;
        this.language = language;
    }

    /** The server's lists (created on first use). */
    public static RegistryService get() {
        RegistryService s = current;
        if (s == null) {
            synchronized (RegistryService.class) {
                if (current == null) current = new RegistryService(RegistryReader.server(), VanillaLanguage.server());
                s = current;
            }
        }
        return s;
    }

    /** Only tests and Core: replaces the server's lists (null = read again on next use). */
    public static void use(RegistryService service) { current = service; }

    public synchronized List<RegistryEntry> list(RegistryKind kind) {
        List<RegistryEntry> cached = lists.get(kind);
        if (cached != null) return cached;
        List<RegistryCatalog.Raw> raws = reader.read(kind);
        Set<String> items = new HashSet<>();
        if (kind == RegistryKind.ENTITY_TYPE) for (RegistryEntry e : list(RegistryKind.ITEM)) items.add(e.id());
        List<RegistryEntry> out = new ArrayList<>(raws.size());
        for (RegistryCatalog.Raw raw : raws) out.add(RegistryCatalog.entry(kind, raw, language, items::contains));
        out.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        List<RegistryEntry> done = List.copyOf(out);
        Map<String, RegistryEntry> ids = new HashMap<>();
        for (RegistryEntry e : done) { ids.put(e.id(), e); ids.putIfAbsent(e.shortId(), e); }
        lists.put(kind, done);
        byId.put(kind, ids);
        return done;
    }

    public synchronized Optional<RegistryEntry> get(RegistryKind kind, String id) {
        if (id == null) return Optional.empty();
        list(kind);
        return Optional.ofNullable(byId.get(kind).get(id.toLowerCase(Locale.ROOT)));
    }

    public List<RegistryEntry> search(RegistryKind kind, String query, int limit) { return RegistryCatalog.search(list(kind), query, limit); }

    /** How many entries have a translation key the server knows (the rest show a name made from the id). */
    public int translated(RegistryKind kind) { return (int) list(kind).stream().filter(RegistryEntry::translatable).count(); }

    public synchronized void refresh() { lists.clear(); byId.clear(); }
}
