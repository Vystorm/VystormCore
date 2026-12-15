package Vystorm.vystorm_core.model;

import Vystorm.vystorm_core.model.internal.HitboxFlags;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Core's own backend: one item display per bone riding the mob (non-persistent, tagged {@code vystorm_core:model_bone}
 * with the mob's id), an interaction entity per {@code hit_*} bone that follows the mob. Bones of players without
 * Core's pack are hidden for them and the mob is shown to them ({@link HitboxFlags}). Server thread only.
 *
 * @since 0.75.0
 */
public final class EntityModelRenderer implements ModelRenderer {
    public static final NamespacedKey BONE = new NamespacedKey("vystorm_core", "model_bone");
    /**
     * The client turns every item display's item 180 degrees around Y before it draws the item model. This right rotation
     * cancels it; without it each bone's cubes show turned around the bone pivot (X and Z mirrored), so a leg that leaves
     * the body sideways points back into it and its lower segment points up.
     */
    static final Quaternionf ITEM_TURN = new Quaternionf().rotationY((float) Math.PI);

    /** What one model shows. */
    static final class Shown {
        final Map<String, ItemDisplay> displays = new LinkedHashMap<>();
        final Map<String, Interaction> hits = new LinkedHashMap<>();
        final Map<String, ItemStack> items = new LinkedHashMap<>();
    }

    private final Plugin core;
    private BiConsumer<String, Throwable> log = (m, e) -> {};
    private boolean flagsWarned;

    /** Needs Minecraft 1.21.4+ ({@code item_model}); older servers never show bones ({@link ModelRuntime}). */
    public EntityModelRenderer(Plugin core) {
        this.core = core;
    }

    public void log(BiConsumer<String, Throwable> log) { this.log = log; }

    static Shown shown(ModelInstance instance) {
        Object state = instance.rendererState();
        return state instanceof Shown s ? s : null;
    }

    /** The mob a bone entity belongs to, or null for any other entity. */
    public static UUID owner(Entity entity) {
        String value = entity.getPersistentDataContainer().get(BONE, PersistentDataType.STRING);
        if (value == null) return null;
        try { return UUID.fromString(value); } catch (IllegalArgumentException broken) { return new UUID(0, 0); }
    }

    /** True when the entity is one this renderer shows right now. */
    public static boolean known(ModelInstance instance, UUID entity) {
        Shown shown = shown(instance);
        if (shown == null) return false;
        for (Entity e : shown.displays.values()) if (e.getUniqueId().equals(entity)) return true;
        for (Entity e : shown.hits.values()) if (e.getUniqueId().equals(entity)) return true;
        return false;
    }

    @Override public void spawn(ModelInstance instance) {
        LivingEntity hitbox = instance.hitbox();
        Location at = hitbox.getLocation();
        at.setYaw(0);
        at.setPitch(0);
        Shown shown = new Shown();
        instance.rendererState(shown);
        String owner = hitbox.getUniqueId().toString();
        float scale = instance.options().scale();
        float reach = reach(instance.model()) * scale;
        Map<String, BonePose> start = AnimationSampler.sample(instance.model(), List.of(), hitbox.getLocation().getYaw());
        for (BakedBone bone : instance.model().bones()) {
            if (bone.hitBone()) {
                Interaction hit = at.getWorld().spawn(at, Interaction.class, i -> {
                    i.setPersistent(false);
                    i.setInteractionWidth(Math.max(bone.hitSize().x, bone.hitSize().z) * scale);
                    i.setInteractionHeight(bone.hitSize().y * scale);
                    i.setResponsive(true);
                    i.getPersistentDataContainer().set(BONE, PersistentDataType.STRING, owner);
                });
                shown.hits.put(bone.name(), hit);
                continue;
            }
            if (bone.assetKey() == null) continue;
            ItemStack item = item(bone.assetKey());
            shown.items.put(bone.name(), item);
            BonePose pose = start.get(bone.name());
            ItemDisplay display = at.getWorld().spawn(at, ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.getPersistentDataContainer().set(BONE, PersistentDataType.STRING, owner);
                d.setItemStack(hidden(instance, bone.name()) ? null : item);
                d.setDisplayWidth(reach * 2);
                d.setDisplayHeight(reach * 2);
                if (bone.glow()) d.setBrightness(new Display.Brightness(15, 15));
                if (pose != null) d.setTransformation(transformation(pose, scale, new Vector3f()));
                d.setInterpolationDuration(ModelRuntime.INTERPOLATION);
            });
            shown.displays.put(bone.name(), display);
            hitbox.addPassenger(display);
            for (UUID viewer : instance.vanillaViewers()) {
                Player player = Bukkit.getPlayer(viewer);
                if (player != null) player.hideEntity(core, display);
            }
        }
    }

    @Override public void update(ModelInstance instance, Map<String, BonePose> changed, int interpolationTicks) {
        Shown shown = shown(instance);
        if (shown == null) return;
        LivingEntity hitbox = instance.hitbox();
        Location base = hitbox.getLocation();
        Vector3f offset = new Vector3f();
        for (ItemDisplay display : shown.displays.values()) {
            if (!display.isValid()) continue;
            if (display.getVehicle() == null) hitbox.addPassenger(display);
            Location at = display.getLocation();
            offset.set((float) (at.getX() - base.getX()), (float) (at.getY() - base.getY()), (float) (at.getZ() - base.getZ()));
            break;
        }
        for (Map.Entry<String, BonePose> e : changed.entrySet()) {
            ItemDisplay display = shown.displays.get(e.getKey());
            if (display != null) {
                display.setTransformation(new Transformation(new Vector3f(e.getValue().translation()).sub(offset),
                        e.getValue().rotation(), e.getValue().scale(), new Quaternionf(ITEM_TURN)));
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(interpolationTicks);
                continue;
            }
            Interaction hit = shown.hits.get(e.getKey());
            if (hit != null) {
                Vector3f t = e.getValue().translation();
                Vystorm.vystorm_core.compat.PlatformCompat.teleport(hit, base.clone().add(t.x, t.y - hit.getInteractionHeight() / 2, t.z), org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
            }
        }
    }

    @Override public void remove(ModelInstance instance) {
        Shown shown = shown(instance);
        if (shown == null) return;
        shown.displays.values().forEach(Entity::remove);
        shown.hits.values().forEach(Entity::remove);
        instance.rendererState(null);
    }

    @Override public void viewerChanged(ModelInstance instance, Player viewer, boolean hasPack) {
        Shown shown = shown(instance);
        if (shown != null) for (ItemDisplay display : shown.displays.values()) {
            if (hasPack) viewer.showEntity(core, display); else viewer.hideEntity(core, display);
        }
        if (!instance.options().hideHitbox()) return;
        HitboxFlags flags = HitboxFlags.get();
        if (flags == null) {
            if (!flagsWarned) { flagsWarned = true; log.accept("Players without Core's resource pack cannot be shown the vanilla mob under a model on this server; they see it invisible", null); }
            return;
        }
        try { flags.send(viewer, instance.hitbox(), hasPack); }
        catch (ReflectiveOperationException | RuntimeException failed) { log.accept("Could not show the vanilla mob to " + viewer.getName(), failed); }
    }

    @Override public void boneVisible(ModelInstance instance, String bone, boolean visible) {
        Shown shown = shown(instance);
        if (shown == null) return;
        for (Map.Entry<String, ItemDisplay> e : shown.displays.entrySet()) {
            if (!e.getKey().equals(bone) && !e.getKey().startsWith(bone + "#")) continue;
            e.getValue().setItemStack(hidden(instance, e.getKey()) ? null : shown.items.get(e.getKey()));
        }
    }

    @Override public void flash(ModelInstance instance, boolean on) {
        Shown shown = shown(instance);
        if (shown == null) return;
        for (ItemDisplay display : shown.displays.values()) {
            display.setGlowColorOverride(on ? Color.RED : null);
            display.setGlowing(on);
        }
    }

    private static boolean hidden(ModelInstance instance, String bone) {
        int hash = bone.indexOf('#');
        String own = hash < 0 ? bone : bone.substring(0, hash);
        return instance.hiddenBones().contains(own);
    }

    static Transformation transformation(BonePose pose, float scale, Vector3f offset) {
        return new Transformation(new Vector3f(pose.translation()).mul(scale).sub(offset), pose.rotation(), new Vector3f(pose.scale()).mul(scale), new Quaternionf(ITEM_TURN));
    }

    /** Blocks from the feet to the farthest bone, plus one block: the display's culling box. */
    static float reach(BakedModel model) {
        float max = Math.max(model.source().hitboxWidth(), model.source().hitboxHeight());
        for (BakedBone bone : model.bones()) max = Math.max(max, bone.pivot().length() / 16f);
        return max + 1;
    }

    private ItemStack item(String assetKey) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        try {
            ItemMeta.class.getMethod("setItemModel", NamespacedKey.class).invoke(meta, NamespacedKey.fromString(assetKey));
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            // no item_model before 1.21.4; the runtime spawns no bones there
            return item;
        }
        item.setItemMeta(meta);
        return item;
    }
}
