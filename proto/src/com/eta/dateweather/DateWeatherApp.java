package com.eta.dateweather;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * 轻量事件入口：不启动任何常驻服务，只在进程被系统其他广播/小部件更新拉起期间，
 * 动态监听系统时间滴答（ACTION_TIME_TICK 只允许动态注册）。
 * 进程被回收后，由 Manifest 静态广播（WEATHER_DB_CHANGED / TIME_SET / DATE_CHANGED /
 * TIMEZONE_CHANGED / BOOT_COMPLETED）与 AppWidget 30 分钟兜底周期继续驱动刷新。
 *
 * 方案 B：额外维护一个极轻量 root 事件监听进程（toybox inotifyd，监听系统天气库
 * weather.db / weather.db-wal 的写入事件），天气库一变化就通过显式广播
 * WEATHER_DB_CHANGED 唤醒本应用立即刷新小部件。监听进程只在需要时拉起，
 * 通过锁文件 + 进程检测防重复，被杀后由下一次应用唤醒自愈重启。
 */
public class DateWeatherApp extends Application {
    private static final String TAG = "DateWeatherWidget";
    private static final String PREF = "dw_events";
    private static final String KEY_DATE = "last_date";

    private static final String WATCHER_DIR = "/data/user/0/com.eta.dateweather/cache";
    private static final String TRIGGER_SCRIPT = WATCHER_DIR + "/dw_trigger.sh";
    private static final String WATCH_SCRIPT = WATCHER_DIR + "/dw_watch.sh";
    private static final String ENSURE_SCRIPT = WATCHER_DIR + "/dw_ensure.sh";
    private static final String LOCK_FILE = WATCHER_DIR + "/dw_watch.lock";
    private static final String PID_FILE = WATCHER_DIR + "/dw_watch.pid";
    private static final String WEATHER_DB = "/data/user/0/com.coloros.weather2/databases/weather.db";

    private static final String ENSURE_CONTENT =
            "#!/system/bin/sh\n"
            + "# 确认 root inotifyd 监听进程存活；不在则脱离会话后台拉起。\n"
            + "# 防重复：mkdir 原子锁 + ps 检测已有 dw_trigger.sh 进程。\n"
            + "C=" + WATCHER_DIR + "\n"
            + "chmod 755 $C/dw_trigger.sh $C/dw_watch.sh 2>/dev/null\n"
            + "if ps -A -o args 2>/dev/null | grep -Eq '^(.*/)?inotifyd .*dw_trigger\\.sh'; then\n"
            + "  echo ALIVE\n"
            + "  exit 0\n"
            + "fi\n"
            + "L=$C/dw_watch.lock\n"
            + "mkdir $L 2>/dev/null || { echo LOCKED; exit 0; }\n"
            + "trap 'rmdir $L 2>/dev/null' EXIT\n"
            + "/system/bin/setsid /system/bin/sh $C/dw_watch.sh </dev/null >/dev/null 2>&1 &\n"
            + "echo $! > $C/dw_watch.pid\n"
            + "echo STARTED pid=$!\n";

    private static final String TRIGGER_CONTENT =
            "#!/system/bin/sh\n"
            + "# 天气库变化事件 -> 2 秒去抖后显式广播唤醒小部件刷新\n"
            + "C=" + WATCHER_DIR + "\n"
            + "L=$C/.dw_last_trigger\n"
            + "N=$(date +%s 2>/dev/null || echo 0)\n"
            + "O=$(cat \"$L\" 2>/dev/null || echo 0)\n"
            + "case \"$O\" in ''|*[!0-9]*) O=0;; esac\n"
            + "case \"$N\" in ''|*[!0-9]*) N=0;; esac\n"
            + "if [ $((N - O)) -lt 2 ]; then exit 0; fi\n"
            + "echo \"$N\" > \"$L\"\n"
            + "# ColorOS 会冻结缓存进程并延迟普通广播；若目标进程处于 cgroup 冻结态，先结束它以让广播冷启动拉起\n"
            + "P=$(pidof com.eta.dateweather 2>/dev/null)\n"
            + "if [ -n \"$P\" ]; then\n"
            + "  U=$(stat -c %u /data/user/0/com.eta.dateweather 2>/dev/null)\n"
            + "  F=/sys/fs/cgroup/apps/uid_${U}/pid_${P}/cgroup.freeze\n"
            + "  if [ -f \"$F\" ] && [ \"$(cat \"$F\" 2>/dev/null)\" = \"1\" ]; then\n"
            + "    kill -9 $P 2>/dev/null\n"
            + "    sleep 0.3\n"
            + "  fi\n"
            + "fi\n"
            + "/system/bin/am broadcast --user 0 --receiver-foreground "
            + "-a com.eta.dateweather.WEATHER_DB_CHANGED "
            + "-n com.eta.dateweather/com.eta.dateweather.DateWeatherWidgetProvider "
            + ">/dev/null 2>&1\n";

    private static final String WATCH_CONTENT =
            "#!/system/bin/sh\n"
            + "# 极轻量 root 事件监听：toybox inotifyd 监听天气库 main+wal 写入事件，事件时运行 dw_trigger.sh\n"
            + "exec /system/bin/inotifyd " + TRIGGER_SCRIPT + " "
            + WEATHER_DB + ":cw " + WEATHER_DB + "-wal:cw\n";

    private BroadcastReceiver timeTickReceiver;
    private static long lastEnsureAt;
    private static boolean ensureRunning;

    @Override
    public void onCreate() {
        super.onCreate();
        // 记录当前日期，避免同一天内每分钟 TIME_TICK 触发无意义的 su 拷贝刷新
        rememberDateIfChanged(this, true);

        timeTickReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent == null ? null : intent.getAction();
                if (!Intent.ACTION_TIME_TICK.equals(action)) return;
                if (rememberDateIfChanged(context, false)) {
                    Log.i(TAG, "EVENT_TIME_TICK date rolled -> date=" + DateWeatherWidgetProvider.currentDateKey());
                    DateWeatherWidgetProvider.requestRefresh(context, "TIME_TICK_DATE_CHANGED");
                }
            }
        };
        IntentFilter tickFilter = new IntentFilter(Intent.ACTION_TIME_TICK);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(timeTickReceiver, tickFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(timeTickReceiver, tickFilter);
        }
        Log.i(TAG, "EVENT_REGISTER time_tick receiver registered");

        // 应用每次被拉起时确认 root 天气库监听进程存活（自愈）
        ensureWatcherAsync(this);
    }

    /** 比较并可选更新“上次已渲染日期”，返回日期是否发生变化。 */
    public static boolean rememberDateIfChanged(Context ctx, boolean forceUpdate) {
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String today = DateWeatherWidgetProvider.currentDateKey();
        String last = sp.getString(KEY_DATE, null);
        boolean changed = !today.equals(last);
        if (changed || forceUpdate) {
            sp.edit().putString(KEY_DATE, today).apply();
        }
        return changed;
    }

    /** 异步确认并拉起 root inotifyd 监听进程（不阻塞调用线程/主线程）。 */
    public static void ensureWatcherAsync(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        synchronized (DateWeatherApp.class) {
            long now = System.currentTimeMillis();
            if (ensureRunning || now - lastEnsureAt < 3000L) return;
            ensureRunning = true;
            lastEnsureAt = now;
        }
        Thread t = new Thread(() -> {
            try {
                ensureWatcher(app);
            } catch (Throwable e) {
                Log.e(TAG, "WATCHDOG ensure failed: " + e, e);
            } finally {
                synchronized (DateWeatherApp.class) {
                    ensureRunning = false;
                }
            }
        }, "dw-watchdog");
        t.setDaemon(true);
        t.start();
    }

    private static void writeIfChanged(File f, String content) throws Exception {
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        if (f.exists() && f.length() == data.length) {
            byte[] old = new byte[data.length];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                int off = 0, n;
                while (off < old.length && (n = fis.read(old, off, old.length - off)) > 0) off += n;
            }
            if (java.util.Arrays.equals(old, data)) return;
        }
        File dir = f.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("cannot create dir " + dir);
        }
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
            fos.getFD().sync();
        }
    }

    private static void ensureWatcher(Context app) throws Exception {
        writeIfChanged(new File(TRIGGER_SCRIPT), TRIGGER_CONTENT);
        writeIfChanged(new File(WATCH_SCRIPT), WATCH_CONTENT);
        writeIfChanged(new File(ENSURE_SCRIPT), ENSURE_CONTENT);

        String cmd = "/system/bin/sh " + ENSURE_SCRIPT;

        Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-M", "-c", cmd});
        boolean done = p.waitFor(8, TimeUnit.SECONDS);
        if (!done) {
            p.destroy();
            Log.e(TAG, "WATCHDOG su timeout");
            return;
        }
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String l;
            while ((l = br.readLine()) != null && out.length() < 800) out.append(l).append('\n');
        }
        StringBuilder err = new StringBuilder();
        try (BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()))) {
            String l;
            while ((l = er.readLine()) != null && err.length() < 800) err.append(l).append('\n');
        }
        Log.i(TAG, "WATCHDOG rc=" + p.exitValue() + " out=" + out.toString().trim()
                + " err=" + err.toString().trim());
    }
}
