package Vystorm.vystorm_core.model;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Server events for models: hits on {@code hit_*} boxes go to the mob, damage and melee play {@code hurt} and
 * {@code attack}, death plays {@code death}; entity loads sweep stray bones and rebuild models on tagged mobs, unloads
 * take the bones away. Server thread only.
 */
final class ModelListener implements Listener {
    private final ModelRuntime runtime;

    private ModelListener(ModelRuntime runtime) { this.runtime = runtime; }

    static void register(Plugin core, ModelRuntime runtime) {
        ModelListener listener = new ModelListener(runtime);
        Bukkit.getPluginManager().registerEvents(listener, core);
        EventStages stages = EventStages.shared();
        stages.handle(core, EntityDamageByEntityEvent.class, EventStage.ACT, listener::forwardHit);
        stages.handle(core, EntityDamageEvent.class, EventStage.OBSERVE, listener::damaged);
        stages.handle(core, EntityDeathEvent.class, EventStage.OBSERVE, listener::died);
        for (World world : Bukkit.getWorlds()) listener.sweep(world.getEntities());
    }

    /** A hit on an interaction box of a model counts as a hit on the mob. */
    void forwardHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Interaction box)) return;
        UUID owner = EntityModelRenderer.owner(box);
        if (owner == null) return;
        event.setCancelled(true);
        ModelInstance instance = runtime.of(owner);
        if (instance == null || instance.hitbox().isDead()) return;
        Entity damager = event.getDamager();
        if (damager.getUniqueId().equals(owner)) return;
        if (damager instanceof Player player) player.attack(instance.hitbox());
        else instance.hitbox().damage(event.getDamage(), damager);
    }

    void damaged(EntityDamageEvent event) {
        if (event.isCancelled()) return;
        ModelInstance instance = runtime.of(event.getEntity().getUniqueId());
        if (instance != null) runtime.hurt(instance);
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            ModelInstance attacker = runtime.of(byEntity.getDamager().getUniqueId());
            if (attacker != null) runtime.meleeAttack(attacker);
        }
    }

    void died(EntityDeathEvent event) {
        ModelInstance instance = runtime.of(event.getEntity().getUniqueId());
        if (instance != null) runtime.death(instance);
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent event) { sweep(event.getEntities()); }

    @EventHandler
    public void onUnload(EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) {
            ModelInstance instance = runtime.of(entity.getUniqueId());
            if (instance != null) runtime.remove(instance);
        }
    }

    void sweep(List<Entity> entities) {
        List<ModelSweep.BoneEntity> bones = new ArrayList<>();
        List<ModelSweep.HitboxEntity> hitboxes = new ArrayList<>();
        java.util.Map<UUID, Entity> byId = new java.util.HashMap<>();
        for (Entity entity : entities) {
            UUID owner = EntityModelRenderer.owner(entity);
            if (owner != null) { bones.add(new ModelSweep.BoneEntity(entity.getUniqueId(), owner)); byId.put(entity.getUniqueId(), entity); continue; }
            if (!(entity instanceof LivingEntity living)) continue;
            String id = living.getPersistentDataContainer().get(Models.MODEL, PersistentDataType.STRING);
            if (id == null) continue;
            hitboxes.add(new ModelSweep.HitboxEntity(entity.getUniqueId(), id, living.isValid() && !living.isDead()));
            byId.put(entity.getUniqueId(), entity);
        }
        if (bones.isEmpty() && hitboxes.isEmpty()) return;
        ModelSweep.Plan plan = ModelSweep.plan(bones, hitboxes, id -> runtime.of(id) != null, id -> {
            for (ModelInstance instance : runtime.instances()) if (EntityModelRenderer.known(instance, id)) return true;
            return false;
        });
        for (UUID id : plan.removeBones()) byId.get(id).remove();
        for (UUID id : plan.rebuild()) if (byId.get(id) instanceof LivingEntity living) Models.rebuild(living);
    }
}
