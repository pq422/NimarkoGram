package org.telegram.messenger;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.TimeUnit;

/** Geph5 wrapper using the official YAML client configuration contract. */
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

    /** Accepts the opaque Geph account secret, including letters and punctuation. */
    public static String normalizeAccount(String value) {
        if (value == null) return "";
        String normalized = value.trim().replaceAll("\\s+", "");
        return normalized.length() >= 8 && normalized.length() <= 256 ? normalized : "";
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
        if (!isEnabled(appContext) || getAccount(appContext).length() < 8) return;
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
        if (account.length() < 8) throw new IllegalStateException("Enter a valid Geph account code first");
        synchronized (LOCK) {
            if (isRunning()) return;
            File engine = new File(context.getApplicationInfo().nativeLibraryDir, "libgeph5.so");
            if (!engine.isFile()) throw new IllegalStateException("Geph5 engine is not packaged for this ABI");
            File stateDir = new File(context.getFilesDir(), "geph5");
            if (!stateDir.exists() && !stateDir.mkdirs()) throw new IllegalStateException("Cannot create Geph state directory");
            File configFile = new File(stateDir, "config.yml");
            File logFile = new File(stateDir, "geph5.log");
            String escapedAccount = account.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "").replace("\r", "");
            String config = "socks5_listen: \"" + HOST + ":" + PORT + "\"\n"
                    + "http_proxy_listen: null\n"
                    + "pac_listen: null\n"
                    + "control_listen: null\n"
                    + "exit_constraint: auto\n"
                    + "passthrough_china: false\n"
                    + "vpn: false\n"
                    + "cache: \"" + stateDir.getAbsolutePath().replace("\\", "\\\\") + "\"\n"
                    + "broker:\n"
                    + "  direct: \"https://broker.geph.io/\"\n"
                    + "broker_keys:\n"
                    + "  master: \"88c1d2d4197bed815b01a22cadfc6c35aa246dddb553682037a118aebfaa3954\"\n"
                    + "  mizaru_free: \"0558216cbab7a9c46f298f4c26e171add9af87d0694988b8a8fe52ee932aa754\"\n"
                    + "  mizaru_plus: \"cf6f58868c6d9459b3a63bc2bd86165631b3e916bad7f62b578cd9614e0bcb3b\"\n"
                    + "  mizaru_bw: \"\"\n"
                    + "credentials:\n"
                    + "  secret: \"" + escapedAccount + "\"\n";
            Files.write(configFile.toPath(), config.getBytes(StandardCharsets.UTF_8));
            ProcessBuilder builder = new ProcessBuilder(
                    engine.getAbsolutePath(),
                    "--config", configFile.getAbsolutePath()
            );
            builder.directory(stateDir);
            builder.redirectErrorStream(true);
            builder.environment().put("HOME", stateDir.getAbsolutePath());
            builder.redirectOutput(logFile);
            process = builder.start();
        }
        long deadline = System.currentTimeMillis() + 20000L;
        while (System.currentTimeMillis() < deadline) {
            if (canConnect()) {
                setEnabled(context, true);
                return;
            }
            if (!isRunning()) throw new IllegalStateException("Geph5 exited while starting: " + readLog(logFile));
            Thread.sleep(200L);
        }
        stopProcessOnly();
        throw new IllegalStateException("Geph5 SOCKS5 did not open on 127.0.0.1:20850: " + readLog(new File(context.getFilesDir(), "geph5/geph5.log")));
    }

    private static String readLog(File logFile) {
        try {
            byte[] data = Files.readAllBytes(logFile.toPath());
            String text = new String(data, StandardCharsets.UTF_8).trim();
            if (text.length() > 600) text = text.substring(text.length() - 600);
            return text.replace('\n', ' ');
        } catch (Exception ignored) {
            return "no engine log";
        }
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
