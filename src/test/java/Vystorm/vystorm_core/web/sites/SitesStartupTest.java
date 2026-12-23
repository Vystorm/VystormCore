package Vystorm.vystorm_core.web.sites;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** The website handover starts on its own, not inside the screens startup (a screens failure must not turn it off). */
class SitesStartupTest {
    @Test
    void handoverStartsOutsideScreens() throws Exception {
        String main = Files.readString(Path.of("src/main/java/Vystorm/vystorm_core/main.java"));
        int screens = main.indexOf("void startScreens(");
        assertTrue(screens > 0);
        int end = main.indexOf("\n    }\n", screens);
        String body = main.substring(screens, end);
        assertFalse(body.contains("SitesRuntime.enable"), "SitesRuntime.enable is inside startScreens");
        assertTrue(main.contains("start(\"Website handover\""), "own start(...) step");
    }
}
