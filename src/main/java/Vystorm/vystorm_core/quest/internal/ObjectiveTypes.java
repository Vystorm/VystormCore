package Vystorm.vystorm_core.quest.internal;

import java.util.Set;

public final class ObjectiveTypes {
    private ObjectiveTypes() {}
    public static final Set<String> BUILTIN = Set.of("kill","break","mine","place","craft","smelt","fish","breed",
            "harvest","collect","deliver","travel","visit","talk","interact","custom");
}
