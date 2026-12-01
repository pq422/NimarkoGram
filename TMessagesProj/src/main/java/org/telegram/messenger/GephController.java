package org.telegram.messenger;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.TimeUnit;

/** Minimal Geph5 relay wrapper based on Arena's armeabi-v7a launcher contract. */
public final class GephController {
    public static final String HOST = "127.0.0.1";
    public static final int PORT = 20850;
    private static final String PREFS = "nimarkogram_geph";
    private static final String KEY_ACCOUNT = "account_code";
    private static final String KEY_ENABLED = "engine_enabled";
    private static final Object LOCK = new Object();
    private static Process process;
    private static Context appContext;

    private GephController() {}

    public static String getAccount(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACCOUNT, "");
    }

    /** Accepts digits separated by spaces/dashes and Persian digits. */
    public static String normalizeAccount(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') out.append(c);
            else if (c >= '۰' && c <= '۹') out.append((char) ('0' + c - '۰'));
        }
        return out.length() >= 16 && out.length() <= 40 ? out.toString() : "";
    }

    public static void saveAccount(Context context, String account) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ACCOUNT, account).apply();
    }

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false);
    }

    private static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /** Restarts Geph after the app process is recreated if the user left it enabled. */
    public static void restoreIfEnabled(Context context) {
        final Context appContext = context.getApplicationContext();
        if (!isEnabled(appContext) || getAccount(appContext).length() < 16) return;
        new Thread(() -> {
            try {
                start(appContext);
            } catch (Exception ignored) {
                // Keep the preference enabled so a later app launch can retry.
            }
        }, "geph5-auto-start").start();
    }

    public static boolean isRunning() {
        synchronized (LOCK) {
            if (process == null) return false;
            try {
                process.exitValue();
                process = null;
                return false;
            } catch (IllegalThreadStateException ignored) {
                return true;
            }
        }
    }

    public static void stop() {
        if (appContext != null) setEnabled(appContext, false);
        synchronized (LOCK) {
            if (process == null) return;
            try { process.getOutputStream().close(); } catch (Exception ignored) {}
            process.destroy();
            try {
                if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (Exception ignored) {}
            process = null;
        }
    }

    public static void start(Context context) throws Exception {
        if (!supportsArmV7()) throw new IllegalStateException("This Geph engine is built for armeabi-v7a");
        appContext = context.getApplicationContext();
        String account = getAccount(context);
        if (account.length() < 16) throw new IllegalStateException("Enter a valid Geph account code first");
        synchronized (LOCK) {
            if (isRunning()) return;
            File engine = new File(context.getApplicationInfo().nativeLibraryDir, "libgeph5.so");
            if (!engine.isFile()) throw new IllegalStateException("Geph5 engine is not packaged for this ABI");
            File stateDir = new File(context.getFilesDir(), "geph5");
            if (!stateDir.exists() && !stateDir.mkdirs()) throw new IllegalStateException("Cannot create Geph state directory");
            ProcessBuilder builder = new ProcessBuilder(
                    engine.getAbsolutePath(),
                    "--socks5-listen", HOST + ":" + PORT,
                    "--state-dir", stateDir.getAbsolutePath(),
                    "--region", "auto",
                    "--country-hint", "IR"
            );
            builder.directory(stateDir);
            builder.redirectErrorStream(true);
            builder.environment().put("ARENA_GEPH5_SECRET", account);
            builder.environment().put("HOME", stateDir.getAbsolutePath());
            process = builder.start();
            Thread logDrain = new Thread(() -> {
                try { while (process != null && process.getInputStream().read() != -1) {} }
                catch (Exception ignored) {}
            }, "geph5-log");
            logDrain.setDaemon(true);
            logDrain.start();
        }
        long deadline = System.currentTimeMillis() + 20000L;
        while (System.currentTimeMillis() < deadline) {
            if (canConnect()) {
                setEnabled(context, true);
                return;
            }
            if (!isRunning()) throw new IllegalStateException("Geph5 exited while starting");
            Thread.sleep(200L);
        }
        stopProcessOnly();
        throw new IllegalStateException("Geph5 SOCKS5 did not open on 127.0.0.1:20850");
    }

    private static void stopProcessOnly() {
        synchronized (LOCK) {
            if (process == null) return;
            try { process.getOutputStream().close(); } catch (Exception ignored) {}
            process.destroy();
            try {
                if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly();
            } catch (Exception ignored) {}
            process = null;
        }
    }

    private static boolean supportsArmV7() {
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("armeabi-v7a".equals(abi)) return true;
        }
        return false;
    }

    private static boolean canConnect() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, PORT), 300);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
