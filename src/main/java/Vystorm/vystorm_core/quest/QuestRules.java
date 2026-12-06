package Vystorm.vystorm_core.quest;

import java.time.*;
import java.time.temporal.TemporalAdjusters;

public record QuestRules(int limit, int dailySlots, int weeklySlots, boolean personal,
                         ZoneId zone, LocalTime reset, boolean rerolls, boolean partyShare) {
    public static final QuestRules DEFAULT = new QuestRules(5, 2, 1, true, ZoneOffset.UTC, LocalTime.MIDNIGHT, true, false);
    public QuestRules {
        java.util.Objects.requireNonNull(zone);
        java.util.Objects.requireNonNull(reset);
        if (limit < 1 || dailySlots < 0 || weeklySlots < 0) throw new IllegalArgumentException("Invalid quest limits");
    }
    public LocalDate period(Instant now, Quest.Kind kind) {
        var local = now.atZone(zone);
        var date = local.toLocalDate();
        if (now.isBefore(date.atTime(reset).atZone(zone).toInstant())) date = date.minusDays(1);
        return kind == Quest.Kind.WEEKLY ? date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : date;
    }
}
