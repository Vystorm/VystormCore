package Vystorm.vystorm_core.model;

import Vystorm.vystorm_core.pack.internal.ContentAssets;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import org.bukkit.plugin.Plugin;

/**
 * Loaded models: parses and bakes {@code .bbmodel} files, writes their pack files and keeps the original bytes for
 * the ModelEngine/BetterModel bridges. Thread-safe.
 *
 * @since 0.75.0
 */
public final class ModelLibrary {
    /** One loaded model. */
    public record Entry(Plugin owner, BakedModel model, byte[] source) {}

    private final ContentAssets assets;
    private final Map<String, Entry> models = new ConcurrentHashMap<>();
    private BiConsumer<String, Throwable> log = (m, e) -> {};

    /** Pack files go only under the model's own namespace; there are no vanilla overrides on any server. */
    public ModelLibrary(ContentAssets assets) {
        this.assets = assets;
    }

    public void log(BiConsumer<String, Throwable> log) { this.log = log; }

    /**
     * Loads or replaces a model. The id's namespace must be the owner's name in lower case.
     *
     * @throws IllegalArgumentException for a foreign namespace or a file that is not a Blockbench model
     */
    public BakedModel load(Plugin owner, String id, Reader bbmodel) throws IOException {
        Objects.requireNonNull(owner, "owner");
        String text = read(bbmodel);
        BbModel parsed = BbModelParser.parse(id == null ? null : id.toLowerCase(Locale.ROOT), new StringReader(text));
        ContentAssets.checkNamespace(owner, parsed.namespace());
        BakedModel baked = ModelBaker.bake(parsed, parsed.namespace());
        assets.put(owner, parsed.namespace(), "model/" + parsed.name(), baked.packFiles());
        models.put(parsed.id(), new Entry(owner, baked, text.getBytes(StandardCharsets.UTF_8)));
        return baked;
    }

    /**
     * Loads every {@code *.bbmodel} in the folder as {@code <plugin name in lower case>:<file name>}. A broken file is
     * logged and skipped. Returns how many loaded.
     */
    public int loadFolder(Plugin owner, File folder) {
        File[] files = folder == null ? null : folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".bbmodel"));
        if (files == null) return 0;
        int loaded = 0;
        String ns = ContentAssets.namespaceOf(owner);
        for (File file : files) {
            String name = BbModelParser.safe(file.getName().substring(0, file.getName().length() - ".bbmodel".length()));
            try (Reader in = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                load(owner, ns + ":" + name, in);
                loaded++;
            } catch (IOException | RuntimeException broken) {
                log.accept("Model file " + file.getName() + " of " + owner.getName() + " could not be loaded: " + broken.getMessage(), broken);
            }
        }
        return loaded;
    }

    public Optional<Entry> get(String id) { return id == null ? Optional.empty() : Optional.ofNullable(models.get(id.toLowerCase(Locale.ROOT))); }

    public Set<String> ids() { return Set.copyOf(models.keySet()); }

    /** Removes the models of a plugin; returns their ids. */
    public Set<String> unregisterAll(Plugin owner) {
        Set<String> removed = new java.util.HashSet<>();
        models.entrySet().removeIf(e -> {
            if (e.getValue().owner() != owner) return false;
            removed.add(e.getKey());
            BbModel source = e.getValue().model().source();
            assets.remove(owner, source.namespace(), "model/" + source.name());
            return true;
        });
        return removed;
    }

    private static String read(Reader in) throws IOException {
        StringBuilder text = new StringBuilder();
        char[] buffer = new char[8192];
        for (int n; (n = in.read(buffer)) >= 0; ) text.append(buffer, 0, n);
        return text.toString();
    }
}
