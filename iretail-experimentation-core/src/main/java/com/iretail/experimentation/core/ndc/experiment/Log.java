package com.iretail.experimentation.core.ndc.experiment;

import java.util.HashMap;
import java.util.Map;

/**
 * Logging for the experiment classes, on the JDK's {@link System.Logger}, so core needs no logging dependency. Messages
 * use {@code {}} placeholders, filled in order. Also a per-thread context map ({@link #mdcPut}, {@link #mdcGet}), for
 * the request id that decision records carry; a host sets {@code "req"} per request.
 */
public final class Log {

    private static final ThreadLocal<Map<String, String>> CONTEXT = ThreadLocal.withInitial(HashMap::new);

    private final System.Logger logger;

    private Log(String name) {
        this.logger = System.getLogger(name);
    }

    static Log of(Class<?> type) {
        return new Log(type.getName());
    }

    static Log of(String name) {
        return new Log(name);
    }

    boolean isInfoEnabled() {
        return logger.isLoggable(System.Logger.Level.INFO);
    }

    void info(String pattern, Object... args) {
        log(System.Logger.Level.INFO, pattern, args);
    }

    void warn(String pattern, Object... args) {
        log(System.Logger.Level.WARNING, pattern, args);
    }

    private void log(System.Logger.Level level, String pattern, Object... args) {
        if (logger.isLoggable(level)) {
            logger.log(level, format(pattern, args));
        }
    }

    static String format(String pattern, Object... args) {
        StringBuilder out = new StringBuilder();
        int from = 0;
        int arg = 0;
        int at;
        while ((at = pattern.indexOf("{}", from)) >= 0) {
            out.append(pattern, from, at);
            out.append(arg < args.length ? String.valueOf(args[arg]) : "{}");
            arg++;
            from = at + 2;
        }
        return out.append(pattern.substring(from)).toString();
    }

    /** Sets a context value for the current thread, e.g. {@code mdcPut("req", requestId)}. */
    public static void mdcPut(String key, String value) {
        CONTEXT.get().put(key, value);
    }

    /** Removes a context value for the current thread. */
    public static void mdcRemove(String key) {
        CONTEXT.get().remove(key);
    }

    /** The context value for the current thread, or null. */
    public static String mdcGet(String key) {
        return CONTEXT.get().get(key);
    }
}
