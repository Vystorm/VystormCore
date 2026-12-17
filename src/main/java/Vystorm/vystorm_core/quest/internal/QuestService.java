package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.quest.*;
import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.function.*;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import static Vystorm.vystorm_core.quest.QuestState.Status.*;

/** Main-thread registry. Completed transitions are written before calling external reward handlers. */
public final class QuestService implements QuestInterface {
    private record Entry(Plugin owner, Quest quest) {}
    private final Map<String,Entry> registry = new LinkedHashMap<>();
    private static final class WriteFailure extends UncheckedIOException {
        WriteFailure(IOException cause) { super(cause); }
    }
    // Folia: read lock-free from every region thread (move events); changed only under the lock
    private final Map<String,List<Quest>> byType = new java.util.concurrent.ConcurrentHashMap<>();
    private record Receiver(Plugin owner,RewardReceiver receiver) {}
    private final Map<String,Receiver> receivers = new HashMap<>();
    private final Set<UUID> dispatching = new HashSet<>();
    interface PlayerRewards {
        boolean deliver(Player player,String token,Quest.Reward reward);
        default void reconnected(Player player) {}
    }
    PlayerRewards nativeRewards;
    interface BoardDebit {
        void prepare(Player player,YamlConfiguration journal,org.bukkit.inventory.ItemStack[] before,org.bukkit.inventory.ItemStack[] after);
        void apply(Player player,YamlConfiguration journal);
    }
    BoardDebit boardDebit;
    private void settleDebit(Player p) {
        UUID id = p.getUniqueId();
        var journal = data(id);
        if (!journal.contains("board-debit")) return;
        if (boardDebit == null) throw new IllegalStateException("Inventory recovery unavailable");
        boardDebit.apply(p,journal);
        journal.set("board-debit",null);
        save(id);
    }
    public synchronized void rewardReceiver(Plugin owner,RewardReceiver receiver) {
        receivers.put(owner.getName(),new Receiver(owner,Objects.requireNonNull(receiver)));
    }
    private final Map<String,Plugin> types = new HashMap<>();
    private final Map<UUID,YamlConfiguration> players = new HashMap<>();
    private final Set<UUID> dirty = new HashSet<>();
    private final Path directory;
    private final AtomicFilesInterface files;
    private final BiConsumer<Player,Quest> reward;
    private final Consumer<QuestChangeEvent> events;
    BiPredicate<Player,String> inRegion = (player,region) -> false;
    /** Runs work about a player on the thread that owns him (Folia), at once in tests. */
    BiConsumer<Player,Runnable> onPlayerThread = (player,task) -> task.run();
    Clock clock = Clock.systemUTC();
    private volatile QuestRules rules = QuestRules.DEFAULT;

    public QuestService(Path directory, BiConsumer<Player,Quest> reward, Consumer<QuestChangeEvent> events) {
        this(directory, AtomicFilesInterface.DEFAULT, reward, events);
    }
    public QuestService(Path directory, AtomicFilesInterface files, BiConsumer<Player,Quest> reward, Consumer<QuestChangeEvent> events) {
        this.directory = directory;
        this.files = files;
        this.reward = reward;
        this.events = events;
    }
    public QuestRules rules() { return rules; }
    public synchronized void configure(QuestRules next) { rules = Objects.requireNonNull(next); }
    public synchronized void registerType(Plugin owner, String type) {
        Objects.requireNonNull(owner);
        if (!type.matches("[a-z0-9_-]+:[a-z0-9_-]+") || types.putIfAbsent(type, owner) != null)
            throw new IllegalArgumentException("Invalid or occupied objective type: " + type);
    }
    public synchronized void register(Plugin owner, Quest quest) {
        Entry old = registry.get(quest.id());
        if (old != null && old.owner != owner) throw new IllegalArgumentException("Quest already owned: " + quest.id());
        registry.put(quest.id(), new Entry(Objects.requireNonNull(owner), quest));
        indexObjectives();
    }
    public synchronized void release(Plugin owner) {
        if (registry.values().removeIf(entry -> entry.owner == owner)) indexObjectives();
        types.values().removeIf(value -> value == owner);
        receivers.values().removeIf(value -> value.owner == owner);
    }
    private void indexObjectives() {
        byType.clear();
        mined.clear();
        for (Entry entry : registry.values()) {
            var types = new HashSet<String>();
            for (var stage : entry.quest.stages()) for (var objective : stage.objectives()) {
                if (objective.type().equals("mine")) mined.add(objective.target().toUpperCase(Locale.ROOT));
                if (types.add(objective.type())) byType.computeIfAbsent(objective.type(),key -> new ArrayList<>()).add(entry.quest);
            }
        }
    }
    boolean watches(String type) { return byType.containsKey(type); }
    /** Whether a `mine` objective asks for this block (only such placed blocks are remembered). Any thread. */
    boolean mines(org.bukkit.Material block) { return mined.contains("*") || mined.contains(block.name()); }
    private final Set<String> mined = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public synchronized Collection<Quest> definitions() { return registry.values().stream().map(Entry::quest).toList(); }

    private YamlConfiguration data(UUID id) {
        return players.computeIfAbsent(id, key -> {
            Path path = directory.resolve(key + ".yml");
            Path redo = directory.resolve(key + ".redo");
            if (Files.exists(redo)) { path = redo; dirty.add(key); }
            var yaml = new YamlConfiguration();
            if (Files.exists(path)) {
                try { yaml.load(path.toFile()); }
                catch (Exception ex) { throw new IllegalStateException("Unreadable quest journal " + key, ex); }
            }
            return yaml;
        });
    }
    private void save(UUID id) {
        dirty.add(id);
        try { files.write(directory.resolve(id + ".redo"), data(id)); }
        catch (IOException ex) {
            // The atomic file still contains the last successful transition. A retry must start there.
            dirty.remove(id);
            players.remove(id);
            throw new WriteFailure(ex);
        }
    }
    private void checkpoint(UUID id) {
        try {
            files.write(directory.resolve(id + ".yml"),data(id));
            Files.deleteIfExists(directory.resolve(id + ".redo"));
            dirty.remove(id);
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    public synchronized void flush() { for (UUID id : List.copyOf(dirty)) checkpoint(id); }
    public synchronized void unload(UUID id) { if (dirty.contains(id)) checkpoint(id); players.remove(id); }
    public synchronized String tracked(UUID id) { return data(id).getString("tracked", ""); }
    public synchronized boolean track(Player player, String id) {
        UUID uuid = player.getUniqueId();
        if (!id.isEmpty() && state(uuid,id).status() != ACCEPTED) return false;
        data(uuid).set("tracked", id);
        save(uuid);
        return true;
    }
    private List<Quest> rotation(UUID player, Quest.Kind kind, Instant now) {
        var period = rules.period(now,kind);
        String seed = period + "/" + (rules.personal() ? player.toString() : "server");
        var pool = new ArrayList<>(definitions().stream().filter(q -> q.kind() == kind).toList());
        pool.sort(Comparator.comparing((Quest q) -> UUID.nameUUIDFromBytes((seed + "/" + q.id()).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .thenComparing(Quest::id));
        int slots = kind == Quest.Kind.DAILY ? rules.dailySlots() : rules.weeklySlots();
        if (kind == Quest.Kind.DAILY && period.toString().equals(data(player).getString("reroll")))
            Collections.rotate(pool, -slots);
        return pool.subList(0, Math.min(pool.size(),slots));
    }
    public synchronized boolean reroll(Player player) {
        UUID id = player.getUniqueId();
        Instant now = clock.instant();
        String day = rules.period(now,Quest.Kind.DAILY).toString();
        if (!rules.rerolls() || day.equals(data(id).getString("reroll")) || rules.dailySlots() == 0 ||
                registry.values().stream().filter(e -> e.quest.kind() == Quest.Kind.DAILY).count() <= rules.dailySlots()) return false;
        data(id).set("reroll", day);
        save(id);
        return true;
    }
    public synchronized QuestState state(UUID player, String id) {
        Entry entry = registry.get(id);
        if (entry == null) {
            var journal = data(player);
            return new QuestState(journal.getBoolean(id+".active") ? PARKED : UNAVAILABLE,List.of(),
                    journal.getLong(id+".completed"),journal.getString(id+".stage","main"),
                    journal.getInt(id+".version",1),journal.getLong(id+".deadline"),List.of());
        }
        Quest q = entry.quest;
        var data = data(player);
        long last = data.getLong(id + ".completed");
        List<Integer> values = new ArrayList<>();
        boolean active = data.getBoolean(id+".active");
        String stageId = data.getString(id+".stage",active ? "main" : q.stages().getFirst().id());
        var stage = q.stage(stageId);
        if (active && (stage == null || data.getBoolean(id+".choosing") && stage.choices().isEmpty())) return new QuestState(PARKED,List.of(),last,stageId,data.getInt(id+".version",1),0,List.of());
        if (stage == null) stage = q.stages().getFirst();
        if (active && data.getInt(id+".version",0) != q.version()) {
            data.set(id+".stage",stageId);
            data.set(id+".version",q.version());
            if (!data.getBoolean(id+".choosing")) {
                long start = data.getLong(id+".started",clock.instant().getEpochSecond());
                data.set(id+".started",start);
                data.set(id+".deadline",stage.seconds() == 0 ? 0 : start+stage.seconds());
                data.set(id+".review",true);
            }
            save(player);
        }
        for (int i = 0; i < stage.objectives().size(); i++) values.add(progress(data,q,stage,i));
        var status = OFFERED;
        Instant now = clock.instant();
        if (data.getBoolean(id + ".active")) status = ACCEPTED;
        else if (last > 0 && q.kind() == Quest.Kind.ONCE) status = COMPLETED;
        else if (last > 0 && q.kind() == Quest.Kind.REPEATABLE && now.getEpochSecond() - last < q.cooldownSeconds()) status = COOLDOWN;
        else if (!q.prerequisite().isEmpty() && data.getLong(q.prerequisite() + ".completed") == 0) status = UNAVAILABLE;
        else if (q.kind() == Quest.Kind.DAILY || q.kind() == Quest.Kind.WEEKLY) {
            if (last > 0 && rules.period(Instant.ofEpochSecond(last),q.kind()).equals(rules.period(now,q.kind()))) status = COMPLETED;
            else if (!rotation(player,q.kind(),now).contains(q) || !hasRotationSlot(player,q.kind(),now)) status = UNAVAILABLE;
        }
        if (status == OFFERED && data.getBoolean(id+".failed")) status = FAILED;
        if (status == OFFERED || status == FAILED) {
            stage = q.stages().getFirst();
            values = Collections.nCopies(stage.objectives().size(),0);
        }
        return new QuestState(status, values, last,stage.id(),q.version(),data.getLong(id+".deadline"),
                active && data.getBoolean(id+".choosing") ? stage.choices() : List.of());
    }
    private boolean hasRotationSlot(UUID player, Quest.Kind kind, Instant now) {
        var period = rules.period(now,kind);
        int slots = kind == Quest.Kind.DAILY ? rules.dailySlots() : rules.weeklySlots();
        var data = data(player);
        long occupied = registry.values().stream().filter(e -> e.quest.kind() == kind).filter(e -> {
            String id = e.quest.id();
            long last = data.getLong(id + ".completed");
            return data.getBoolean(id + ".active") || last > 0 && period.equals(rules.period(Instant.ofEpochSecond(last),kind));
        }).count();
        return occupied < slots;
    }
    private static String key(Quest q, Quest.Stage stage, int index) {
        var o = stage.objectives().get(index);
        String identity = o.type() + "/" + o.target() + "/" + stage.objectives().subList(0,index).stream()
                .filter(prior -> prior.type().equals(o.type()) && prior.target().equals(o.target())).count();
        return q.id() + ".progress." + UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    private static int progress(YamlConfiguration data, Quest q, Quest.Stage stage, int i) {
        return Math.min(stage.objectives().get(i).amount(),data.getInt(key(q,stage,i)));
    }
    public synchronized List<String> parked(UUID uuid) {
        return data(uuid).getKeys(false).stream().filter(id -> data(uuid).getBoolean(id+".active"))
                .filter(id -> state(uuid,id).status() == PARKED).toList();
    }
    private void deadline(YamlConfiguration data,Quest q,Quest.Stage stage) {
        data.set(q.id()+".started",clock.instant().getEpochSecond());
        data.set(q.id()+".deadline",stage.seconds() == 0 ? 0 : clock.instant().getEpochSecond()+stage.seconds());
    }
    private void enter(YamlConfiguration data, Quest q, Quest.Stage stage) {
        data.set(q.id()+".stage",stage.id());
        data.set(q.id()+".version",q.version());
        data.set(q.id()+".progress",null);
        data.set(q.id()+".choosing",null);
        data.set(q.id()+".review",null);
        deadline(data,q,stage);
    }
    public synchronized boolean choose(Player p,String id,String source,String destination) {
        var entry = registry.get(id);
        if (entry == null) return false;
        var state = state(p.getUniqueId(),id);
        if (!state.stageId().equals(source) || !state.choices().contains(destination)) return false;
        enter(data(p.getUniqueId()),entry.quest,entry.quest.stage(destination));
        save(p.getUniqueId());
        changed(p,entry.quest);
        return true;
    }
    private boolean expired(Player p,Quest q,Quest.Stage stage) {
        UUID id = p.getUniqueId();
        var data = data(id);
        long end = data.getLong(q.id()+".deadline");
        if (end == 0 || clock.instant().getEpochSecond() < end) return false;
        if (stage.reset()) enter(data,q,stage);
        else {
            clearActive(id,q.id());
            data.set(q.id()+".failed",true);
            data.set(q.id()+".deadline",0);
        }
        save(id);
        changed(p,q);
        return true;
    }
    private Quest.Stage runnable(Player p,Quest q) {
        UUID id = p.getUniqueId();
        if (!data(id).getBoolean(q.id()+".active")) return null;
        var state = state(id,q.id());
        var stage = q.stage(state.stageId());
        if (state.status() != ACCEPTED || stage == null || expired(p,q,stage) || data(id).getBoolean(q.id()+".choosing")) return null;
        var c = stage.conditions();
        if (!c.permission().isEmpty() && !p.hasPermission(c.permission()) || p.getLevel() < c.level() ||
                !c.region().isEmpty() && !inRegion.test(p,c.region()) ||
                !c.previousQuest().isEmpty() && data(id).getLong(c.previousQuest()+".completed") == 0) return null;
        if (c.from() != null) {
            var now = clock.instant().atZone(rules.zone()).toLocalTime();
            boolean within = c.from().isBefore(c.until()) ? !now.isBefore(c.from()) && now.isBefore(c.until()) :
                    !now.isBefore(c.from()) || now.isBefore(c.until());
            if (!within) return null;
        }
        return stage;
    }
    public synchronized void tick(Player p) {
        UUID id = p.getUniqueId();
        var data = data(id);
        for (String key : data.getKeys(false)) {
            var entry = registry.get(key);
            if (entry == null || !data.getBoolean(key+".active")) continue;
            var state = state(id,key);
            if (state.status() != ACCEPTED) continue;
            var q = entry.quest;
            var stage = q.stage(state.stageId());
            if (expired(p,q,stage) || !data.getBoolean(key+".review") || runnable(p,q) == null) continue;
            data.set(key+".review",null);
            int complete = 0;
            int outcome = -1;
            for (int index = 0; index < stage.objectives().size(); index++)
                if (progress(data,q,stage,index) >= stage.objectives().get(index).amount() && ++complete == stage.required()) outcome = index;
            if (outcome >= 0) transition(p,q,stage,outcome);
            else save(id);
        }
        deliver(p);
    }
    public synchronized boolean accept(Player p, String id) {
        UUID uuid = p.getUniqueId();
        var data = data(uuid);
        var status = state(uuid,id).status();
        if ((status != OFFERED && status != FAILED) || registry.keySet().stream().filter(k -> data.getBoolean(k + ".active")).count() >= rules.limit()) return false;
        data.set(id + ".active",true);
        var q = registry.get(id).quest;
        data.set(id+".run",UUID.randomUUID().toString());
        data.set(id+".failed",null);
        enter(data,q,q.stages().getFirst());
        if (!registry.containsKey(tracked(uuid))) data.set("tracked", id);
        save(uuid);
        changed(p, registry.get(id).quest);
        return true;
    }
    public synchronized boolean abandon(Player p, String id) {
        UUID uuid = p.getUniqueId();
        if (state(uuid,id).status() != ACCEPTED) return false;
        clearActive(uuid,id);
        data(uuid).set(id + ".progress",null);
        save(uuid);
        changed(p,registry.get(id).quest);
        return true;
    }
    private void clearActive(UUID uuid,String id) {
        data(uuid).set(id + ".active",null);
        if (id.equals(tracked(uuid))) data(uuid).set("tracked",null);
    }
    /** An interrupted external transaction stays in flight until an owner reconciles it with the economy ledger. */
    public synchronized void settleMoney(UUID uuid, DoublePredicate deposit) {
        var journal = data(uuid);
        double pending = journal.getDouble("pending-money");
        if (pending <= 0 || journal.contains("money-in-flight") || journal.contains("board-debit")) return;
        journal.set("pending-money",null);
        journal.set("money-in-flight",pending);
        save(uuid);
        boolean paid = deposit.test(pending);
        journal.set("money-in-flight",null);
        if (!paid) journal.set("pending-money",pending + journal.getDouble("pending-money"));
        save(uuid);
    }
    private void changed(Player p, Quest quest) { events.accept(new QuestChangeEvent(p,quest,state(p.getUniqueId(),quest.id()))); }

    synchronized boolean hasMovement(UUID id) {
        return hasActive(id,"travel") || hasActive(id,"visit");
    }
    private boolean hasActive(UUID id, String type) {
        for (var q : byType.getOrDefault(type,List.of())) {
            if (data(id).getBoolean(q.id() + ".active")) return true;
        }
        return false;
    }
    public void advance(Player p, String type, String target, int amount) {
        onPlayerThread.accept(p,() -> advanceNow(p,type,target,amount));
    }
    void travel(Player p,String world,double blocks) {
        if (Double.isFinite(blocks)) onPlayerThread.accept(p,() -> advanceNow(p,"travel",world,blocks));
    }
    private synchronized void advanceNow(Player p, String type, String target, double amount) {
        if (type.equals("deliver") || type.equals("collect")) return;
        if (amount <= 0 || registry.isEmpty() || !(ObjectiveTypes.BUILTIN.contains(type) || types.containsKey(type))) return;
        for (Quest q : byType.getOrDefault(type,List.of())) {
            var current = registry.get(q.id());
            if (current == null || current.quest != q) continue;
            var stage = runnable(p,q);
            if (stage == null) continue;
            int last = -1;
            int outcome = -1;
            boolean fractionChanged = false;
            var journal = data(p.getUniqueId());
            for (int i = 0; i < stage.objectives().size(); i++) {
                var o = stage.objectives().get(i);
                if (progress(journal,q,stage,i) == o.amount()) continue;
                if (o.type().equals(type) && (o.target().equals("*") || Arrays.stream(target.split("\\|")).anyMatch(o.target()::equalsIgnoreCase))) {
                    double total = amount;
                    if (type.equals("travel")) {
                        String fraction = key(q,stage,i)+"-fraction";
                        total += journal.getDouble(fraction);
                        journal.set(fraction,total-Math.floor(total));
                        fractionChanged = true;
                    }
                    if (credit(journal,q,stage,i,(int)total)) {
                        last = i;
                        if (progress(journal,q,stage,i) == o.amount()) outcome = i;
                    }
                }
            }
            if (last >= 0) transition(p,q,stage,outcome >= 0 ? outcome : last);
            else if (fractionChanged) save(p.getUniqueId());
        }
    }
    public synchronized int turnIn(Player p, String id, int index) {
        settleDebit(p);
        var entry = registry.get(id);
        var stage = entry == null ? null : runnable(p,entry.quest);
        if (stage == null || index < 0 || index >= stage.objectives().size()) return 0;
        var q = entry.quest;
        var o = q.objectives().get(index);
        if (!o.type().equals("deliver") && !o.type().equals("collect")) return 0;
        var material = org.bukkit.Material.valueOf(o.target().toUpperCase(Locale.ROOT));
        int needed = o.amount() - progress(data(p.getUniqueId()),q,stage,index);
        int count = 0;
        var inventory = p.getInventory();
        var original = inventory.getStorageContents();
        var contents = original.clone();
        for (int slot = 0; slot < contents.length && count < needed; slot++) {
            var item = contents[slot];
            if (item == null || item.getType() != material) continue;
            int take = Math.min(needed-count,item.getAmount());
            if (take == item.getAmount()) contents[slot] = null;
            else { contents[slot] = item.clone(); contents[slot].setAmount(item.getAmount()-take); }
            count += take;
        }
        if (count > 0) {
            if (boardDebit != null) boardDebit.prepare(p,data(p.getUniqueId()),original,contents);
            else inventory.setStorageContents(contents);
            credit(data(p.getUniqueId()),q,stage,index,count);
            try { transition(p,q,stage,index); }
            catch (WriteFailure failure) {
                if (boardDebit == null) inventory.setStorageContents(original);
                throw failure;
            }
        }
        return count;
    }
    private boolean credit(YamlConfiguration data,Quest q,Quest.Stage stage,int index,int amount) {
        int previous = progress(data,q,stage,index);
        int next = (int)Math.min(stage.objectives().get(index).amount(), (long)previous + amount);
        if (next == previous) return false;
        data.set(key(q,stage,index),next);
        return true;
    }
    private void transition(Player p,Quest q,Quest.Stage stage,int outcome) {
        UUID uuid = p.getUniqueId();
        var data = data(uuid);
        int complete = 0;
        for (int i = 0; i < stage.objectives().size(); i++)
            if (progress(data,q,stage,i) == stage.objectives().get(i).amount()) complete++;
        boolean finished = false;
        if (complete >= stage.required()) {
            if (!stage.reward().equals(Quest.Reward.EMPTY)) enqueue(data,q,"stage-"+stage.id(),stage.reward());
            String next = stage.outcomes().getOrDefault(outcome,stage.next());
            if (!stage.choices().isEmpty()) {
                data.set(q.id()+".choosing",true);
                data.set(q.id()+".deadline",0);
            } else if (!next.isEmpty()) enter(data,q,q.stage(next));
            else {
                finished = true;
                clearActive(uuid,q.id());
                data.set(q.id()+".completed",clock.instant().getEpochSecond());
                data.set(q.id()+".deadline",0);
                enqueue(data,q,"final",q.reward());
            }
        }
        save(uuid);
        var state = state(uuid,q.id());
        if (finished) {
            List<Integer> completed = new ArrayList<>();
            for (int i = 0; i < stage.objectives().size(); i++) completed.add(progress(data,q,stage,i));
            state = new QuestState(COMPLETED,completed,state.completedAt(),stage.id(),q.version(),0,List.of());
        }
        // From here the inventory hand-in and entitlement are committed, even if dispatch fails.
        try {
            deliver(p);
            events.accept(new QuestChangeEvent(p,q,state));
        }
        catch (WriteFailure failure) { throw new IllegalStateException("Reward journal needs recovery",failure); }
    }
    private void enqueue(YamlConfiguration data,Quest q,String part,Quest.Reward award) {
        String run = data.getString(q.id()+".run","legacy-"+q.id());
        String token = run+"-"+part;
        String receiver = registry.get(q.id()).owner.getName();
        if (receivers.containsKey(receiver)) {
            queue(data,q,token,award,receiver);
            return;
        }
        // Bukkit and Vault have no idempotency key. Isolate each external operation for reconciliation.
        if (award.money() > 0) data.set("pending-money",data.getDouble("pending-money")+award.money());
        if (award.experience() > 0) queue(data,q,token+":xp",new Quest.Reward(award.experience(),0,Map.of(),List.of()),null);
        for (var item : award.items().entrySet())
            queue(data,q,token+":"+item.getKey().name(),new Quest.Reward(0,0,Map.of(item.getKey(),item.getValue()),List.of()),null);
        for (int i = 0; i < award.commands().size(); i++)
            queue(data,q,token+":cmd-"+i,new Quest.Reward(0,0,Map.of(),List.of(award.commands().get(i))),null);
        if (award.experience() == 0 && award.items().isEmpty() && award.commands().isEmpty())
            queue(data,q,token,Quest.Reward.EMPTY,null);
    }
    private void queue(YamlConfiguration data,Quest q,String token,Quest.Reward award,String receiver) {
        String key = "awards."+token;
        if (data.contains(key) || data.contains("receipts."+token)) return;
        data.set(key+".receiver",receiver);
        data.set(key+".money",award.money());
        data.set(key+".status","pending");
        data.set(key+".quest",q.id());
        data.set(key+".xp",award.experience());
        data.set(key+".commands",award.commands());
        award.items().forEach((mat,n) -> data.set(key+".items."+mat.name(),n));
    }
    private void deliver(Player player) {
        UUID id = player.getUniqueId();
        if (!dispatching.add(id)) return;
        try {
            settleDebit(player);
            deliverPending(player,id);
        }
        finally { dispatching.remove(id); }
    }
    private void deliverPending(Player player,UUID id) {
        var data = data(id);
        var awards = data.getConfigurationSection("awards");
        if (awards == null) return;
        for (String token : awards.getKeys(false)) {
            var row = awards.getConfigurationSection(token);
            if (row == null || !"pending".equals(row.getString("status"))) continue;
            String name = row.getString("receiver");
            var receiver = receivers.get(name);
            if (name != null && receiver == null) continue;
            var items = new EnumMap<org.bukkit.Material,Integer>(org.bukkit.Material.class);
            var contents = row.getConfigurationSection("items");
            if (contents != null) for (String item : contents.getKeys(false))
                items.put(org.bukkit.Material.valueOf(item),contents.getInt(item));
            var award = new Quest.Reward(row.getInt("xp"),row.getDouble("money"),items,row.getStringList("commands"));
            var quest = new Quest(row.getString("quest"),token,List.of(new Quest.Objective("custom","*",1)),
                    Quest.Kind.ONCE,"",0,award);
            if (receiver != null) receiver.receiver.deliver(player,id+"/"+token,award);
            else if (nativeRewards != null && award.commands().isEmpty()) {
                if (!nativeRewards.deliver(player,token,award)) continue;
            } else {
                row.set("status","in-flight");
                save(id);
                reward.accept(player,quest);
            }
            data.set("receipts."+token,true);
            awards.set(token,null);
            save(id);
        }
    }
}
