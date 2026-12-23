package Vystorm.vystorm_core.screen.menus;

import Vystorm.vystorm_core.API;
import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

/**
 * One judge of chest menus: Core's general bridge ("other plugins") or one chest add-on. It has its settings, the
 * {@link ScreensBridge} registered in Core for its {@code owner} plugin (released with it), and shares the
 * {@link Memory} (learned storage menus and counters) of all judges. The general bridge judges every owner except
 * those {@code covered} by an add-on; an add-on judges only its target ({@code mine}).
 */
final class ChestMenus {
    private final Plugin owner;
    private final API core;
    private final MenuTexts lang;
    private final Supplier<Settings> settings;
    private final Predicate<String> mine;
    private final Predicate<String> covered;
    private final Memory memory;
    private final boolean general;
    private ScreensBridge bridge;

    ChestMenus(Plugin owner, API core, MenuTexts lang, Supplier<Settings> settings, Predicate<String> mine, Predicate<String> covered, Memory memory,
               boolean general) {
        this.general = general;
        this.owner = owner;
        this.core = core;
        this.lang = lang;
        this.settings = settings;
        this.mine = mine;
        this.covered = covered;
        this.memory = memory;
    }

    Plugin plugin() { return owner; }
    API core() { return core; }
    MenuTexts lang() { return lang; }
    Settings settings() { return settings.get(); }
    Set<String> learned() { return memory.learned(); }
    boolean mine(String owner) { return mine.test(owner); }
    boolean covered(String owner) { return covered.test(owner); }
    Logger log() { return owner.getLogger(); }
    /** Core's general bridge (asked after every other bridge), not an add-on's. */
    boolean general() { return general; }

    /** Puts the bridge into Core. */
    void install() { bridge = ScreensBridge.install(this); }

    /** Takes the bridge out of Core again. */
    void close() {
        if (bridge != null) {
            try { bridge.uninstall(); }
            catch (RuntimeException | LinkageError failure) { owner.getLogger().fine("Bridge not removed: " + failure); }
            bridge = null;
        }
    }

    void record(String owner, Decision decision) { memory.record(owner, decision); }
    void handedOver(String owner) { memory.handedOver(owner); }
    void learn(String key) { memory.learn(key, this.owner.getLogger()); }

    /**
     * Learned storage menus ({@code owner|holder|title}, file {@code plugins/vystorm_core/menu-bridge/learned.yml})
     * and the counters of {@code /vadmin menubridge}, shared by Core's bridge and every chest add-on.
     */
    static final class Memory {
        private final File file;
        private final Set<String> learned = Collections.synchronizedSet(new LinkedHashSet<>());
        private final Map<String, AtomicInteger> screens = new ConcurrentHashMap<>(), chests = new ConcurrentHashMap<>(),
                handOvers = new ConcurrentHashMap<>();

        Memory(File file) { this.file = file; }

        Set<String> learned() { return learned; }
        File file() { return file; }

        void record(String owner, Decision decision) {
            (decision.screen() ? screens : chests).computeIfAbsent(owner, k -> new AtomicInteger()).incrementAndGet();
        }

        void handedOver(String owner) { handOvers.computeIfAbsent(owner, k -> new AtomicInteger()).incrementAndGet(); }

        void learn(String key, Logger log) {
            if (!learned.add(key)) return;
            log.info("A menu (" + key + ") lets players move items: it opens as a chest from now on. /vadmin menubridge forget resets this.");
            save(log);
        }

        int forget(Logger log) {
            int count = learned.size();
            learned.clear();
            save(log);
            return count;
        }

        /** Adds learned menus (migration from VystormScreensBridge 1.0.0) and writes the file. */
        void add(Collection<String> keys, Logger log) {
            learned.addAll(keys);
            save(log);
        }

        int screens(String owner) { return count(screens, owner); }
        int chests(String owner) { return count(chests, owner); }
        int handOvers(String owner) { return count(handOvers, owner); }

        /** Owners shown as screens that {@code known} does not name, with their count. */
        Map<String, Integer> otherScreens(Predicate<String> known) {
            Map<String, Integer> others = new TreeMap<>();
            screens.forEach((owner, n) -> { if (!known.test(owner)) others.put(owner, n.get()); });
            return others;
        }

        private static int count(Map<String, AtomicInteger> map, String owner) {
            AtomicInteger n = map.get(owner);
            return n == null ? 0 : n.get();
        }

        void load() {
            learned.clear();
            learned.addAll(read(file));
        }

        /** The storage-menu keys of a learned.yml; empty when there is none. */
        static List<String> read(File file) {
            return file.isFile() ? YamlConfiguration.loadConfiguration(file).getStringList("storage-menus") : List.of();
        }

        void save(Logger log) {
            YamlConfiguration yaml = new YamlConfiguration();
            synchronized (learned) { yaml.set("storage-menus", List.copyOf(learned)); }
            try {
                File parent = file.getParentFile();
                if (parent != null) parent.mkdirs();
                yaml.save(file);
            } catch (IOException failure) { log.warning(file.getName() + " could not be written: " + failure.getMessage()); }
        }
    }
}
