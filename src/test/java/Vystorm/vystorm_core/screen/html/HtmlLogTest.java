package Vystorm.vystorm_core.screen.html;

import Vystorm.vystorm_core.screen.html.internal.HtmlAssets;
import Vystorm.vystorm_core.screen.html.internal.HtmlLog;
import Vystorm.vystorm_core.screen.html.internal.HtmlRenderer;
import com.openhtmltopdf.util.XRLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** The renderer's own messages (timings, matcher sizes) must not reach the server console; real problems still do. */
class HtmlLogTest {
    @TempDir Path data;

    private static List<LogRecord> capture(Logger logger) {
        List<LogRecord> records = new ArrayList<>();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        return records;
    }

    @Test
    void infoIsDroppedWarningIsForwarded() {
        Logger logger = Logger.getLogger("html-log-test-" + System.nanoTime());
        List<LogRecord> records = capture(logger);
        HtmlLog log = new HtmlLog(logger);

        log.log("com.openhtmltopdf.load", Level.INFO, "TIME: parse stylesheets 52ms");
        log.log("com.openhtmltopdf.match", Level.INFO, "Matcher created with 166 selectors");
        log.log("com.openhtmltopdf.css-parse", Level.WARNING, "bad css");
        log.log("com.openhtmltopdf.render", Level.SEVERE, "broken", new IllegalStateException("x"));

        assertEquals(2, records.size());
        assertEquals(Level.WARNING, records.get(0).getLevel());
        assertTrue(records.get(0).getMessage().contains("bad css"));
        assertEquals(Level.SEVERE, records.get(1).getLevel());
        assertNotNull(records.get(1).getThrown());
    }

    @Test
    void renderWritesNothingToStandardError() throws Exception {
        PrintStream old = System.err;
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err, true));
        try {
            new HtmlRenderer().render("<html><head><style>p{color:red}</style></head><body><p>Hi</p></body></html>", "",
                    HtmlAssets.of(getClass().getClassLoader(), data), 256, HtmlRenderer.Limits.DEFAULT);
        } finally {
            System.setErr(old);
        }
        assertInstanceOf(HtmlLog.class, XRLog.getLoggerImpl());
        assertFalse(err.toString().contains("openhtmltopdf"), err.toString());
    }
}
