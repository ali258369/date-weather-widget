package com.eta.dateweather;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.RemoteViews;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class DateWeatherWidgetProvider extends AppWidgetProvider {
    private static final String TAG = "DateWeatherWidget";
    private static final String ACTION_DEBUG_FETCH = "com.eta.dateweather.DEBUG_FETCH";
    private static final String ACTION_DEBUG_LOCAL = "com.eta.dateweather.DEBUG_LOCAL";
    private static final String ACTION_DEBUG_PROVIDER = "com.eta.dateweather.DEBUG_PROVIDER";
    private static final String ACTION_DEBUG_SU = "com.eta.dateweather.DEBUG_SU";
    private static final String ACTION_WEATHER_DB_CHANGED = "com.eta.dateweather.WEATHER_DB_CHANGED";
    private static final String DB_SRC = "/data/user/0/com.coloros.weather2/databases/weather.db";
    private static final String CALENDAR_PKG = "com.coloros.calendar";
    private static final String CALENDAR_CLS = "com.android.calendar.AllInOneActivity";
    private static final String WEATHER_PKG = "com.coloros.weather2";
    private static final String WEATHER_CLS = "com.oplus.weather.main.view.WeatherMainActivity";

    static class WeatherData {
        String city;
        int temp;
        int code;
        String desc;
        long forecastTime;

        @Override
        public String toString() {
            return "city=" + city + ", temp=" + temp + "°C, code=" + code
                    + ", desc=" + desc + ", forecastTime=" + forecastTime;
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        DateWeatherApp.ensureWatcherAsync(context);
        refreshAsync(context.getApplicationContext(), appWidgetManager, appWidgetIds,
                "APPWIDGET_UPDATE", goAsync());
    }

    /** 统一的异步刷新入口；pr 在广播接收场景由 goAsync 提供，其他场景传 null。 */
    public static void refreshAsync(final Context app, final AppWidgetManager appWidgetManager,
                                    final int[] appWidgetIds, final String reason,
                                    final PendingResult pr) {
        Thread t = new Thread(() -> {
            try {
                WeatherData data = null;
                String err = null;
                try {
                    data = fetchWeather(app);
                } catch (Throwable e) {
                    err = e.toString();
                    Log.e(TAG, "fetchWeather failed: " + err, e);
                }
                RemoteViews views = buildViews(app, data);
                for (int id : appWidgetIds) {
                    appWidgetManager.updateAppWidget(id, views);
                }
                Log.i(TAG, "onUpdate reason=" + reason + " ids=" + appWidgetIds.length
                        + " data=" + data + " err=" + err);
            } finally {
                if (pr != null) pr.finish();
            }
        }, "dw-update");
        t.start();
    }

    /** 事件驱动刷新：仅当桌面存在小部件实例时才执行。 */
    public static void requestRefresh(Context context, String reason) {
        try {
            Context app = context.getApplicationContext();
            AppWidgetManager mgr = AppWidgetManager.getInstance(app);
            ComponentName cn = new ComponentName(app, DateWeatherWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids == null || ids.length == 0) {
                Log.i(TAG, "EVENT_SKIP reason=" + reason + " (no widget instance)");
                return;
            }
            Log.i(TAG, "EVENT_REFRESH reason=" + reason + " ids=" + ids.length);
            refreshAsync(app, mgr, ids, reason, null);
        } catch (Throwable e) {
            Log.e(TAG, "EVENT_REFRESH failed reason=" + reason, e);
        }
    }

    public static String currentDateKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }


    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_DEBUG_FETCH.equals(action)) {
            final Context app = context.getApplicationContext();
            final PendingResult pr = goAsync();
            new Thread(() -> {
                try {
                    WeatherData d = fetchWeather(app);
                    Log.i(TAG, "DEBUG_FETCH success: " + d);
                } catch (Throwable e) {
                    Log.e(TAG, "DEBUG_FETCH failed: " + e, e);
                } finally {
                    pr.finish();
                }
            }, "dw-debug").start();
            return;
        }
        if (ACTION_DEBUG_LOCAL.equals(action)) {
            final Context app = context.getApplicationContext();
            final PendingResult pr = goAsync();
            new Thread(() -> {
                try {
                    WeatherData d = queryWeatherDb(app);
                    Log.i(TAG, "DEBUG_LOCAL success: " + d);
                } catch (Throwable e) {
                    Log.e(TAG, "DEBUG_LOCAL failed: " + e, e);
                } finally {
                    pr.finish();
                }
            }, "dw-debug-local").start();
            return;
        }
        if (ACTION_DEBUG_PROVIDER.equals(action)) {
            final Context app = context.getApplicationContext();
            final PendingResult pr = goAsync();
            new Thread(() -> {
                Cursor c = null;
                try {
                    c = app.getContentResolver().query(
                            Uri.parse("content://com.oplus.weather.provider.data/oppo_weather_info"),
                            null, null, null, null);
                    Log.i(TAG, "DEBUG_PROVIDER query returned cursor=" + (c != null ? c.getCount() : "null"));
                } catch (Throwable e) {
                    Log.e(TAG, "DEBUG_PROVIDER denied: " + e);
                } finally {
                    if (c != null) c.close();
                    pr.finish();
                }
            }, "dw-debug-provider").start();
            return;
        }
        if (ACTION_DEBUG_SU.equals(action)) {
            final PendingResult pr = goAsync();
            new Thread(() -> {
                try {
                    String diag = "id; pwd; echo PATH=$PATH; "
                            + "ls -ld /data /data/user /data/user/0 /data/data "
                            + "/data/user/0/com.coloros.weather2 /data/user/0/com.coloros.weather2/databases "
                            + "/data/user/0/com.coloros.weather2/databases/weather.db "
                            + "/data/data/com.coloros.weather2/databases/weather.db "
                            + "/data/user/0/com.eta.dateweather/cache /data/user/0/com.eta.dateweather/cache/wdb 2>&1; "
                            + "echo ---mount---; grep -E ' /data| /data/user| /data/data' /proc/self/mountinfo | head -8";
                    Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-c", diag});
                    StringBuilder out = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                        String l;
                        while ((l = br.readLine()) != null) out.append(l).append('\n');
                    }
                    try (BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()))) {
                        String l;
                        while ((l = er.readLine()) != null) out.append("ERR:").append(l).append('\n');
                    }
                    int rc = p.waitFor();
                    Log.i(TAG, "DEBUG_SU rc=" + rc + " out:\n" + out);
                } catch (Throwable e) {
                    Log.e(TAG, "DEBUG_SU failed: " + e, e);
                } finally {
                    pr.finish();
                }
            }, "dw-debug-su").start();
            return;
        }
        if (ACTION_WEATHER_DB_CHANGED.equals(action)) {
            Log.i(TAG, "EVENT_BROADCAST action=" + action);
            DateWeatherApp.ensureWatcherAsync(context);
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            ComponentName cn = new ComponentName(context, DateWeatherWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                refreshAsync(context.getApplicationContext(), mgr, ids,
                        "BROADCAST:" + action, goAsync());
            } else {
                Log.i(TAG, "EVENT_SKIP reason=BROADCAST:" + action + " (no widget instance)");
            }
            return;
        }
        if (Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_DATE_CHANGED.equals(action)
                || Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            Log.i(TAG, "EVENT_BROADCAST action=" + action);
            DateWeatherApp.ensureWatcherAsync(context);
            DateWeatherApp.rememberDateIfChanged(context, true);
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            ComponentName cn = new ComponentName(context, DateWeatherWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                refreshAsync(context.getApplicationContext(), mgr, ids, "BROADCAST:" + action, goAsync());
            } else {
                Log.i(TAG, "EVENT_SKIP reason=BROADCAST:" + action + " (no widget instance)");
            }
            return;
        }
        super.onReceive(context, intent);
    }

    private static WeatherData fetchWeather(Context ctx) throws Exception {
        File dir = new File(ctx.getCacheDir(), "wdb");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("cannot create cache dir " + dir);
        }
        int uid = android.os.Process.myUid();
        String d = dir.getAbsolutePath();
        String cmd = "mkdir -p '" + d + "'; "
                + "rm -f '" + d + "/weather.db' '" + d + "/weather.db-wal' '" + d + "/weather.db-shm'; "
                + "cp -f '" + DB_SRC + "' '" + d + "/weather.db'; "
                + "cp -f '" + DB_SRC + "-wal' '" + d + "/weather.db-wal' 2>/dev/null; "
                + "cp -f '" + DB_SRC + "-shm' '" + d + "/weather.db-shm' 2>/dev/null; "
                + "chown " + uid + ":" + uid + " '" + d + "' '" + d + "'/weather.db*; "
                + "chmod 644 '" + d + "'/weather.db* 2>/dev/null; "
                + "ls '" + d + "'/weather.db";
        Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/su", "-M", "-c", cmd});
        boolean done = p.waitFor(10, TimeUnit.SECONDS);
        if (!done) {
            p.destroy();
            throw new IllegalStateException("su timeout");
        }
        int code = p.exitValue();
        StringBuilder errBuf = new StringBuilder();
        try (BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()))) {
            String line;
            while ((line = er.readLine()) != null && errBuf.length() < 2000) errBuf.append(line).append('\n');
        }
        if (code != 0) {
            throw new IllegalStateException("su exit=" + code + " err=" + errBuf);
        }
        File dbFile = new File(dir, "weather.db");
        if (!dbFile.exists() || dbFile.length() == 0) {
            throw new IllegalStateException("copied db missing");
        }
        return queryWeatherDb(ctx);
    }

    private static WeatherData queryWeatherDb(Context ctx) {
        File dbFile = new File(new File(ctx.getCacheDir(), "wdb"), "weather.db");
        SQLiteDatabase db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READONLY);
        try {
            String base = "SELECT a.city_name, o.temp, o.weather_code, o.weather_desc, o.forecast_time "
                    + "FROM attend_city a JOIN observe_weather o ON o.city_id = a._id ";
            String[] sqls = {
                    base + "WHERE a.is_location_city = '1' ORDER BY CAST(a.sort AS INTEGER) LIMIT 1",
                    base + "WHERE a.is_resident_city = '1' ORDER BY CAST(a.sort AS INTEGER) LIMIT 1",
                    base + "ORDER BY CAST(a.sort AS INTEGER) LIMIT 1"
            };
            for (String sql : sqls) {
                try (Cursor c = db.rawQuery(sql, null)) {
                    if (c.moveToFirst()) {
                        WeatherData w = new WeatherData();
                        w.city = c.isNull(0) ? null : c.getString(0);
                        w.temp = parseTemp(c.isNull(1) ? null : c.getString(1));
                        w.code = c.isNull(2) ? -1 : c.getInt(2);
                        w.desc = c.isNull(3) ? null : c.getString(3);
                        w.forecastTime = c.isNull(4) ? -1 : c.getLong(4);
                        return w;
                    }
                }
            }
            return null;
        } finally {
            db.close();
        }
    }

    private static int parseTemp(String s) {
        if (s == null || s.trim().isEmpty()) return Integer.MIN_VALUE;
        try {
            return Math.round(Float.parseFloat(s.trim()));
        } catch (Exception e) {
            return Integer.MIN_VALUE;
        }
    }

    private static PendingIntent buildLaunchPendingIntent(Context ctx, int requestCode,
                                                           String pkg, String cls) {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setComponent(new ComponentName(pkg, cls));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return PendingIntent.getActivity(ctx, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static RemoteViews buildViews(Context ctx, WeatherData data) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_date_weather);
        Date now = new Date();
        String date = new SimpleDateFormat("MMMd日", Locale.SIMPLIFIED_CHINESE).format(now)
                + "  " + new SimpleDateFormat("EEE", Locale.SIMPLIFIED_CHINESE).format(now);
        rv.setTextViewText(R.id.date_text, date);

        // 点击日期（含竖线）→ 系统日历；点击天气区域（图标+温度）→ 系统天气
        PendingIntent calendarPi = buildLaunchPendingIntent(ctx, 1001, CALENDAR_PKG, CALENDAR_CLS);
        PendingIntent weatherPi = buildLaunchPendingIntent(ctx, 1002, WEATHER_PKG, WEATHER_CLS);
        rv.setOnClickPendingIntent(R.id.date_text, calendarPi);
        rv.setOnClickPendingIntent(R.id.divider_line, calendarPi);
        rv.setOnClickPendingIntent(R.id.weather_icon, weatherPi);
        rv.setOnClickPendingIntent(R.id.weather_temp, weatherPi);

        if (data != null) {
            rv.setTextViewText(R.id.weather_temp,
                    data.temp == Integer.MIN_VALUE ? "--°" : (data.temp + "°"));
            rv.setViewVisibility(R.id.weather_icon, View.VISIBLE);
            rv.setViewVisibility(R.id.divider_line, View.VISIBLE);
            rv.setImageViewResource(R.id.weather_icon, pickIcon(ctx, data));
        } else {
            rv.setTextViewText(R.id.weather_temp, "--°");
            rv.setViewVisibility(R.id.weather_icon, View.GONE);
            rv.setViewVisibility(R.id.divider_line, View.GONE);
        }
        return rv;
    }

    private static boolean isNight() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h < 6 || h >= 18;
    }

    // 天气码 -> Clock.apk 原生 drawable 名称（Lnt1.g 1..71 映射）
    private static final String[] ICON_BY_CODE = {
            null,
            "ic_hour_rain_heavy",        // 1
            "ic_hour_rain_showers",      // 2
            "ic_hour_rain_showers",      // 3
            "ic_hour_rain_showers",      // 4
            "ic_hour_rain_storm",        // 5
            "ic_hour_rain_showers",      // 6
            "ic_hour_rain_showers",      // 7
            "ic_hour_rain_heavy",        // 8
            "ic_hour_rain_heavy",        // 9
            "ic_hour_rain_storm",        // 10
            "ic_hour_rain_storm",        // 11
            "ic_hour_rain_storm",        // 12
            "ic_hour_rain_storm",        // 13
            "ic_hour_rain_storm",        // 14
            "ic_hour_rain_storm",        // 15
            "ic_hour_rain_storm",        // 16
            "ic_hour_freez_rain",        // 17
            "ic_hour_hail",              // 18
            "ic_hour_hail",              // 19
            "ic_hour_hail",              // 20
            "ic_hour_hail",              // 21
            "ic_hour_thunderstorm",      // 22
            "ic_hour_thundershower_hail",// 23
            "ic_hour_thunderstorm",      // 24
            "ic_hour_thunderstorm",      // 25
            "ic_hour_snow_heavy",        // 26
            "ic_hour_snow_heavy",        // 27
            "ic_hour_snow_light",        // 28
            "ic_hour_snow_light",        // 29
            "ic_hour_snow_light",        // 30
            "ic_hour_snow_heavy",        // 31
            "ic_hour_snow_heavy",        // 32
            "ic_hour_snow_storm",        // 33
            "ic_hour_snow_storm",        // 34
            "ic_hour_snow_storm",        // 35
            "ic_hour_snow_storm",        // 36
            "ic_hour_sleet",             // 37
            "ic_hour_fog",               // 38
            "ic_hour_fog",               // 39
            "ic_hour_fog",               // 40
            "ic_hour_fog",               // 41
            "ic_hour_fog",               // 42
            "ic_hour_fog",               // 43
            "ic_hour_fog",               // 44
            "ic_hour_fog",               // 45
            "ic_hour_sand_storm",        // 46
            "ic_hour_sand_storm",        // 47
            "ic_hour_sand_storm",        // 48
            "ic_hour_sand_storm",        // 49
            "ic_hour_haze",              // 50
            "ic_hour_haze",              // 51
            "ic_hour_haze",              // 52
            "ic_hour_haze",              // 53
            "ic_hour_sunny_day",         // 54
            "ic_hour_sunny_day",         // 55
            "ic_hour_cloudy_day",         // 56
            "ic_hour_cloudy_day",         // 57
            "ic_hour_cloudy_day",         // 58
            "ic_hour_overcast",          // 59
            "ic_hour_wind",              // 60
            "ic_hour_wind",              // 61
            "ic_hour_wind",              // 62
            "ic_hour_typhoon",           // 63
            "ic_hour_typhoon",           // 64
            "ic_hour_typhoon",           // 65
            "ic_hour_tornado",           // 66
            "ic_hour_typhoon",           // 67
            "ic_hour_sunny_night",       // 68
            "ic_hour_cloudy_night",       // 69
            "ic_sunrise",                // 70
            "ic_sunset"                  // 71
    };

    private static int pickIcon(Context ctx, WeatherData d) {
        String desc = d.desc == null ? "" : d.desc;
        boolean night = isNight();
        String name = null;
        int code = d.code;
        // 原版 Lnt1.a：新天气服务 54~58 夜间映射到 68/69（晴夜/多云夜）
        if (night && code >= 54 && code <= 58) {
            code = code <= 55 ? 68 : 69;
        }
        if (code >= 1 && code < ICON_BY_CODE.length) {
            name = ICON_BY_CODE[code];
        }
        if (name == null) {
            if (desc.contains("雷")) {
                name = desc.contains("冰雹") ? "ic_hour_thundershower_hail" : "ic_hour_thunderstorm";
            } else if (desc.contains("冰雹")) {
                name = "ic_hour_hail";
            } else if (desc.contains("雨夹雪")) {
                name = "ic_hour_sleet";
            } else if (desc.contains("冻雨")) {
                name = "ic_hour_freez_rain";
            } else if (desc.contains("雪")) {
                if (desc.contains("暴风雪") || desc.contains("雪暴")) name = "ic_hour_snow_storm";
                else if (desc.contains("暴") || desc.contains("大雪")) name = "ic_hour_snow_heavy";
                else name = "ic_hour_snow_light";
            } else if (desc.contains("暴雨") || desc.contains("大雨")) {
                name = "ic_hour_rain_heavy";
            } else if (desc.contains("阵雨")) {
                name = "ic_hour_rain_showers";
            } else if (desc.contains("雨")) {
                name = "ic_hour_rain_storm";
            } else if (desc.contains("雾")) {
                name = "ic_hour_fog";
            } else if (desc.contains("霾")) {
                name = "ic_hour_haze";
            } else if (desc.contains("沙尘暴")) {
                name = "ic_hour_sand_storm";
            } else if (desc.contains("浮尘") || desc.contains("扬沙")) {
                name = "ic_hour_sand_dust";
            } else if (desc.contains("台风")) {
                name = "ic_hour_typhoon";
            } else if (desc.contains("龙卷")) {
                name = "ic_hour_tornado";
            } else if (desc.contains("风")) {
                name = "ic_hour_wind";
            } else if (desc.contains("阴")) {
                name = "ic_hour_overcast";
            } else if (desc.contains("多云")) {
                name = night ? "ic_hour_cloudy_night" : "ic_hour_cloudy_day";
            } else if (desc.contains("晴")) {
                name = night ? "ic_hour_sunny_night" : "ic_hour_sunny_day";
            } else {
                name = night ? "ic_hour_cloudy_night" : "ic_hour_cloudy_day";
            }
        }
        int res = ctx.getResources().getIdentifier(name, "drawable", ctx.getPackageName());
        if (res == 0) res = R.drawable.ic_hour_cloudy_day;
        return res;
    }
}
