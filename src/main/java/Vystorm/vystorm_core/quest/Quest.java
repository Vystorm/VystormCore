package Vystorm.vystorm_core.quest;

import java.util.*;
import org.bukkit.Material;

/** Immutable provider definition. Targets are material/entity names, region keys or a provider value. */
public record Quest(String id, String title, List<Objective> objectives, Kind kind,
                    String prerequisite, long cooldownSeconds, Reward reward, int version, List<Stage> stages) {
    public enum Kind { ONCE, REPEATABLE, DAILY, WEEKLY }
    public record Objective(String type, String target, int amount) {
        public Objective {
            if (!Vystorm.vystorm_core.quest.internal.ObjectiveTypes.BUILTIN.contains(type) && !type.matches("[a-z0-9_-]+:[a-z0-9_-]+"))
                throw new IllegalArgumentException("Unknown objective type: " + type);
            if (target.isBlank() || amount < 1) throw new IllegalArgumentException("Invalid objective: " + type);
            if (type.equals("collect") || type.equals("deliver")) {
                try { Material.valueOf(target.toUpperCase(Locale.ROOT)); }
                catch (IllegalArgumentException ex) { throw new IllegalArgumentException("Expected an item material for " + type + ": " + target,ex); }
            }
        }
    }
    public record Reward(int experience, double money, Map<Material,Integer> items, List<String> commands) {
        public static final Reward EMPTY = new Reward(0, 0, Map.of(), List.of());
        public Reward {
            items = Map.copyOf(items);
            commands = List.copyOf(commands);
            if (experience < 0 || !Double.isFinite(money) || money < 0 ||
                    items.entrySet().stream().anyMatch(e -> !e.getKey().isItem() || e.getValue() < 1))
                throw new IllegalArgumentException("Invalid quest reward");
        }
    }
    /** Existing definitions are a single stage with a stable identity. */
    public Quest(String id,String title,List<Objective> objectives,Kind kind,String prerequisite,long cooldownSeconds,Reward reward) {
        this(id,title,objectives,kind,prerequisite,cooldownSeconds,reward,1,
                List.of(new Stage("main","","",false,objectives,objectives.size(),Conditions.NONE,0,false,"",List.of(),Map.of(),Reward.EMPTY)));
    }
    public record Conditions(String permission,int level,java.time.LocalTime from,java.time.LocalTime until,
                             String region,String previousQuest) {
        public static final Conditions NONE = new Conditions("",0,null,null,"","");
        public Conditions {
            Objects.requireNonNull(permission);
            Objects.requireNonNull(region);
            Objects.requireNonNull(previousQuest);
            if (level < 0 || (from == null) != (until == null)) throw new IllegalArgumentException("Invalid stage conditions");
        }
    }
    /** Edges point forward in declaration order. Outcome keys are zero-based objective indices. */
    public record Stage(String id,String text,String marker,boolean hidden,List<Objective> objectives,int required,
                        Conditions conditions,long seconds,boolean reset,String next,List<String> choices,
                        Map<Integer,String> outcomes,Reward reward) {
        public Stage {
            objectives = List.copyOf(objectives);
            choices = List.copyOf(choices);
            outcomes = Map.copyOf(outcomes);
            Objects.requireNonNull(text);
            Objects.requireNonNull(marker);
            Objects.requireNonNull(conditions);
            Objects.requireNonNull(reward);
            Objects.requireNonNull(next);
            if (!id.matches("[a-z0-9_-]+") || required < 1 || required > objectives.size() ||
                    seconds < 0 || seconds > Integer.MAX_VALUE || new HashSet<>(choices).size() != choices.size() ||
                    !choices.isEmpty() && (!next.isEmpty() || !outcomes.isEmpty()))
                throw new IllegalArgumentException("Invalid stage " + id);
            for (int i : outcomes.keySet()) if (i < 0 || i >= objectives.size())
                throw new IllegalArgumentException("Unknown outcome objective in " + id);
        }
    }
    public Stage stage(String stageId) {
        return stages.stream().filter(s -> s.id().equals(stageId)).findFirst().orElse(null);
    }
    public Quest {
        stages = List.copyOf(stages);
        if (version < 1 || stages.isEmpty() || !objectives.equals(stages.getFirst().objectives()))
            throw new IllegalArgumentException("Invalid first stage or version: " + id);
        var later = new HashSet<String>();
        for (Stage stage : stages.reversed()) {
            if ((!stage.next().isEmpty() && !later.contains(stage.next())) || !later.containsAll(stage.choices()) ||
                    !later.containsAll(stage.outcomes().values()) || !later.add(stage.id()))
                throw new IllegalArgumentException("Invalid stage edge or duplicate: " + stage.id());
        }
        objectives = List.copyOf(objectives);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(reward);
        Objects.requireNonNull(prerequisite);
        if (!id.matches("[a-z0-9_-]+:[a-z0-9_-]+") || title.isBlank() || objectives.isEmpty() || cooldownSeconds < 0)
            throw new IllegalArgumentException("Invalid quest: " + id);
    }
}
