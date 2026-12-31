package Vystorm.vystorm_core.screen.html.internal;

import com.openhtmltopdf.util.Diagnostic;
import com.openhtmltopdf.util.XRLog;
import com.openhtmltopdf.util.XRLogger;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Logger for the HTML renderer. Without it the renderer prints every timing and selector count to standard error,
 * which the server console shows as warnings. Only warnings and errors are passed on.
 */
public final class HtmlLog implements XRLogger {
    private final Logger target;

    public HtmlLog(Logger target) {
        this.target = target;
    }

    /** Installs the logger for the whole renderer; safe to call more than once. */
    public static void install(Logger target) {
        if (!(XRLog.getLoggerImpl() instanceof HtmlLog)) XRLog.setLoggerImpl(new HtmlLog(target));
    }

    private static boolean shown(Level level) {
        return level != null && level.intValue() >= Level.WARNING.intValue();
    }

    @Override public void log(String where, Level level, String msg) {
        if (shown(level)) target.log(level, "[HTML] " + msg);
    }

    @Override public void log(String where, Level level, String msg, Throwable th) {
        if (shown(level)) target.log(level, "[HTML] " + msg, th);
    }

    @Override public void setLevel(String logger, Level level) {
    }

    @Override public boolean isLogLevelEnabled(Diagnostic diagnostic) {
        return shown(diagnostic.getLevel());
    }
}
