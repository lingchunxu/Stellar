package roro.stellar.server.util;

import android.util.Log;

/**
 * JNI bridge to the Rust log core (rust/stellar-log).
 *
 * The native library is packaged as libstellar_log.so. The server process is
 * started through app_process, so java.library.path does not point at the
 * manager APK's native library directory; callers pass the absolute library
 * path to {@link #load(String)} once the manager ApplicationInfo is available.
 */
public final class NativeLog {
    private static final String TAG = "StellarNativeLog";

    private NativeLog() {}

    public static boolean load(String absolutePath) {
        try {
            System.load(absolutePath);
            return true;
        } catch (Throwable tr) {
            Log.w(TAG, "Failed to load Rust log core: " + absolutePath, tr);
            return false;
        }
    }

    /** Adds a record; returns the formatted line when it meets the report level. */
    public static native String add(int level, String tag, String message, long nowMs);

    public static native void configure(int retentionHours, int reportLevel, int maxEntries);

    public static native String[] getLogs();

    public static native String[] getLogsSince(long sinceMs);

    public static native void clear();

    public static native void prune(long nowMs);
}
