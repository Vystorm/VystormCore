package Vystorm.vystorm_core.quest;

import java.util.List;

public record QuestState(Status status, List<Integer> progress, long completedAt, String stageId, int version, long deadline, List<String> choices) {
    public QuestState(Status status,List<Integer> progress,long completedAt) {
        this(status,progress,completedAt,"main",1,0,List.of());
    }
    public enum Status { UNAVAILABLE, OFFERED, ACCEPTED, COMPLETED, COOLDOWN, PARKED, FAILED }
    public QuestState { progress = List.copyOf(progress); choices = List.copyOf(choices); }
}
