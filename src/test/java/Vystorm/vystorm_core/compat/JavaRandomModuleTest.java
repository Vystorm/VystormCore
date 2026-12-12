package Vystorm.vystorm_core.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * T-504: the default generator lives in the module jdk.random on Java 21. Paper's launcher class loader does not see
 * it, so a lookup by name throws there and Core did not enable. A unit test cannot show that (the module is visible
 * here), therefore the sources must not use these lookups at all.
 */
class JavaRandomModuleTest {
    private static final Pattern LOOKUP = Pattern.compile("\\bRandomGenerator\\s*\\.\\s*(getDefault|of)\\s*\\(|\\bRandomGeneratorFactory\\b");

    @Test void sourcesNeverLookUpAGeneratorByName() throws IOException {
        List<String> hits = new ArrayList<>();
        int files = 0;
        for (String root : List.of("src/main/java", "src/adapters/java")) {
            try (var walk = Files.walk(Path.of(root))) {
                for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                    files++;
                    int line = 0;
                    for (String text : Files.readAllLines(file)) {
                        line++;
                        int comment = text.indexOf("//");
                        if (LOOKUP.matcher(comment < 0 ? text : text.substring(0, comment)).find()) hits.add(file + ":" + line);
                    }
                }
            }
        }
        assertEquals(true, files > 100, "sources not found, only " + files);
        assertEquals(List.of(), hits);
    }
}
