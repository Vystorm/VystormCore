package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.packet.PacketViewInterface;
import Vystorm.vystorm_core.packet.looks.*;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

/** Server-thread registration; published layer snapshots are immutable. */
public final class LookRuntime {
    private static volatile LookRuntime instance = new LookRuntime();
    public static LookRuntime get() { return instance; }
    public static void shutdown() { instance = new LookRuntime(); }
    private LookPool pool;
    private LooksLayer layer;
    private Vystorm.vystorm_core.packet.view.ViewLayer handle;
    private final BlockPicking picks = new BlockPicking();
    private volatile SpigotBlockPicking pickInput;
    private boolean paperPicking, packQueued;

    public void onPick(Plugin owner, java.util.function.BiFunction<org.bukkit.entity.Player,
            org.bukkit.block.Block, org.bukkit.inventory.ItemStack> picker) {
        thread();
        Objects.requireNonNull(picker);
        if (!owner.isEnabled()) return;
        if (Vystorm.vystorm_core.compat.ServerCompat.hasClass("io.papermc.paper.event.player.PlayerPickBlockEvent")) {
            if (!paperPicking) PaperBlockPicking.start(picks);
            paperPicking = true;
        } else if (pickInput == null) {
            if (!view().supported()) return;
            try {
                pickInput = new SpigotBlockPicking(main.getPlugin(), picks);
                publish(false);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                pickInput = null;
                throw new IllegalStateException("Cannot install pick-block input", failure);
            }
        }
        picks.add(owner, picker);
    }

    public boolean inbound(Vystorm.vystorm_core.packet.internal.view.ViewerSlot viewer, Object msg, io.netty.channel.ChannelHandlerContext ctx)
            throws ReflectiveOperationException {
        var input = pickInput;
        return input != null && input.read(viewer, msg, ctx);
    }
    private void publish(boolean modelsChanged) {
        boolean needed = !active.isEmpty() || pickInput != null;
        if (!needed && layer == null) return;
        Map<String, BlockLook> looks = new HashMap<>();
        int[] fallback = java.util.stream.IntStream.range(0, view().wireStates().size()).toArray();
        Map<String, LooksLayer.Resolved> resolved = new HashMap<>();
        for (var claim : active.values()) {
            var look = claim.look();
            looks.put(look.key(), look);
            if (claim.shaped() != null) {
                for (int[] ids : claim.shaped().carrier().states().values()) fallback[ids[0]] = ids[1];
                resolved.put(look.key(), new LooksLayer.Resolved(-1, claim.shaped().map()));
            } else if (claim.model() != null) {
                fallback[look.wireId()] = pool.fallback(look);
                resolved.put(look.key(), new LooksLayer.Resolved(claim.noPack(), null));
            } else resolved.put(look.key(), new LooksLayer.Resolved(look.wireId(), null));
        }
        List<LookSource> providers;
        synchronized (sources) { providers = List.copyOf(sources.values()); }
        if (!active.isEmpty()) watchPacks();
        if (layer == null) {
            layer = new LooksLayer(looks, fallback, providers, () -> {
                boolean hadModels = active.values().stream().anyMatch(c -> c.model() != null);
                pickInput = null;
                active.clear();
                publish(hadModels);
            });
            layer.update(looks, fallback, providers, resolved, packCheck);
        } else layer.update(looks, fallback, providers, resolved, packCheck);
        if (needed && handle == null) {
            var spec = Vystorm.vystorm_core.packet.view.LayerSpec.builder(LooksLayer.ID).content().shared().build();
            handle = view().register(main.getPlugin(), spec, layer);
        }
        if (!needed) {
            if (handle != null) handle.close();
            layer = null;
            handle = null;
        }
        if (modelsChanged && !packQueued) {
            var core = main.getPlugin();
            Vystorm.vystorm_core.schedule.TaskGroup.of(core, "looks").now(() -> {
                packQueued = false;
                Map<String,String> models = new HashMap<>();
                List<LookPack.Shaped> shaped = new ArrayList<>();
                for (var claim : active.values()) {
                    if (claim.shaped() != null) shaped.add(claim.shaped().pack());
                    else if (claim.model() != null) models.put(claim.look().blockState(), claim.model());
                }
                Map<String, byte[]> files = new TreeMap<>(LookPack.files(pool.states(), models));
                files.putAll(LookPack.shapedFiles(shaped));
                Vystorm.vystorm_core.pack.ResourcePacks.register(core, MODULE, List.of(LookPack.NAMESPACE), files, 0);
            });
            packQueued = true;
        }
    }
    record Shaped(LookShape shape, Material real, LookPool.Carrier carrier, Map<Integer, String> realProps, ShapeMap map,
            LookPack.Shaped pack) {}
    /** {@code noPack}: wire id for viewers without the pack (-1 = real block); {@code shaped}: non-null for shaped looks. */
    record Claim(Plugin owner, BlockLook look, String model, int noPack, Shaped shaped) {
        Claim(Plugin owner, BlockLook look, String model) { this(owner, look, model, -1, null); }
    }
    static final String MODULE = "core-block-looks";
    /** Viewers (player ids) whose client has the look models; read on Netty threads. */
    private final Set<UUID> packed = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.function.Predicate<UUID> packCheck = id -> !Vystorm.vystorm_core.pack.ResourcePacks.sendsPack() || packed.contains(id);
    private org.bukkit.event.Listener packListener;
    // Folia (0.88.0): claims come from plugin enables, reads from player threads and netty
    private final Map<String, Claim> active = new java.util.concurrent.ConcurrentSkipListMap<>();
    private final Map<Plugin, LookSource> sources = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
    private static PacketViewInterface view() { return main.getApi().packages().packetView(); }
    private LookPool pool() {
        if (!view().supported()) return null;
        if (pool == null) {
            Plugin core = main.getPlugin();
            pool = new LookPool(LookCatalog.build(view()), LookCatalog.shapes(view()), view().wireStates(),
                    new LookStore(core.getDataFolder().toPath().resolve("block-looks.yml")), core.getLogger()::warning);
        }
        return pool;
    }

    private static void thread() {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("Block looks registration requires the server thread");
    }
    private static String key(Plugin owner, String key) {
        String ns = owner.getName().toLowerCase(Locale.ROOT);
        String full = key.contains(":") ? key : ns + ":" + key;
        if (!full.startsWith(ns + ":") || !full.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
            throw new IllegalArgumentException("Invalid block look key for " + ns + ": " + key);
        return full;
    }
    public BlockLook fixed(Plugin owner, String key, org.bukkit.block.data.BlockData shown) {
        thread();
        if (!owner.isEnabled() || !view().supported()) return null;
        String full = key(owner, key);
        var previous = active.get(full);
        if (previous != null && previous.model() != null)
            throw new IllegalStateException("Key already has a reserved look: " + full);
        var look = new BlockLook(full, null, view().wireId(shown), shown.getAsString());
        var next = new Claim(owner, look, null);
        if (!next.equals(previous)) {
            active.put(full, next);
            try { publish(false); }
            catch (RuntimeException | LinkageError failure) {
                if (previous == null) active.remove(full);
                else active.put(full, previous);
                throw failure;
            }
        }
        return look;
    }
    public Optional<BlockLook> claim(Plugin owner, String key, LookFamily family, String model) {
        thread();
        if (!owner.isEnabled()) return Optional.empty();
        String full = key(owner, key);
        if (!model.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("Invalid model id " + model);
        if (active.containsKey(full) && (active.get(full).model() == null || active.get(full).shaped() != null)) return Optional.empty();
        if (pool() == null) return Optional.empty();
        var result = pool.claim(full, Objects.requireNonNull(family));
        result.ifPresent(look -> {
            Claim old = active.get(full);
            Claim claim = new Claim(owner, look, model, old != null ? old.noPack() : -1, null);
            Claim previous = active.put(full, claim);
            try {
                if (!claim.equals(previous)) publish(true);
            } catch (RuntimeException | LinkageError failure) {
                if (previous == null) active.remove(full);
                else active.put(full, previous);
                throw failure;
            }
        });
        return result;
    }
    public Optional<ShapedLook> claimShaped(Plugin owner, String key, LookShape shape, Material real, String side, String top, String bottom) {
        thread();
        Objects.requireNonNull(shape);
        Objects.requireNonNull(real);
        if (!owner.isEnabled()) return Optional.empty();
        String full = key(owner, key);
        for (String texture : new String[] {side, top, bottom})
            if (texture == null || !texture.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) throw new IllegalArgumentException("Invalid texture id " + texture);
        if (!real.isBlock()) throw new IllegalArgumentException(real + " is not a block");
        var previous = active.get(full);
        if (previous != null && previous.shaped() == null) throw new IllegalStateException("Key already has another look: " + full);
        if (pool() == null) return Optional.empty();
        Map<Integer, String> props = new HashMap<>();
        for (var data : LookCatalog.states(real)) props.put(view().wireId(data), LookCatalog.properties(data.getAsString()));
        var carrier = pool.claimShaped(full, shape);
        if (carrier.isEmpty()) return Optional.empty();
        var c = carrier.get();
        for (String p : props.values())
            if (!c.states().containsKey(p)) throw new IllegalArgumentException(real + " is not a " + shape.id() + " block (state " + p + ")");
        Map<String, Integer> noPack = previous == null ? null : previous.shaped().map().noPack() == null ? null : fallbackWires(previous.shaped().realProps(), previous.shaped().map());
        var look = new BlockLook(full, null, c.defaultWire(), c.type());
        var shaped = new Shaped(shape, real, c, Map.copyOf(props), ShapeMap.of(props, c.states(), noPack),
                new LookPack.Shaped(c.type(), shape, LookPack.modelFolder(full), side, top, bottom));
        Claim claim = new Claim(owner, look, "shaped", -1, shaped);
        active.put(full, claim);
        try {
            if (!claim.equals(previous)) publish(true);
        } catch (RuntimeException | LinkageError failure) {
            if (previous == null) active.remove(full);
            else active.put(full, previous);
            throw failure;
        }
        return Optional.of(new ShapedLook(look, shape, real, c.type()));
    }

    private static Map<String, Integer> fallbackWires(Map<Integer, String> realProps, ShapeMap map) {
        Map<String, Integer> out = new HashMap<>();
        for (int i = 0; i < map.reals().length; i++) out.put(realProps.get(map.reals()[i]), map.noPack()[i]);
        return out;
    }

    public void fallback(Plugin owner, String key, org.bukkit.block.data.BlockData shown) {
        thread();
        String full = key(owner, key);
        Claim claim = active.get(full);
        if (claim == null || claim.owner() != owner) throw new IllegalStateException("No claimed look " + full);
        Claim next;
        if (claim.shaped() != null) {
            var s = claim.shaped();
            Map<String, Integer> wires = null;
            if (shown != null) {
                wires = new HashMap<>();
                String type = shown.getMaterial().getKey().toString();
                for (String props : s.realProps().values())
                    wires.put(props, view().wireId(org.bukkit.Bukkit.createBlockData(props.isEmpty() ? type : type + "[" + props + "]")));
            }
            next = new Claim(owner, claim.look(), claim.model(), -1,
                    new Shaped(s.shape(), s.real(), s.carrier(), s.realProps(), s.map().withFallback(s.realProps(), wires), s.pack()));
        } else if (claim.model() == null) return; // exact vanilla looks are the same for everyone
        else next = new Claim(owner, claim.look(), claim.model(), shown == null ? -1 : view().wireId(shown), null);
        active.put(full, next);
        publish(false);
    }

    /** Whether this player's client has the look models (server thread). */
    public boolean shows(org.bukkit.entity.Player viewer) {
        return !Vystorm.vystorm_core.pack.ResourcePacks.sendsPack() || packed.contains(viewer.getUniqueId());
    }

    private static boolean hasModels(org.bukkit.entity.Player p) {
        return Vystorm.vystorm_core.pack.ResourcePacks.hasRequiredAssets(p, Vystorm.vystorm_core.pack.AssetRequirement.of(MODULE));
    }

    /** Follows the players' pack states; a viewer whose state flips gets his held chunks again. */
    private void watchPacks() {
        if (packListener != null) return;
        Plugin core = main.getPlugin();
        if (core == null || !core.isEnabled()) return;
        packListener = new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler public void state(Vystorm.vystorm_core.pack.PackStateChangeEvent e) { refresh(e.player()); }
            @org.bukkit.event.EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent e) { packed.remove(e.getPlayer().getUniqueId()); }
        };
        Bukkit.getPluginManager().registerEvents(packListener, core);
        for (var p : Bukkit.getOnlinePlayers()) if (hasModels(p)) packed.add(p.getUniqueId());
    }

    void refresh(org.bukkit.entity.Player p) {
        boolean now = p.isOnline() && hasModels(p);
        boolean changed = now ? packed.add(p.getUniqueId()) : packed.remove(p.getUniqueId());
        if (!changed || handle == null || !Vystorm.vystorm_core.pack.ResourcePacks.sendsPack()) return;
        if (active.values().stream().noneMatch(c -> c.model() != null)) return;
        try { view().resend(p, view().heldChunks(p)); }
        catch (RuntimeException failure) { main.getPlugin().getLogger().warning("Block looks: cannot resend chunks to " + p.getName() + ": " + failure); }
    }

    public int free(LookShape shape) { thread(); return pool() == null ? 0 : pool.free(shape); }

    public void release(Plugin owner, String key) {
        thread();
        Claim removed = active.remove(key(owner, key));
        if (removed != null) publish(removed.model() != null);
    }
    public Optional<BlockLook> look(String key) {
        thread();
        return Optional.ofNullable(active.get(key)).map(Claim::look);
    }
    public int free(LookFamily family) { thread(); return pool() == null ? 0 : pool.free(family); }
    public void source(Plugin owner, LookSource source) {
        thread();
        if (owner.isEnabled()) {
            sources.put(owner, Objects.requireNonNull(source));
            publish(false);
        }
    }
    public void admin(org.bukkit.command.CommandSender sender) {
        var lang = Vystorm.vystorm_core.lang.Localization.get().core();
        if (pool() == null) {
            lang.send(sender, "looks.unsupported");
            return;
        }
        for (LookFamily family : LookFamily.values()) {
            int free = pool.free(family);
            long capacity = pool.states().stream().filter(s -> s.family() == family && s.wire() != s.fallback()
                    && !LookCatalog.shapeCarrier(LookPool.type(s.text()).replace("minecraft:", ""))).count();
            lang.send(sender, "looks.family", "family", family.name(), "used", capacity - free, "free", free);
        }
        for (LookShape shape : LookShape.values()) {
            int free = pool.free(shape);
            lang.send(sender, "looks.family", "family", shape.name(), "used", pool.capacity(shape) - free, "free", free);
        }
        Map<String,Integer> counts = new TreeMap<>();
        active.values().forEach(c -> counts.merge(c.owner().getName(), 1, Integer::sum));
        counts.forEach((plugin, count) -> lang.send(sender, "looks.owner", "plugin", plugin, "claims", count));
        view().stats().layers().stream().filter(layer -> LooksLayer.ID.equals(layer.id())).findFirst()
                .ifPresentOrElse(layer -> lang.send(sender, "looks.layer", "chunks", layer.chunks(), "cells", layer.cells(),
                        "errors", layer.errors()), () -> lang.send(sender, "looks.idle"));
    }

    public void releaseOwner(Plugin owner) {
        picks.remove(owner);
        boolean lastPicker = picks.empty() && pickInput != null;
        if (lastPicker) pickInput = null;
        boolean models = active.values().stream().anyMatch(c -> c.owner() == owner && c.model() != null);
        boolean changed = active.values().removeIf(c -> c.owner() == owner);
        if (sources.remove(owner) != null || changed || lastPicker) publish(models);
    }
}
