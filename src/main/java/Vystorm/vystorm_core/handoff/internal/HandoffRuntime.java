package Vystorm.vystorm_core.handoff.internal;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;
import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.database.SharedDatabase;
import Vystorm.vystorm_core.handoff.EditResult;
import Vystorm.vystorm_core.handoff.HandoffSection;
import Vystorm.vystorm_core.handoff.HandoffState;
import Vystorm.vystorm_core.handoff.LoadSource;
import Vystorm.vystorm_core.handoff.PlayerHandoff;
import Vystorm.vystorm_core.handoff.SectionCodec;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.network.core.SwitchSignal;
import Vystorm.vystorm_core.network.paper.PaperNetwork;
import Vystorm.vystorm_core.schedule.TaskGroup;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * The player hand-off on a Paper/Spigot/Folia server: sessions per player, the login wait, loading before the join
 * handlers, saves on autosave, switch signal, quit and stop, lease renewal and the freeze while a player is not ready.
 * One instance for the whole server ({@link #service()}); inactive (state {@link HandoffState#OFF}) until
 * {@link #start(Plugin)} found a reachable shared database.
 *
 * <p>Threads: database work runs on virtual threads of this runtime; section handlers on the player's thread.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class HandoffRuntime implements PlayerHandoff, Listener {
    enum Mode { OFF, STARTING, ACTIVE, UNAVAILABLE }

    static final Pattern KEY = Pattern.compile("[a-z0-9_.-]{1,64}");
    private static final long PRELOAD_TICKS = 300;   // 15 s
    private static final long RECLAIM_TICKS = 100;   // 5 s after a switch signal the player should be gone
    private static final long RECLAIM_WAIT_MILLIS = 20_000;
    private static final long UNJOINED_TICKS = 1200; // a login that never joined releases after 60 s
    private static final long STOP_BUDGET_MILLIS = 10_000;
    private static final long FINAL_RETRY_MILLIS = 300_000; // a failed final save is retried for 5 minutes
    private static final HandoffRuntime INSTANCE = new HandoffRuntime();

    /** Player data hand-off of this server (never null). */
    public static PlayerHandoff service() { return INSTANCE; }

    public static HandoffRuntime get() { return INSTANCE; }

    private final List<SectionImpl<?>> sections = new CopyOnWriteArrayList<>();
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Void>> finalSaves = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Session>> preloads = new ConcurrentHashMap<>();
    private final AtomicLong lastWarning = new AtomicLong();
    private volatile Plugin plugin;
    private volatile TaskGroup tasks;
    private volatile HandoffSettings settings = HandoffSettings.defaults();
    private volatile Mode mode = Mode.OFF;
    private volatile CompletableFuture<Void> settled = CompletableFuture.completedFuture(null);
    private volatile HandoffEngine engine;
    private volatile String serverId = "";
    private volatile RecoveryFiles recovery;
    private volatile ExecutorService io;
    private volatile int dataVersion;
    private volatile String writer = "";
    private volatile boolean stagesRegistered;

    private HandoffRuntime() {}

    // ---------------------------------------------------------------- lifecycle

    /** Called from Core's onEnable after the shared database was started and the network is up. */
    public synchronized void start(Plugin core) {
        stop();
        plugin = core;
        tasks = TaskGroup.of(core, "handoff");
        settings = HandoffSettings.from(core.getConfig().getConfigurationSection("player-handoff"));
        recovery = new RecoveryFiles(core.getDataFolder().toPath().resolve("handoff").resolve("recovery"));
        dataVersion = readDataVersion();
        writer = trim("core " + Vystorm.vystorm_core.CoreApi.VERSION.split("-", 2)[0] + " / " + safeBukkitVersion(), 96);
        Path dataFolder = core.getDataFolder().toPath();
        Path serverRoot = dataFolder.toAbsolutePath().getParent() == null ? dataFolder : dataFolder.toAbsolutePath().getParent().getParent();
        serverId = HandoffSettings.resolveServerId(settings.serverId(), PaperNetwork.network().serverName(), dataFolder,
                serverRoot == null ? dataFolder : serverRoot);
        io = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("vystorm-handoff-", 0).factory());
        core.getServer().getPluginManager().registerEvents(this, core);
        registerFreeze(core);
        PaperNetwork.running().ifPresent(network -> network.subscribeCore(SwitchSignal.CHANNEL, this::onSwitch));
        if (!settings.enabled()) {
            mode = Mode.OFF;
            core.getLogger().info("Player hand-off is switched off (player-handoff.enabled: false).");
            return;
        }
        if (SharedDatabase.status() == SharedDatabase.Status.DISABLED) { mode = Mode.OFF; return; }
        mode = Mode.STARTING;
        CompletableFuture<Void> done = new CompletableFuture<>();
        settled = done;
        SharedDatabase.whenReady().whenCompleteAsync((db, failure) -> {
            try { activate(db == null ? Optional.empty() : db); }
            finally { done.complete(null); }
        }, io);
        long renewTicks = Math.max(20, settings.renewMillis() / 50);
        tasks.asyncTimer(renewTicks, renewTicks, this::renewLeases);
        long autosaveTicks = Math.max(200, settings.autosaveMillis() / 50);
        tasks.timer(autosaveTicks, autosaveTicks, this::autosave);
        tasks.asyncTimer(100, 100, this::retryUnavailable);
        tasks.asyncTimer(10, 10, this::answerWanted);
        tasks.timer(40, 40, this::remindFrozen);
    }

    private void activate(Optional<DataSource> db) {
        Plugin core = plugin;
        if (core == null) return;
        if (db.isEmpty()) {
            mode = SharedDatabase.status() == SharedDatabase.Status.DISABLED ? Mode.OFF : Mode.UNAVAILABLE;
            if (mode == Mode.UNAVAILABLE)
                core.getLogger().warning("Player hand-off: the shared database is configured but not reachable. Network player data stays locked (nothing is loaded or saved) until it works.");
            return;
        }
        try {
            JdbcHandoffStore store = new JdbcHandoffStore(db.get(), JdbcHandoffStore.Dialect.MYSQL,
                    SharedDatabase.tableName(JdbcHandoffStore.OWNER, "player_lock"), SharedDatabase.tableName(JdbcHandoffStore.OWNER, "player_data"));
            store.migrate();
            int freed = store.releaseAll(serverId);
            engine = new HandoffEngine(store, serverId, System::currentTimeMillis, Thread::sleep);
            mode = Mode.ACTIVE;
            core.getLogger().info("Player hand-off active as server '" + serverId + "'"
                    + (freed > 0 ? " (" + freed + " locks of an earlier run released)" : "") + ".");
        } catch (SQLException | RuntimeException failure) {
            mode = Mode.UNAVAILABLE;
            core.getLogger().warning("Player hand-off: tables could not be prepared (" + failure.getMessage() + "). Network player data stays locked.");
        }
    }

    /** Core's onDisable: saves and releases every player this server still owns, then stops. */
    public synchronized void stop() {
        Plugin core = plugin;
        if (core == null) return;
        TaskGroup group = tasks;
        if (group != null) group.close();
        HandlerList.unregisterAll(this);
        HandoffEngine e = engine;
        if (mode == Mode.ACTIVE && e != null) {
            long deadline = System.currentTimeMillis() + STOP_BUDGET_MILLIS;
            for (Player player : List.copyOf(core.getServer().getOnlinePlayers())) {
                Session s = sessions.get(player.getUniqueId());
                if (s == null || !s.locked || System.currentTimeMillis() > deadline) continue;
                List<HandoffStore.SectionWrite> writes = s.state == HandoffState.READY ? snapshot(player, s, sec -> true) : List.of();
                try {
                    if (e.store().save(s.id, serverId, s.epoch, writes, true, settings.leaseMillis()) == HandoffStore.SaveOutcome.FENCED)
                        writeRecovery(s, writes, "lock lost before the server stopped");
                } catch (SQLException failure) {
                    writeRecovery(s, writes, "server stop: " + failure.getMessage());
                }
            }
            awaitAll(deadline);
            try { e.store().releaseAll(serverId); } catch (SQLException ignored) { }
        }
        ExecutorService pool = io;
        if (pool != null) {
            pool.shutdown();
            try { pool.awaitTermination(2, TimeUnit.SECONDS); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
        for (Session s : sessions.values()) s.ready.complete(HandoffState.OFFLINE);
        sessions.clear();
        preloads.clear();
        finalSaves.clear();
        engine = null;
        mode = Mode.OFF;
        stagesRegistered = false; // CoreLifecycle drops Core's stage handlers when Core is disabled
        plugin = null;
        tasks = null;
        io = null;
    }

    private void awaitAll(long deadline) {
        for (CompletableFuture<Void> save : List.copyOf(finalSaves.values())) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) return;
            try { save.get(left, TimeUnit.MILLISECONDS); } catch (Exception ignored) { }
        }
    }

    /** CoreLifecycle: a disabled plugin's sections are dropped (never saved afterwards: its data may be gone). */
    public static void release(Plugin owner) {
        INSTANCE.sections.removeIf(section -> section.plugin.equals(owner));
    }

    // ---------------------------------------------------------------- PlayerHandoff

    @Override public boolean active() { return mode == Mode.ACTIVE; }

    @Override public String serverId() { return serverId; }

    @Override
    public <T> HandoffSection<T> register(Plugin owner, String key, int schema, SectionCodec<T> codec) {
        if (owner == null || codec == null) throw new IllegalArgumentException("plugin and codec are required");
        if (key == null || !KEY.matcher(key).matches()) throw new IllegalArgumentException("Section key must match [a-z0-9_.-]{1,64}: " + key);
        if (schema < 1) throw new IllegalArgumentException("schema must be >= 1");
        String ownerName = trim(owner.getName().toLowerCase(Locale.ROOT), 64);
        for (SectionImpl<?> existing : sections)
            if (existing.owner.equals(ownerName) && existing.key.equals(key))
                throw new IllegalArgumentException("Section '" + key + "' is already registered by " + owner.getName());
        SectionImpl<T> section = new SectionImpl<>(owner, ownerName, key, schema, codec);
        sections.add(section);
        TaskGroup group = tasks;
        if (group != null) {
            // Next tick, so the plugin can set its handlers first.
            for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) group.entity(player, () -> loadLate(player, section));
        }
        return section;
    }

    @Override public HandoffState state(UUID player) {
        Session s = player == null ? null : sessions.get(player);
        if (s != null) return s.state;
        return mode == Mode.OFF ? HandoffState.OFF : HandoffState.OFFLINE;
    }

    @Override public CompletableFuture<HandoffState> whenReady(UUID player) {
        Session s = player == null ? null : sessions.get(player);
        if (s == null) return CompletableFuture.completedFuture(state(player));
        return s.ready.copy();
    }

    @Override public <T> CompletableFuture<Optional<T>> offlineRead(UUID player, HandoffSection<T> section) {
        SectionImpl<T> sec = own(section);
        HandoffEngine e = engine;
        ExecutorService pool = io;
        if (mode != Mode.ACTIVE || e == null || pool == null) return CompletableFuture.completedFuture(Optional.empty());
        return CompletableFuture.supplyAsync(() -> {
            try {
                Optional<HandoffStore.StoredRow> row = e.store().row(player, sec.owner, sec.key);
                if (row.isEmpty() || RowCheck.of(row.get(), sec.schema, dataVersion) != RowCheck.OK) return Optional.<T>empty();
                return Optional.ofNullable(sec.codec.decode(row.get().payload(), row.get().schema()));
            } catch (SQLException | RuntimeException failure) {
                DebugMessages.mid("[Handoff] offline read of " + sec.id() + " for " + player + " failed: " + failure);
                return Optional.<T>empty();
            }
        }, pool);
    }

    @Override public <T> CompletableFuture<EditResult> offlineEdit(UUID player, HandoffSection<T> section, UnaryOperator<T> edit) {
        SectionImpl<T> sec = own(section);
        HandoffEngine e = engine;
        ExecutorService pool = io;
        if (mode != Mode.ACTIVE || e == null || pool == null) return CompletableFuture.completedFuture(EditResult.NOT_ACTIVE);
        if (sessions.containsKey(player) || preloads.containsKey(player)) return CompletableFuture.completedFuture(EditResult.ONLINE);
        return CompletableFuture.supplyAsync(() -> {
            HandoffEngine.Acquired lock = null;
            try {
                HandoffEngine.Acquire got = e.acquire(player, settings.leaseMillis(), 0, false);
                if (!(got instanceof HandoffEngine.Acquired acquired)) return EditResult.ONLINE;
                lock = acquired;
                Optional<HandoffStore.StoredRow> row = e.store().row(player, sec.owner, sec.key);
                T value = null;
                if (row.isPresent()) {
                    if (RowCheck.of(row.get(), sec.schema, dataVersion) != RowCheck.OK) return EditResult.REFUSED;
                    try { value = sec.codec.decode(row.get().payload(), row.get().schema()); }
                    catch (RuntimeException unreadable) { return EditResult.REFUSED; }
                }
                T changed = edit.apply(value);
                List<HandoffStore.SectionWrite> writes = changed == null ? List.of() : List.of(sec.write(sec.codec.encode(changed)));
                HandoffStore.SaveOutcome outcome = e.store().save(player, serverId, acquired.epoch(), writes, true, settings.leaseMillis());
                lock = null;
                return outcome == HandoffStore.SaveOutcome.SAVED ? EditResult.SAVED : EditResult.ONLINE;
            } catch (SQLException | RuntimeException failure) {
                DebugMessages.mid("[Handoff] offline edit of " + sec.id() + " for " + player + " failed: " + failure);
                return EditResult.FAILED;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return EditResult.FAILED;
            } finally {
                if (lock != null) {
                    try { e.store().release(player, serverId, lock.epoch()); } catch (SQLException ignored) { }
                }
            }
        }, pool);
    }

    @Override public int saveNow(Plugin owner) {
        HandoffEngine e = engine;
        Plugin core = plugin;
        if (mode != Mode.ACTIVE || e == null || core == null || owner == null) return 0;
        long deadline = System.currentTimeMillis() + STOP_BUDGET_MILLIS;
        int written = 0;
        for (Player player : List.copyOf(core.getServer().getOnlinePlayers())) {
            if (System.currentTimeMillis() > deadline) break;
            Session s = sessions.get(player.getUniqueId());
            if (s == null || s.state != HandoffState.READY) continue;
            List<HandoffStore.SectionWrite> writes = snapshot(player, s, sec -> sec.plugin.equals(owner));
            if (writes.isEmpty()) continue;
            try {
                if (e.store().save(s.id, serverId, s.epoch, writes, false, settings.leaseMillis()) == HandoffStore.SaveOutcome.SAVED) written++;
                else lost(s, player);
            } catch (SQLException failure) {
                writeRecovery(s, writes, owner.getName() + " stopped: " + failure.getMessage());
            }
        }
        return written;
    }

    @SuppressWarnings("unchecked")
    private <T> SectionImpl<T> own(HandoffSection<T> section) {
        if (!(section instanceof SectionImpl<?> impl) || !sections.contains(impl))
            throw new IllegalArgumentException("Section not registered with Core's hand-off");
        return (SectionImpl<T>) impl;
    }

    // ---------------------------------------------------------------- login, join, quit

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED || plugin == null || mode == Mode.OFF) return;
        UUID id = event.getUniqueId();
        Player old = Bukkit.getPlayer(id);
        TaskGroup group = tasks;
        if (old != null && group != null) {
            // Same player again on this server: the old connection saves on its quit first.
            group.runFor(old, () -> kick(old, "handoff.kick-relogin"));
            waitUntilGone(id, 5_000);
        }
        awaitFinalSave(id, settings.waitMillis() + 5_000);
        Session s = loginSession(id, settings.waitMillis(), player -> open(player, settings.waitMillis()));
        if (s.state == HandoffState.LOCKED_ELSEWHERE) {
            finishLogin(id, s);
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, consoleText("handoff.kick-locked", "server", s.heldBy));
            return;
        }
        Session previous = sessions.put(id, s);
        finishLogin(id, s);
        if (previous != null && previous != s && previous.locked) releaseAsync(previous);
        Session login = s;
        if (group != null) group.asyncLater(UNJOINED_TICKS, () -> {
            if (!login.joined && sessions.remove(id, login)) {
                login.ready.complete(HandoffState.OFFLINE);
                if (login.locked) releaseAsync(login);
            }
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        if (plugin == null) return;
        Player player = event.getPlayer();
        Session s = sessions.computeIfAbsent(player.getUniqueId(),
                id -> new Session(id, mode == Mode.OFF ? HandoffState.OFF : HandoffState.UNAVAILABLE));
        s.joined = true;
        apply(player, s);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        Session s = sessions.remove(player.getUniqueId());
        if (s == null) return;
        if (s.state == HandoffState.READY && s.locked) {
            finalSave(s, snapshot(player, s, sec -> true), "quit");
        } else if (s.locked && s.state != HandoffState.HANDED_OFF) {
            releaseAsync(s);
        }
        s.ready.complete(HandoffState.OFFLINE);
    }

    /**
     * The login's session: the switch preload's if one runs, else opened here. Login and preload share one entry in
     * {@code preloads}, so a player's lock is taken once per arrival: two acquisitions under the same server id would
     * take it from each other ({@code TAKE_OWN}, epoch + 1) and the older session would be kicked at its next renewal.
     * The entry stays until {@link #finishLogin}, which the caller runs after putting the session into {@code sessions}.
     */
    Session loginSession(UUID id, long waitMillis, Function<UUID, Session> opener) {
        CompletableFuture<Session> mine = new CompletableFuture<>();
        for (int round = 0; ; round++) {
            CompletableFuture<Session> running = preloads.putIfAbsent(id, mine);
            if (running == null) break;
            Session pre;
            try { pre = running.get(waitMillis + 5_000, TimeUnit.MILLISECONDS); } catch (Exception failed) { pre = null; }
            if (pre != null && pre.claim()) return pre;
            // The preload failed, hangs or was already released by its timer: take the lock ourselves.
            preloads.remove(id, running);
            if (round >= 3) return claimed(opener.apply(id));
        }
        Session s;
        try {
            s = claimed(opener.apply(id));
        } catch (RuntimeException failure) {
            preloads.remove(id, mine);
            mine.complete(null);
            throw failure;
        }
        mine.complete(s);
        return s;
    }

    private static Session claimed(Session s) { s.claim(); return s; }

    /** Drops the login's entry in {@code preloads} once its session is in {@code sessions} (or refused). */
    void finishLogin(UUID id, Session s) {
        CompletableFuture<Session> entry = preloads.get(id);
        if (entry != null && entry.isDone() && entry.getNow(null) == s) preloads.remove(id, entry);
    }

    /** Takes the player's lock and reads his rows (blocking; never on a tick thread). */
    Session open(UUID id, long waitMillis) {
        Session s = new Session(id, HandoffState.LOADING);
        Mode m = awaitMode(waitMillis);
        if (m == Mode.OFF) { s.state = HandoffState.OFF; return s; }
        if (m != Mode.ACTIVE) { s.state = HandoffState.UNAVAILABLE; return s; }
        if (settings.minWriterDataVersion() > 0 && dataVersion > 0 && dataVersion < settings.minWriterDataVersion()) {
            s.state = HandoffState.RECOVERY;
            s.reason = "server-too-old";
            return s;
        }
        acquireInto(s, waitMillis, settings.takeOverAfterWait(), true);
        return s;
    }

    private void acquireInto(Session s, long waitMillis, boolean force, boolean askOwner) {
        HandoffEngine e = engine;
        if (e == null) { s.state = HandoffState.UNAVAILABLE; return; }
        try {
            HandoffEngine.Acquire got = e.acquire(s.id, settings.leaseMillis(), waitMillis, force, askOwner);
            if (got instanceof HandoffEngine.Held held) {
                s.state = HandoffState.LOCKED_ELSEWHERE;
                s.heldBy = held.server();
                return;
            }
            HandoffEngine.Acquired acquired = (HandoffEngine.Acquired) got;
            s.epoch = acquired.epoch();
            s.locked = true;
            s.previous = acquired.previous().orElse("");
            s.source = acquired.tookOver() ? LoadSource.TAKEN_OVER : LoadSource.STORED;
            if (acquired.tookOver()) warn("Took over " + s.id + " from server '" + s.previous + "' (" + acquired.how()
                    + "); changes there since its last save are lost.");
            Map<String, HandoffStore.StoredRow> rows = new HashMap<>();
            for (HandoffStore.StoredRow row : e.store().rows(s.id)) rows.put(row.id(), row);
            s.rows = rows;
            s.state = HandoffState.LOADING;
        } catch (SQLException | RuntimeException failure) {
            warn("Loading " + s.id + " failed, the player's network data stays locked: " + failure.getMessage());
            if (s.locked) releaseAsync(s);
            s.locked = false;
            s.state = HandoffState.UNAVAILABLE;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (s.locked) releaseAsync(s);
            s.locked = false;
            s.state = HandoffState.UNAVAILABLE;
        }
    }

    private Mode awaitMode(long waitMillis) {
        if (mode == Mode.STARTING) {
            try { settled.get(waitMillis, TimeUnit.MILLISECONDS); } catch (Exception stillStarting) { }
        }
        return mode;
    }

    /** On the player's thread: hands the loaded rows to the sections, or settles a failed state. */
    void apply(Player player, Session s) {
        if (s.state == HandoffState.OFF) {
            for (SectionImpl<?> sec : sections) sec.callLoad(player, null, LoadSource.LOCAL);
            s.settle(HandoffState.OFF);
            return;
        }
        if (!s.locked || s.state != HandoffState.LOADING) {
            s.settle(s.state == HandoffState.LOADING ? HandoffState.UNAVAILABLE : s.state);
            return;
        }
        // Check and decode every section first: either all load or none (fail closed).
        Map<SectionImpl<?>, Object> values = new HashMap<>();
        for (SectionImpl<?> sec : sections) {
            HandoffStore.StoredRow row = s.rows.get(sec.id());
            if (row == null) continue;
            RowCheck check = RowCheck.of(row, sec.schema, dataVersion);
            if (check != RowCheck.OK) {
                hold(player, s, sec.id() + ": " + check + " (row schema " + row.schema() + ", data version " + row.dataVersion() + ", written by " + row.writer() + ")");
                return;
            }
            try { values.put(sec, sec.codec.decode(row.payload(), row.schema())); }
            catch (RuntimeException unreadable) {
                hold(player, s, sec.id() + ": unreadable (" + unreadable + ")");
                return;
            }
        }
        for (SectionImpl<?> sec : sections) {
            boolean stored = s.rows.containsKey(sec.id());
            if (!sec.callLoadRaw(player, stored ? values.get(sec) : null, stored ? s.source : LoadSource.FIRST_JOIN)) s.skip.add(sec.id());
        }
        s.settle(HandoffState.READY);
    }

    private void hold(Player player, Session s, String reason) {
        s.reason = reason;
        s.settle(HandoffState.RECOVERY);
        warn("Holding " + player.getName() + " in recovery, his stored data is not used or overwritten here: " + reason);
    }

    private void loadLate(Player player, SectionImpl<?> sec) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null || !player.isOnline()) return;
        if (s.state == HandoffState.OFF) { sec.callLoad(player, null, LoadSource.LOCAL); return; }
        if (s.state != HandoffState.READY) return;
        HandoffStore.StoredRow row = s.rows.get(sec.id());
        if (row == null) { if (!sec.callLoadRaw(player, null, LoadSource.FIRST_JOIN)) s.skip.add(sec.id()); return; }
        if (RowCheck.of(row, sec.schema, dataVersion) != RowCheck.OK) { s.skip.add(sec.id()); warn("Section " + sec.id() + " of " + player.getName() + " not loaded: newer data"); return; }
        try {
            if (!sec.callLoadRaw(player, sec.codec.decode(row.payload(), row.schema()), s.source)) s.skip.add(sec.id());
        } catch (RuntimeException unreadable) {
            s.skip.add(sec.id());
            warn("Section " + sec.id() + " of " + player.getName() + " unreadable: " + unreadable);
        }
    }

    // ---------------------------------------------------------------- saves

    private List<HandoffStore.SectionWrite> snapshot(Player player, Session s, Predicate<SectionImpl<?>> which) {
        List<HandoffStore.SectionWrite> writes = new ArrayList<>();
        for (SectionImpl<?> sec : sections) {
            if (!which.test(sec) || s.skip.contains(sec.id())) continue;
            sec.snapshot(player).ifPresent(bytes -> writes.add(sec.write(bytes)));
        }
        return writes;
    }

    private void finalSave(Session s, List<HandoffStore.SectionWrite> writes, String why) {
        HandoffEngine e = engine;
        ExecutorService pool = io;
        s.locked = false;
        if (e == null || pool == null) { writeRecovery(s, writes, why + ": hand-off stopped"); return; }
        CompletableFuture<Void> done = new CompletableFuture<>();
        finalSaves.put(s.id, done);
        try {
            pool.execute(() -> {
                Path[] file = {null};
                try {
                    FinalOutcome outcome = saveUntilDone(() -> e.store().save(s.id, serverId, s.epoch, writes, true, settings.leaseMillis()),
                            failure -> {
                                warn("Final save of " + s.id + " (" + why + ") failed: " + failure.getMessage()
                                        + ". Kept in a recovery file; retrying until the database answers.");
                                file[0] = writeRecovery(s, writes, why + ": " + failure.getMessage());
                            }, Thread::sleep, System::currentTimeMillis, FINAL_RETRY_MILLIS, () -> io == pool);
                    switch (outcome) {
                        case SAVED -> {
                            if (file[0] != null) {
                                warn("Final save of " + s.id + " (" + why + ") went through on a retry; its recovery file is not needed.");
                                try { recovery.markRestored(file[0]); } catch (Exception keep) { }
                            }
                        }
                        case FENCED -> {
                            warn("Final save of " + s.id + " (" + why + ") was rejected: another server owns the player (newer epoch). Kept in a recovery file.");
                            if (file[0] == null) writeRecovery(s, writes, why + ": lock lost");
                        }
                        case GAVE_UP -> warn("Final save of " + s.id + " (" + why + ") gave up; the recovery file stays.");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    if (file[0] == null) writeRecovery(s, writes, why + ": interrupted");
                } finally {
                    finalSaves.remove(s.id, done);
                    done.complete(null);
                }
            });
        } catch (RuntimeException rejected) {
            finalSaves.remove(s.id, done);
            done.complete(null);
            writeRecovery(s, writes, why + ": " + rejected);
        }
    }

    enum FinalOutcome { SAVED, FENCED, GAVE_UP }

    /** One try of a final save. */
    @FunctionalInterface interface Attempt { HandoffStore.SaveOutcome run() throws SQLException; }

    /**
     * Retries a final save while the database fails (every 500 ms, each try also waits for the pool's connection
     * timeout), until it is saved, fenced, {@code giveUpMillis} passed or the runtime stops. {@code firstFailure} runs
     * once, on the first failure (the caller writes the recovery file there, in case this server dies meanwhile).
     */
    static FinalOutcome saveUntilDone(Attempt attempt, java.util.function.Consumer<Exception> firstFailure, HandoffEngine.Sleeper sleeper,
                                      java.util.function.LongSupplier clock, long giveUpMillis, java.util.function.BooleanSupplier running)
            throws InterruptedException {
        long giveUp = clock.getAsLong() + giveUpMillis;
        boolean failed = false;
        while (true) {
            try {
                return attempt.run() == HandoffStore.SaveOutcome.SAVED ? FinalOutcome.SAVED : FinalOutcome.FENCED;
            } catch (SQLException | RuntimeException failure) {
                if (!failed) { failed = true; firstFailure.accept(failure); }
                if (!running.getAsBoolean() || clock.getAsLong() >= giveUp) return FinalOutcome.GAVE_UP;
                sleeper.sleep(500);
            }
        }
    }

    private void autosave() {
        TaskGroup group = tasks;
        if (mode != Mode.ACTIVE || group == null) return;
        group.eachPlayer(player -> {
            Session s = sessions.get(player.getUniqueId());
            if (s == null || s.state != HandoffState.READY || s.dirty.isEmpty()) return;
            Set<String> ids = Set.copyOf(s.dirty);
            s.dirty.removeAll(ids);
            List<HandoffStore.SectionWrite> writes = snapshot(player, s, sec -> ids.contains(sec.id()));
            if (writes.isEmpty()) return;
            HandoffEngine e = engine;
            ExecutorService pool = io;
            if (e == null || pool == null) return;
            long epoch = s.epoch;
            pool.execute(() -> {
                try {
                    if (e.store().save(s.id, serverId, epoch, writes, false, settings.leaseMillis()) == HandoffStore.SaveOutcome.FENCED)
                        lost(s, player);
                } catch (SQLException | RuntimeException failure) {
                    s.dirty.addAll(ids);
                    warn("Autosave of " + player.getName() + " failed, retried next time: " + failure.getMessage());
                }
            });
        });
    }

    private void renewLeases() {
        HandoffEngine e = engine;
        if (mode != Mode.ACTIVE || e == null) return;
        Map<UUID, Long> epochs = new HashMap<>();
        Map<UUID, Session> owned = new HashMap<>();
        for (Session s : sessions.values()) if (s.locked) { epochs.put(s.id, s.epoch); owned.put(s.id, s); }
        if (epochs.isEmpty()) return;
        try {
            for (UUID gone : e.store().renew(serverId, epochs, settings.leaseMillis())) {
                Session s = owned.get(gone);
                if (s == null || !s.locked || s.epoch != epochs.get(gone)) continue; // changed meanwhile
                Player player = Bukkit.getPlayer(gone);
                lost(s, player);
            }
        } catch (SQLException failure) {
            warn("Renewing the player locks failed: " + failure.getMessage());
        }
    }

    /** This server no longer owns the player: never write again, and send him away (another server has him). */
    private void lost(Session s, Player player) {
        if (sessions.get(s.id) != s) return;
        s.locked = false;
        s.settle(HandoffState.LOCKED_ELSEWHERE);
        warn("Lost the lock of " + s.id + " to another server; nothing more is saved for him here.");
        TaskGroup group = tasks;
        if (player != null && group != null) group.runFor(player, () -> kick(player, "handoff.kick-lost"));
    }

    private void retryUnavailable() {
        if (mode != Mode.ACTIVE) return;
        for (Session s : sessions.values()) {
            if (!s.joined || s.state != HandoffState.UNAVAILABLE || s.retrying) continue;
            s.retrying = true;
            try {
                Session fresh = new Session(s.id, HandoffState.LOADING);
                acquireInto(fresh, 0, false, false);
                if (!fresh.locked) continue;
                Player player = Bukkit.getPlayer(s.id);
                TaskGroup group = tasks;
                if (player == null || group == null || sessions.get(s.id) != s) { releaseAsync(fresh); continue; }
                group.entity(player, () -> {
                    if (sessions.get(s.id) != s || s.state != HandoffState.UNAVAILABLE) { releaseAsync(fresh); return; }
                    s.adopt(fresh);
                    apply(player, s);
                });
            } finally {
                s.retrying = false;
            }
        }
    }

    /**
     * Every 500 ms while this server owns ready players: another server waiting for one of them (marked in the lock
     * row) gets him like on the proxy's switch signal. This makes switches without the hub (or with an older proxy
     * Core) as fast as with it instead of waiting for the timeout and a forced take-over.
     */
    private void answerWanted() {
        HandoffEngine e = engine;
        TaskGroup group = tasks;
        if (mode != Mode.ACTIVE || e == null || group == null) return;
        boolean owning = false;
        for (Session s : sessions.values()) if (s.locked && s.state == HandoffState.READY) { owning = true; break; }
        if (!owning) return;
        try {
            for (UUID id : e.store().wanted(serverId)) {
                Session s = sessions.get(id);
                Player player = Bukkit.getPlayer(id);
                if (s == null || player == null || !s.locked || s.state != HandoffState.READY) continue;
                group.runFor(player, () -> handOff(player));
            }
        } catch (SQLException failure) {
            DebugMessages.mid("[Handoff] reading wanted players failed: " + failure.getMessage());
        }
    }

    // ---------------------------------------------------------------- switch signal

    private void onSwitch(String from, byte[] payload) {
        Optional<SwitchSignal> decoded = SwitchSignal.decode(payload);
        if (decoded.isEmpty()) return;
        SwitchSignal signal = decoded.get();
        String me = PaperNetwork.network().serverName();
        if (me.isEmpty()) return;
        TaskGroup group = tasks;
        if (me.equals(signal.from()) && group != null) {
            Player player = Bukkit.getPlayer(signal.player());
            if (player != null) group.runFor(player, () -> handOff(player));
        }
        if (me.equals(signal.to()) && mode == Mode.ACTIVE) preload(signal.player());
    }

    /** Old server: save and release at once, freeze until the proxy took the player. */
    void handOff(Player player) {
        Session s = sessions.get(player.getUniqueId());
        if (s == null || s.state != HandoffState.READY || !s.locked) return;
        List<HandoffStore.SectionWrite> writes = snapshot(player, s, sec -> true);
        s.settle(HandoffState.HANDED_OFF);
        finalSave(s, writes, "server switch");
        TaskGroup group = tasks;
        if (group != null) group.entityLater(player, RECLAIM_TICKS, () -> reclaim(player, s));
    }

    /** Still here a while after the switch signal: the switch failed, take the player back. */
    private void reclaim(Player player, Session s) {
        ExecutorService pool = io;
        if (sessions.get(s.id) != s || s.state != HandoffState.HANDED_OFF || pool == null) return;
        long handedEpoch = s.epoch;
        pool.execute(() -> {
            awaitFinalSave(s.id, settings.waitMillis());
            Session fresh = new Session(s.id, HandoffState.LOADING);
            acquireInto(fresh, RECLAIM_WAIT_MILLIS, false, false);
            TaskGroup group = tasks;
            if (sessions.get(s.id) != s || group == null || !player.isOnline()) { if (fresh.locked) releaseAsync(fresh); return; }
            group.entity(player, () -> {
                if (sessions.get(s.id) != s || s.state != HandoffState.HANDED_OFF) { if (fresh.locked) releaseAsync(fresh); return; }
                if (fresh.state == HandoffState.LOCKED_ELSEWHERE) { s.settle(HandoffState.LOCKED_ELSEWHERE); kick(player, "handoff.kick-lost"); return; }
                if (!fresh.locked) { s.state = HandoffState.UNAVAILABLE; return; }
                if (fresh.epoch == handedEpoch + 1 && serverId.equals(fresh.previous)) {
                    // Nobody had him in between: the plugins' live data is still current.
                    s.epoch = fresh.epoch;
                    s.locked = true;
                    s.rows = fresh.rows;
                    s.settle(HandoffState.READY);
                } else {
                    s.adopt(fresh);
                    apply(player, s);
                }
            });
        });
    }

    /** New server: start waiting for the lock before the player arrives; dropped after 15 s. */
    private void preload(UUID id) {
        ExecutorService pool = io;
        TaskGroup group = tasks;
        if (pool == null || group == null) return;
        CompletableFuture<Session> load = startPreload(id, pool, player -> open(player, settings.waitMillis()));
        if (load == null) return;
        group.asyncLater(PRELOAD_TICKS, () -> {
            // Not claimed by a login within 15 s: the player is not coming, give the lock back.
            if (preloads.remove(id, load)) load.thenAccept(s -> { if (s != null && s.claim() && s.locked) releaseAsync(s); });
        });
    }

    /**
     * Starts taking the lock for a player the proxy is sending here; null when he is already here or a login or
     * another preload is taking it (see {@link #loginSession}).
     */
    CompletableFuture<Session> startPreload(UUID id, java.util.concurrent.Executor pool, Function<UUID, Session> opener) {
        if (sessions.containsKey(id)) return null;
        CompletableFuture<Session> load = new CompletableFuture<>();
        if (preloads.putIfAbsent(id, load) != null) return null;
        // A login may have put its session and dropped its entry between the two checks.
        if (sessions.containsKey(id)) { preloads.remove(id, load); return null; }
        try {
            pool.execute(() -> {
                try { load.complete(opener.apply(id)); } catch (RuntimeException failure) { load.complete(null); }
            });
        } catch (RuntimeException rejected) {
            preloads.remove(id, load);
            load.complete(null);
            return null;
        }
        return load;
    }

    // ---------------------------------------------------------------- helpers

    private void releaseAsync(Session s) {
        HandoffEngine e = engine;
        ExecutorService pool = io;
        long epoch = s.epoch;
        s.locked = false;
        if (e == null || pool == null) return;
        try {
            pool.execute(() -> {
                try { e.store().release(s.id, serverId, epoch); } catch (SQLException failure) { warn("Releasing " + s.id + " failed: " + failure.getMessage()); }
            });
        } catch (RuntimeException rejected) { /* stopping */ }
    }

    private void awaitFinalSave(UUID id, long millis) {
        CompletableFuture<Void> save = finalSaves.get(id);
        if (save == null) return;
        try { save.get(millis, TimeUnit.MILLISECONDS); } catch (Exception ignored) { }
    }

    private static void waitUntilGone(UUID id, long millis) {
        long end = System.currentTimeMillis() + millis;
        while (Bukkit.getPlayer(id) != null && System.currentTimeMillis() < end) {
            try { Thread.sleep(50); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
        }
    }

    private Path writeRecovery(Session s, List<HandoffStore.SectionWrite> writes, String reason) {
        RecoveryFiles files = recovery;
        if (files == null || writes.isEmpty()) return null;
        try {
            Path file = files.write(new RecoveryFiles.Recovery(s.id, serverId, s.epoch, System.currentTimeMillis(), reason, writes));
            warn("Recovery file for " + s.id + ": " + file.getFileName() + " (restore with /vnet handoff restore " + file.getFileName() + ")");
            return file;
        } catch (Exception failure) {
            Plugin core = plugin;
            if (core != null) core.getLogger().severe("Player hand-off: could not even write the recovery file of " + s.id + ": " + failure);
        }
        return null;
    }

    private void kick(Player player, String key) {
        try {
            Lang lang = Localization.get().core();
            player.kickPlayer(PlatformCompat.legacy(lang.component(player, key)));
        } catch (RuntimeException | LinkageError failure) {
            player.kickPlayer("Your data is in use on another server. Please join again.");
        }
    }

    private static String consoleText(String key, Object... placeholders) {
        try {
            CommandSender console = Bukkit.getConsoleSender();
            return PlatformCompat.legacy(Localization.get().core().component(console, key, placeholders));
        } catch (RuntimeException | LinkageError failure) {
            return "Your data is still in use on another server. Please try again in a moment.";
        }
    }

    private void warn(String message) {
        DebugMessages.mid("[Handoff] " + message);
        Plugin core = plugin;
        if (core != null) core.getLogger().warning("Player hand-off: " + message);
    }

    private static int readDataVersion() {
        try {
            @SuppressWarnings("deprecation") int version = Bukkit.getUnsafe().getDataVersion();
            return version;
        } catch (RuntimeException | LinkageError unknown) {
            return 0;
        }
    }

    private static String safeBukkitVersion() {
        try { return Bukkit.getBukkitVersion(); } catch (RuntimeException unknown) { return "?"; }
    }

    static String trim(String value, int max) { return value.length() <= max ? value : value.substring(0, max); }

    // ---------------------------------------------------------------- freeze while not ready

    /** True when this player must not act: sections exist and his data is not loaded (or no longer ours). */
    public boolean frozen(Player player) {
        if (player == null || !settings.freeze() || sections.isEmpty()) return false;
        Session s = sessions.get(player.getUniqueId());
        return s != null && s.state != HandoffState.READY && s.state != HandoffState.OFF;
    }

    private void registerFreeze(Plugin core) {
        if (stagesRegistered) return;
        stagesRegistered = true;
        EventStages stages = EventStages.shared();
        freeze(stages, core, BlockBreakEvent.class, BlockBreakEvent::getPlayer);
        freeze(stages, core, BlockPlaceEvent.class, BlockPlaceEvent::getPlayer);
        freeze(stages, core, PlayerInteractEvent.class, PlayerInteractEvent::getPlayer);
        freeze(stages, core, PlayerInteractEntityEvent.class, PlayerInteractEntityEvent::getPlayer);
        freeze(stages, core, PlayerDropItemEvent.class, PlayerDropItemEvent::getPlayer);
        freeze(stages, core, InventoryClickEvent.class, e -> e.getWhoClicked() instanceof Player p ? p : null);
        freeze(stages, core, InventoryDragEvent.class, e -> e.getWhoClicked() instanceof Player p ? p : null);
        freeze(stages, core, EntityPickupItemEvent.class, e -> e.getEntity() instanceof Player p ? p : null);
        // Frozen players take no damage and deal none (one handler: the by-entity event shares this handler list).
        stages.handle(core, EntityDamageEvent.class, EventStage.PROTECT, event -> {
            if (frozen(playerOf(event.getEntity()))
                    || (event instanceof EntityDamageByEntityEvent byEntity && frozen(playerOf(byEntity.getDamager()))))
                event.setCancelled(true);
        });
    }

    private static Player playerOf(Entity entity) { return entity instanceof Player p ? p : null; }

    private <E extends Event & Cancellable> void freeze(EventStages stages, Plugin core, Class<E> type, Function<E, Player> who) {
        stages.handle(core, type, EventStage.PROTECT, event -> {
            if (frozen(who.apply(event))) event.setCancelled(true);
        });
    }

    private void remindFrozen() {
        TaskGroup group = tasks;
        if (group == null || sections.isEmpty() || !settings.freeze()) return;
        group.eachPlayer(player -> {
            Session s = sessions.get(player.getUniqueId());
            if (s == null || !frozen(player) || System.currentTimeMillis() - s.created < 3_000) return;
            String key = switch (s.state) {
                case UNAVAILABLE -> "handoff.wait-unavailable";
                case RECOVERY -> "handoff.wait-recovery";
                case HANDED_OFF -> "handoff.wait-switching";
                default -> "handoff.wait-loading";
            };
            try { PlatformCompat.sendActionBar(player, Localization.get().core().component(player, key)); }
            catch (RuntimeException | LinkageError ignored) { }
        });
    }

    // ---------------------------------------------------------------- admin

    /** {@code /vnet handoff}: status lines (plain values for the language keys). */
    public Map<String, Object> status() {
        Map<String, Object> values = new HashMap<>();
        values.put("mode", mode.name().toLowerCase(Locale.ROOT));
        values.put("server", serverId.isEmpty() ? "-" : serverId);
        values.put("sections", sections.size());
        Map<HandoffState, Integer> counts = new EnumMap<>(HandoffState.class);
        for (Session s : sessions.values()) counts.merge(s.state, 1, Integer::sum);
        StringBuilder states = new StringBuilder();
        counts.forEach((state, n) -> states.append(states.isEmpty() ? "" : ", ").append(state.name().toLowerCase(Locale.ROOT)).append(' ').append(n));
        values.put("players", states.isEmpty() ? "-" : states.toString());
        RecoveryFiles files = recovery;
        values.put("recovery", files == null ? 0 : files.list().size());
        return values;
    }

    public List<String> recoveryFiles() {
        RecoveryFiles files = recovery;
        return files == null ? List.of() : files.list().stream().map(p -> p.getFileName().toString()).toList();
    }

    /** Writes a recovery file back while the player is offline everywhere. */
    public CompletableFuture<EditResult> restore(String fileName) {
        HandoffEngine e = engine;
        ExecutorService pool = io;
        RecoveryFiles files = recovery;
        if (mode != Mode.ACTIVE || e == null || pool == null || files == null) return CompletableFuture.completedFuture(EditResult.NOT_ACTIVE);
        return CompletableFuture.supplyAsync(() -> {
            try {
                Path file = files.resolve(fileName);
                RecoveryFiles.Recovery saved = files.read(file);
                if (sessions.containsKey(saved.player())) return EditResult.ONLINE;
                HandoffEngine.Acquire got = e.acquire(saved.player(), settings.leaseMillis(), 0, false);
                if (!(got instanceof HandoffEngine.Acquired acquired)) return EditResult.ONLINE;
                HandoffStore.SaveOutcome outcome = e.store().save(saved.player(), serverId, acquired.epoch(), saved.sections(), true, settings.leaseMillis());
                if (outcome != HandoffStore.SaveOutcome.SAVED) return EditResult.ONLINE;
                files.markRestored(file);
                return EditResult.SAVED;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return EditResult.FAILED;
            } catch (Exception failure) {
                warn("Restoring " + fileName + " failed: " + failure.getMessage());
                return EditResult.FAILED;
            }
        }, pool);
    }

    // ---------------------------------------------------------------- types

    static final class Session {
        final UUID id;
        final long created = System.currentTimeMillis();
        final CompletableFuture<HandoffState> ready = new CompletableFuture<>();
        final Set<String> dirty = ConcurrentHashMap.newKeySet();
        final Set<String> skip = ConcurrentHashMap.newKeySet();
        volatile HandoffState state;
        volatile long epoch;
        volatile boolean locked;
        volatile boolean joined;
        volatile boolean retrying;
        volatile LoadSource source = LoadSource.STORED;
        volatile Map<String, HandoffStore.StoredRow> rows = Map.of();
        volatile String heldBy = "";
        volatile String previous = "";
        volatile String reason = "";
        private final java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();

        Session(UUID id, HandoffState state) {
            this.id = id;
            this.state = state;
        }

        /** First caller wins: a login that uses a preloaded session, or the preload timer that gives it back. */
        boolean claim() { return claimed.compareAndSet(false, true); }

        void settle(HandoffState now) {
            state = now;
            if (now.settled()) ready.complete(now);
        }

        void adopt(Session fresh) {
            epoch = fresh.epoch;
            locked = fresh.locked;
            rows = fresh.rows;
            source = fresh.source;
            previous = fresh.previous;
            state = fresh.state;
            skip.clear();
        }
    }

    final class SectionImpl<T> implements HandoffSection<T> {
        final Plugin plugin;
        final String owner;
        final String key;
        final int schema;
        final SectionCodec<T> codec;
        volatile LoadHandler<T> loader;
        volatile Function<Player, T> saver;

        SectionImpl(Plugin plugin, String owner, String key, int schema, SectionCodec<T> codec) {
            this.plugin = plugin;
            this.owner = owner;
            this.key = key;
            this.schema = schema;
            this.codec = codec;
        }

        String id() { return owner + ":" + key; }

        @Override public String owner() { return owner; }
        @Override public String key() { return key; }
        @Override public int schema() { return schema; }

        @Override public HandoffSection<T> onLoad(LoadHandler<T> handler) { this.loader = handler; return this; }

        @Override public HandoffSection<T> onSave(Function<Player, T> snapshot) { this.saver = snapshot; return this; }

        @Override public void dirty(Player player) {
            if (player == null) return;
            Session s = sessions.get(player.getUniqueId());
            if (s != null) s.dirty.add(id());
        }

        void callLoad(Player player, T data, LoadSource source) { callLoadRaw(player, data, source); }

        /** False when the handler threw: the section is then never saved for this player. */
        @SuppressWarnings("unchecked")
        boolean callLoadRaw(Player player, Object data, LoadSource source) {
            LoadHandler<T> handler = loader;
            if (handler == null) return true;
            try {
                handler.load(player, (T) data, source);
                return true;
            } catch (RuntimeException | LinkageError failure) {
                DebugMessages.high("[Handoff] load handler of " + id() + " failed for " + player.getName() + "; this section is not saved for him", failure);
                return false;
            }
        }

        Optional<byte[]> snapshot(Player player) {
            Function<Player, T> handler = saver;
            if (handler == null) return Optional.empty();
            try {
                T value = handler.apply(player);
                return value == null ? Optional.empty() : Optional.of(codec.encode(value));
            } catch (RuntimeException | LinkageError failure) {
                DebugMessages.high("[Handoff] save snapshot of " + id() + " failed for " + player.getName() + "; the stored row stays", failure);
                return Optional.empty();
            }
        }

        HandoffStore.SectionWrite write(byte[] payload) {
            return new HandoffStore.SectionWrite(owner, key, schema, dataVersion, writer, payload);
        }
    }
}
