package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lifecycle.CoreSwitches;
import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.offer.GatherEvent;
import Vystorm.vystorm_core.offer.GatherProbe;
import Vystorm.vystorm_core.quest.*;
import Vystorm.vystorm_core.schedule.TaskGroup;
import static Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.Plugin;

public final class QuestRuntime {
    private static QuestService service;
    private static TaskGroup tasks;
    private static PlacedMarks marks;
    private final API api;
    private final Map<UUID,Double> distance = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: move events of many regions
    /** Blocks players placed, so `mine` objectives only count natural ones (switch quests.natural-mining). */
    private final PlacedMarks placed;
    QuestRuntime(API api) { this(api,new PlacedMarks()); }
    QuestRuntime(API api, PlacedMarks placed) { this.api = api; this.placed = placed; }

    public static QuestService create(API api) {
        var owner = main.getPlugin();
        var manager = new QuestService(owner.getDataFolder().toPath().resolve("quests"),api.data().files(),
                QuestRuntime::dispatchCommands, e -> Bukkit.getPluginManager().callEvent(e));
        manager.boardDebit = new BoardInventoryDebit(owner);
        manager.nativeRewards = new QuestPlayerRewards(owner,api);
        manager.inRegion = (player,region) -> api.area().regions().keys(player.getLocation()).contains(region);
        manager.onPlayerThread = (player,task) -> {
            if (TaskGroup.owns(player)) task.run();
            else if (TaskGroup.regionThreaded()) TaskGroup.of(owner,"quests").entity(player,task);   // Folia: never wait on another region
            else {
                try { Vystorm.vystorm_core.schedule.TaskGroup.of(owner,"quests").call(() -> { task.run(); return null; }).get(); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
                catch (java.util.concurrent.ExecutionException ex) { throw new IllegalStateException(ex.getCause()); }
            }
        };
        return manager;
    }
    public static void start(Plugin owner, API api) {
        service = api.quests() instanceof QuestService local ? local : null;
        var runtime = new QuestRuntime(api);
        runtime.observe(owner);
        marks = runtime.placed;
        owner.getServer().getPluginManager().registerEvents(marks,owner);
        TaskGroup group = api.tasks().of(owner,"quest-journals");
        tasks = group;
        // Folia: each chunk's marks are written on the thread of its region
        group.timer(600,600,() -> runtime.placed.flushAll(group));
        group.timer(20,20,() -> {
            QuestService journals = service;
            if (journals == null) return;
            // Folia: each journal ticks on its player's thread (at once on the main thread elsewhere)
            group.eachPlayer(p -> {
                try { journals.tick(p); }
                catch (RuntimeException failure) { owner.getLogger().warning("Quest journal for "+p.getUniqueId()+": "+failure); }
            });
            journals.flush();
            if (api.vault().isEconomyAvailable()) group.eachPlayer(p -> settleMoney(api,p));
        });
        api.placeholders().register(owner,"quests")
                .value("tracked",api.lang().core().ref("quest-placeholders.tracked"),p -> p == null ? "" : api.quests().tracked(p.getUniqueId()))
                .value("active",api.lang().core().ref("quest-placeholders.active"),p -> p == null ? 0 : api.quests().definitions().stream()
                        .filter(q -> api.quests().state(p.getUniqueId(),q.id()).status() == QuestState.Status.ACCEPTED).count());
    }
    /** Release the built-in registry even when a plugin installed a replacement manager. */
    public static void release(Plugin owner) {
        if (service != null) service.release(owner);
    }
    public static void stop() {
        try {
            if (tasks != null) tasks.close();
            if (marks != null) marks.flushAll();
            if (service != null) service.flush();
        } catch (RuntimeException failure) { Bukkit.getLogger().severe("Saving quest journals failed: " + failure); }
        finally { tasks = null; service = null; marks = null; }
    }
    private static void dispatchCommands(Player player, Quest q) {
        var reward = q.reward();

        for (String command : reward.commands()) {
            String line = command.replace("{player}",player.getName());
            if (TaskGroup.regionThreaded() && !TaskGroup.ownsGlobal()) {
                // Folia: console commands only run on the global region thread; the answer arrives a tick later
                TaskGroup.of(main.getPlugin(),"quests").console(line).whenComplete((ok,failed) -> {
                    if (failed != null || !Boolean.TRUE.equals(ok))
                        Bukkit.getLogger().warning("Quest command was not acknowledged: "+q.id()+(failed == null ? "" : " ("+failed+")"));
                });
                continue;
            }
            if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(),line))
                throw new IllegalStateException("Quest command was not acknowledged: "+q.id());
        }
    }
    private static void settleMoney(API api, Player player) {
        try {
            QuestService journals = service;
            if (journals == null) return;
            journals.settleMoney(player.getUniqueId(),amount -> api.vault().deposit(player,amount).successful());
        } catch (RuntimeException failure) {
            Bukkit.getLogger().severe("Quest payment for " + player.getUniqueId() + " needs review: " + failure);
        }
    }
    private void credit(Player p, String type, String target, int amount) {
        var quests = api.quests();
        quests.advance(p,type,target,amount);
        if (quests.rules().partyShare()) {
            for (var member : api.parties().nearbyMembers(p,32))
                if (!member.getUniqueId().equals(p.getUniqueId())) quests.advance(member,type,target,amount);
        }
    }
    void observe(Plugin owner) {
        var stages = api.priority().stages();
        stages.handle(owner,EntityDeathEvent.class,OBSERVE,e -> {
            Player killer = e.getEntity().getKiller();
            if (killer == null || api.quests() instanceof QuestService local && !local.watches("kill")) return;
            String target = e.getEntityType().name();
            var mob = api.mobs().service().flatMap(provider -> provider.byEntity(e.getEntity()));
            if (mob.isPresent()) target += "|level:" + mob.get().level() + "|tier:" + mob.get().tier().name();
            credit(killer,"kill",target,1);
        });
        stages.handle(owner,BlockBreakEvent.class,OBSERVE,e -> {
            // A plugin only asks here and reports the real work with a GatherEvent: counting both would count twice.
            if (e instanceof GatherProbe) return;
            String type = e.getBlock().getType().name();
            boolean ripe = e.getBlock().getBlockData() instanceof Ageable crop && crop.getAge() == crop.getMaximumAge();
            boolean natural = !placed.take(e.getBlock()) || ripe || !naturalOnly();
            credit(e.getPlayer(),"break",type,1);
            if (natural) credit(e.getPlayer(),"mine",type,1);
            if (ripe) credit(e.getPlayer(),"harvest",type,1);
        });
        stages.handle(owner,GatherEvent.class,OBSERVE,this::gathered);
        stages.handle(owner,PlayerHarvestBlockEvent.class,OBSERVE,e -> credit(e.getPlayer(),"harvest",e.getHarvestedBlock().getType().name(),1));
        stages.handle(owner,BlockPlaceEvent.class,OBSERVE,e -> {
            credit(e.getPlayer(),"place",e.getBlockPlaced().getType().name(),1);
            if (api.quests() instanceof QuestService local && local.mines(e.getBlockPlaced().getType())) placed.mark(e.getBlockPlaced());
        });
        stages.handle(owner,CraftItemEvent.class,OBSERVE,e -> {
            if (e.getWhoClicked() instanceof Player p && e.getAction() != InventoryAction.NOTHING && e.getCurrentItem() != null)
                credit(p,"craft",e.getCurrentItem().getType().name(),1);
        });
        stages.handle(owner,FurnaceExtractEvent.class,OBSERVE,e -> credit(e.getPlayer(),"smelt",e.getItemType().name(),e.getItemAmount()));
        stages.handle(owner,PlayerFishEvent.class,OBSERVE,e -> {
            if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH && e.getCaught() instanceof Item item)
                credit(e.getPlayer(),"fish",item.getItemStack().getType().name(),1);
        });
        stages.handle(owner,EntityBreedEvent.class,OBSERVE,e -> {
            if (e.getBreeder() instanceof Player p) credit(p,"breed",e.getEntityType().name(),1);
        });
        stages.handle(owner,PlayerInteractEntityEvent.class,OBSERVE,e -> {
            if (e.getHand() != EquipmentSlot.HAND) return;
            credit(e.getPlayer(),"talk",e.getRightClicked().getType().name(),1);
            credit(e.getPlayer(),"interact",e.getRightClicked().getType().name(),1);
        });
        stages.handle(owner,PlayerInteractEvent.class,OBSERVE,e -> {
            if (e.getHand() == EquipmentSlot.HAND && e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null)
                credit(e.getPlayer(),"interact",e.getClickedBlock().getType().name(),1);
        });
        stages.handle(owner,PlayerMoveEvent.class,OBSERVE,this::move);
        stages.handle(owner,PlayerJoinEvent.class,OBSERVE,e -> {
            if (service != null && service.nativeRewards != null) service.nativeRewards.reconnected(e.getPlayer());
        });
        stages.handle(owner,PlayerQuitEvent.class,OBSERVE,e -> {
            UUID id = e.getPlayer().getUniqueId();
            distance.remove(id);
            if (service != null) service.unload(id);
        });
    }
    private static boolean naturalOnly() { return CoreSwitches.on(CoreSwitches.Switch.NATURAL_MINING); }
    /** Work a plugin did for a player (timber, one-click harvest, fruit): the same objectives as the blocks by hand. */
    private void gathered(GatherEvent e) {
        String type = e.material().name();
        boolean harvest = e.kind() == GatherEvent.Kind.HARVEST;
        int natural = 0;
        for (Location at : e.blocks()) if (!placed.take(at) || harvest || !naturalOnly()) natural++;
        if (!e.blocks().isEmpty()) {
            credit(e.player(),"break",type,e.amount());
            if (natural > 0) credit(e.player(),"mine",type,natural);
        }
        if (harvest) credit(e.player(),"harvest",type,e.amount());
    }
    private void move(PlayerMoveEvent e) {
        var from = e.getFrom();
        var to = e.getTo();
        if (to == null || from.getWorld() != to.getWorld() || e instanceof PlayerTeleportEvent) return;
        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) return;
        var p = e.getPlayer();
        if (api.quests() instanceof QuestService local) {
            if (!local.watches("travel") && !local.watches("visit")) return;
            if (!local.rules().partyShare() && !local.hasMovement(p.getUniqueId())) return;
        }
        double blocksMoved = from.distance(to);
        if (api.quests() instanceof QuestService local) {
            local.travel(p,to.getWorld().getName(),blocksMoved);
            if (local.rules().partyShare()) for (Player member : api.parties().nearbyMembers(p,32))
                if (!member.getUniqueId().equals(p.getUniqueId())) local.travel(member,to.getWorld().getName(),blocksMoved);
        } else {
            double total = distance.getOrDefault(p.getUniqueId(),0d) + blocksMoved;
            int blocks = (int)total;
            distance.put(p.getUniqueId(), total-blocks);
            if (blocks > 0) credit(p,"travel",to.getWorld().getName(),blocks);
        }
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()) return;
        if (api.quests() instanceof QuestService local && !local.watches("visit")) return;
        var targets = new ArrayList<String>();
        targets.add(to.getWorld().getName() + ":" + to.getBlockX() + ":" + to.getBlockY() + ":" + to.getBlockZ());
        var regions = api.area().regions();
        var previous = regions.keys(from);
        regions.keys(to).stream().filter(key -> !previous.contains(key)).forEach(targets::add);
        credit(p,"visit",String.join("|",targets),1);
    }
}
