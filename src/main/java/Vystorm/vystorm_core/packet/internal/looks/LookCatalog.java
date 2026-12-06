package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.packet.PacketViewInterface;
import Vystorm.vystorm_core.packet.looks.LookFamily;
import Vystorm.vystorm_core.packet.looks.LookShape;
import java.lang.reflect.Method;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

/** Enumerate the live registry only after the packet view has passed its server self-test. */
final class LookCatalog {
    private LookCatalog() {}

    /** Shape carrier types in hand-out order, each with the vanilla type its real blocks are shown as (null: itself). */
    record CarrierType(LookShape shape, String type, String standIn) {}
    static final List<CarrierType> CARRIERS = List.of(
            new CarrierType(LookShape.SLAB, "petrified_oak_slab", "oak_slab"),
            new CarrierType(LookShape.SLAB, "waxed_cut_copper_slab", "cut_copper_slab"),
            new CarrierType(LookShape.SLAB, "waxed_exposed_cut_copper_slab", "exposed_cut_copper_slab"),
            new CarrierType(LookShape.SLAB, "waxed_weathered_cut_copper_slab", "weathered_cut_copper_slab"),
            new CarrierType(LookShape.SLAB, "waxed_oxidized_cut_copper_slab", "oxidized_cut_copper_slab"),
            new CarrierType(LookShape.STAIRS, "waxed_cut_copper_stairs", "cut_copper_stairs"),
            new CarrierType(LookShape.STAIRS, "waxed_exposed_cut_copper_stairs", "exposed_cut_copper_stairs"),
            new CarrierType(LookShape.STAIRS, "waxed_weathered_cut_copper_stairs", "weathered_cut_copper_stairs"),
            new CarrierType(LookShape.STAIRS, "waxed_oxidized_cut_copper_stairs", "oxidized_cut_copper_stairs"),
            new CarrierType(LookShape.WALL, "end_stone_brick_wall", null),
            new CarrierType(LookShape.WALL, "red_nether_brick_wall", null),
            new CarrierType(LookShape.WALL, "prismarine_wall", null));

    /** Whether a block type (without namespace) is a shape carrier; single-state claims leave these types alone. */
    static boolean shapeCarrier(String type) {
        for (CarrierType c : CARRIERS) if (c.type().equals(type)) return true;
        return false;
    }

    static LookFamily family(String name) {
        if (name.equals("note_block")) return LookFamily.NOTE_BLOCK;
        if (name.equals("tripwire")) return LookFamily.TRIPWIRE;
        if (name.equals("mushroom_stem") || name.equals("red_mushroom_block") || name.equals("brown_mushroom_block")) return LookFamily.MUSHROOM;
        if (name.endsWith("_leaves")) return LookFamily.LEAVES;
        if (name.startsWith("waxed_") && !name.endsWith("_chest")) return LookFamily.WAXED_COPPER;
        if (name.startsWith("infested_")) return LookFamily.STONE;
        return null;
    }

    private record Reflection(Method state, Method from, Method block, Method definition, Method possible) {
        static Reflection open() throws ReflectiveOperationException {
            Class<?> craft = Bukkit.createBlockData(Material.STONE).getClass();
            while (!craft.getSimpleName().equals("CraftBlockData")) craft = craft.getSuperclass();
            Method state = craft.getMethod("getState");
            Method from = stateToData(craft, state.getReturnType());
            Method block = state.getReturnType().getMethod("getBlock");
            Method definition = block.getReturnType().getMethod("getStateDefinition");
            Method possible = definition.getReturnType().getMethod("getPossibleStates");
            return new Reflection(state, from, block, definition, possible);
        }
        List<BlockData> states(Material m) throws ReflectiveOperationException {
            List<BlockData> out = new ArrayList<>();
            Object type = block.invoke(state.invoke(m.createBlockData()));
            for (Object nms : (Iterable<?>) possible.invoke(definition.invoke(type))) out.add((BlockData) from.invoke(null, nms));
            return out;
        }
    }

    static List<LookPool.State> build(PacketViewInterface view) {
        List<LookPool.State> result = new ArrayList<>();
        try {
            Reflection r = Reflection.open();
            for (Material m : Material.values()) {
                String name = m.name().toLowerCase(Locale.ROOT);
                LookFamily family = family(name);
                if (family == null || m.isLegacy() || !m.isBlock()) continue;
                String standard = m.createBlockData().getAsString();
                for (BlockData data : r.states(m)) {
                    String text = data.getAsString();
                    String fallback = fallback(family, text, standard);
                    int id = view.wireId(data);
                    result.add(new LookPool.State(family, text, id,
                            fallback.equals(text) ? id : view.wireId(Bukkit.createBlockData(fallback))));
                }
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot enumerate block looks", e); }
        return result;
    }

    /** Every state of a block type (server thread). */
    static List<BlockData> states(Material m) {
        try { return Reflection.open().states(m); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot enumerate states of " + m, e); }
    }

    /** The shape carrier types this server has, every state with the wire id of its stand-in. */
    static List<LookPool.Carrier> shapes(PacketViewInterface view) {
        List<LookPool.Carrier> result = new ArrayList<>();
        try {
            Reflection r = Reflection.open();
            for (CarrierType c : CARRIERS) {
                Material m = Material.matchMaterial("minecraft:" + c.type());
                Material standIn = c.standIn() == null ? null : Material.matchMaterial("minecraft:" + c.standIn());
                if (m == null || !m.isBlock() || (c.standIn() != null && standIn == null)) continue;
                Map<String, int[]> states = new TreeMap<>();
                for (BlockData data : r.states(m)) {
                    String text = data.getAsString();
                    int id = view.wireId(data);
                    int shown = standIn == null ? id : view.wireId(Bukkit.createBlockData(standInState(text, c.standIn())));
                    states.put(properties(text), new int[] {id, shown});
                }
                result.add(new LookPool.Carrier(c.shape(), "minecraft:" + c.type(), states));
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("Cannot enumerate shape carriers", e); }
        return result;
    }

    static String standInState(String text, String standIn) {
        int open = text.indexOf('[');
        return "minecraft:" + standIn + (open < 0 ? "" : text.substring(open));
    }

    /** {@code facing=east,half=bottom} of {@code minecraft:x[facing=east,half=bottom]}; empty without properties. */
    static String properties(String text) {
        int open = text.indexOf('[');
        return open < 0 ? "" : text.substring(open + 1, text.length() - 1);
    }

    /** Spigot names the NMS-state factory {@code fromData}, Paper/Purpur {@code createData}; else any static factory. */
    static Method stateToData(Class<?> craft, Class<?> nmsState) throws NoSuchMethodException {
        for (String name : new String[] {"fromData", "createData"}) {
            try { return craft.getMethod(name, nmsState); } catch (NoSuchMethodException ignored) { }
        }
        for (Method m : craft.getMethods())
            if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == nmsState && craft.isAssignableFrom(m.getReturnType())) return m;
        throw new NoSuchMethodException(craft.getName() + " has no static factory from " + nmsState.getName());
    }

    // Huge mushroom features generate caps with no bottom face and at most one face
    // on each horizontal axis. Stems retain their four sides and bare ends.
    private static boolean naturalMushroom(String text) {
        if (text.contains("down=true")) return false;
        if (text.startsWith("minecraft:mushroom_stem")) return text.contains("up=false")
                && text.contains("east=true") && text.contains("west=true")
                && text.contains("north=true") && text.contains("south=true");
        if (text.startsWith("minecraft:brown_mushroom_block") && text.contains("up=false")) return false;
        return !(text.contains("east=true") && text.contains("west=true"))
                && !(text.contains("north=true") && text.contains("south=true"));
    }

    static String fallback(LookFamily family, String text, String standard) {
        return switch (family) {
            case NOTE_BLOCK -> standard;
            // Tripwire shows attached + its four connections; only powered/disarmed are invisible.
            case TRIPWIRE -> text.replace("disarmed=true", "disarmed=false").replace("powered=true", "powered=false");
            case LEAVES -> text.replaceAll("distance=[0-9]+", "distance=7");
            case MUSHROOM -> naturalMushroom(text) ? text : standard;
            // One state per waxed type; keep its direction, oxidation and shape on real blocks.
            case WAXED_COPPER -> text.equals(standard) ? text.replace("minecraft:waxed_", "minecraft:") : text;
            // Infested blocks look exactly like their plain twin (deepslate keeps its axis).
            case STONE -> text.replace("minecraft:infested_", "minecraft:");
        };
    }
}
