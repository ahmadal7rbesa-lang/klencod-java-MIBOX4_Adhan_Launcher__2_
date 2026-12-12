package com.klencod.mibox4adhanlauncher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {

    private TextView tvClock, tvDate, tvNextAdhan, tvPrayersHeader;
    private TextView tvFajr, tvDhuhr, tvAsr, tvMaghrib, tvIsha;
    private GridView gvApps;
    private SharedPreferences prefs;

    private String cityApi = "Buraydah";
    private String cityArabic = "القصيم (بريدة)";

    private final String[] prayerLabels = {"الفجر", "الظهر", "العصر", "المغرب", "العشاء"};
    private final int[] prayerMinutes = new int[5];
    private boolean loaded = false;

    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tickerTask = new Runnable() {
        @Override
        public void run() {
            updateClockAndCountdown();
            ticker.postDelayed(this, 1000);
        }
    };

    private static class TvAppItem {
        final String label;
        final String packageName;
        final Drawable icon;
        final Intent launchIntent;

        TvAppItem(String label, String packageName, Drawable icon, Intent launchIntent) {
            this.label = label;
            this.packageName = packageName;
            this.icon = icon;
            this.launchIntent = launchIntent;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvClock = findViewById(R.id.tvClock);
        tvDate = findViewById(R.id.tvDate);
        tvNextAdhan = findViewById(R.id.tvNextAdhan);
        tvPrayersHeader = findViewById(R.id.tvPrayersHeader);
        tvFajr = findViewById(R.id.tvFajr);
        tvDhuhr = findViewById(R.id.tvDhuhr);
        tvAsr = findViewById(R.id.tvAsr);
        tvMaghrib = findViewById(R.id.tvMaghrib);
        tvIsha = findViewById(R.id.tvIsha);
        gvApps = findViewById(R.id.gvApps);

        prefs = getSharedPreferences("MIBOX4LauncherPrefs", MODE_PRIVATE);
        cityApi = prefs.getString("city_api", "Buraydah");
        cityArabic = prefs.getString("city_ar", "القصيم (بريدة)");
        tvPrayersHeader.setText("مواقيت الصلاة • " + cityArabic);

        findViewById(R.id.btnQassim).setOnClickListener(v -> changeCity("Buraydah", "القصيم (بريدة)"));
        findViewById(R.id.btnRiyadh).setOnClickListener(v -> changeCity("Riyadh", "الرياض"));
        findViewById(R.id.btnMakkah).setOnClickListener(v -> changeCity("Makkah", "مكة المكرمة"));
        findViewById(R.id.btnRefresh).setOnClickListener(v -> fetchPrayerTimes());

        findViewById(R.id.btnTvSettings).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_SETTINGS)));

        findViewById(R.id.btnDefaultHome).setOnClickListener(v -> {
            Intent homeIntent = new Intent(Settings.ACTION_HOME_SETTINGS);
            startActivity(homeIntent);
            Toast.makeText(this, "اختر MIBOX4 Adhan Launcher كواجهة رئيسية", Toast.LENGTH_LONG).show();
        });

        loadInstalledApps();
        fetchPrayerTimes();
        ticker.post(tickerTask);
    }

    private void changeCity(String apiName, String arName) {
        cityApi = apiName;
        cityArabic = arName;
        prefs.edit().putString("city_api", apiName).putString("city_ar", arName).apply();
        tvPrayersHeader.setText("مواقيت الصلاة • " + cityArabic);
        fetchPrayerTimes();
    }

    private void loadInstalledApps() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> matches = new ArrayList<>();

        Intent leanbackIntent = new Intent(Intent.ACTION_MAIN, null);
        leanbackIntent.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        matches.addAll(pm.queryIntentActivities(leanbackIntent, 0));

        Intent launcherIntent = new Intent(Intent.ACTION_MAIN, null);
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        matches.addAll(pm.queryIntentActivities(launcherIntent, 0));

        List<TvAppItem> items = new ArrayList<>();
        Set<String> seenPackages = new HashSet<>();
        String selfPkg = getPackageName();

        for (ResolveInfo info : matches) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (pkg.equals(selfPkg) || seenPackages.contains(pkg)) continue;

            Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (launch == null) {
                launch = pm.getLaunchIntentForPackage(pkg);
            }
            if (launch == null) continue;

            seenPackages.add(pkg);
            String title = info.loadLabel(pm).toString();
            Drawable icon = info.loadIcon(pm);
            items.add(new TvAppItem(title, pkg, icon, launch));
        }

        Collections.sort(items, new Comparator<TvAppItem>() {
            @Override
            public int compare(TvAppItem a, TvAppItem b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });

        gvApps.setAdapter(new AppGridAdapter(this, items));
        gvApps.setOnItemClickListener((parent, view, position, id) -> {
            TvAppItem selected = items.get(position);
            try {
                startActivity(selected.launchIntent);
            } catch (Exception e) {
                Toast.makeText(this, "تعذر فتح " + selected.label, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void fetchPrayerTimes() {
        runOnUiThread(() -> tvNextAdhan.setText("الأذان القادم: جاري التحديث..."));
        new Thread(() -> {
            try {
                String urlStr = "https://api.aladhan.com/v1/timingsByCity?city=" + cityApi
                        + "&country=Saudi%20Arabia&method=4&t=" + System.currentTimeMillis();
                URL url = new URL(urlStr);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setUseCaches(false);
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();

                JSONObject json = new JSONObject(sb.toString());
                JSONObject timings = json.getJSONObject("data").getJSONObject("timings");

                String fajr = cleanTime(timings.getString("Fajr"));
                String dhuhr = cleanTime(timings.getString("Dhuhr"));
                String asr = cleanTime(timings.getString("Asr"));
                String maghrib = cleanTime(timings.getString("Maghrib"));
                String isha = cleanTime(timings.getString("Isha"));

                String[] times = {fajr, dhuhr, asr, maghrib, isha};
                for (int i = 0; i < times.length; i++) {
                    prayerMinutes[i] = toMinutes(times[i]);
                }
                loaded = true;

                runOnUiThread(() -> {
                    tvPrayersHeader.setText("مواقيت الصلاة • " + cityArabic);
                    tvFajr.setText("الفجر
" + fajr);
                    tvDhuhr.setText("الظهر
" + dhuhr);
                    tvAsr.setText("العصر
" + asr);
                    tvMaghrib.setText("المغرب
" + maghrib);
                    tvIsha.setText("العشاء
" + isha);
                    updateClockAndCountdown();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvNextAdhan.setText("تعذر جلب المواقيت — تحقق من الإنترنت");
                });
            }
        }).start();
    }

    private String cleanTime(String raw) {
        if (raw == null) return "--:--";
        String clean = raw.split(" ")[0].trim();
        return clean.length() >= 5 ? clean.substring(0, 5) : clean;
    }

    private int toMinutes(String hhmm) {
        try {
            String[] p = hhmm.split(":");
            return Integer.parseInt(p[0].trim()) * 60 + Integer.parseInt(p[1].trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private void updateClockAndCountdown() {
        Calendar now = Calendar.getInstance();
        SimpleDateFormat clockFmt = new SimpleDateFormat("hh:mm a", new Locale("ar"));
        SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE — yyyy/MM/dd", new Locale("ar"));
        tvClock.setText(clockFmt.format(new Date()));
        tvDate.setText(dateFmt.format(new Date()));

        if (!loaded) return;

        int nowSec = now.get(Calendar.HOUR_OF_DAY) * 3600
                + now.get(Calendar.MINUTE) * 60
                + now.get(Calendar.SECOND);

        for (int i = 0; i < prayerMinutes.length; i++) {
            int pSec = prayerMinutes[i] * 60;
            if (pSec > nowSec) {
                int diff = pSec - nowSec;
                tvNextAdhan.setText("أذان " + prayerLabels[i] + " بعد: " + formatHms(diff));
                return;
            }
        }

        int diffTomorrowFajr = (24 * 3600 - nowSec) + (prayerMinutes[0] * 60);
        tvNextAdhan.setText("أذان الفجر بعد: " + formatHms(diffTomorrowFajr));
    }

    private String formatHms(int totalSec) {
        int h = totalSec / 3600;
        int m = (totalSec % 3600) / 60;
        int s = totalSec % 60;
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", h, m, s);
    }

    private static class AppGridAdapter extends BaseAdapter {
        private final Context ctx;
        private final List<TvAppItem> items;

        AppGridAdapter(Context ctx, List<TvAppItem> items) {
            this.ctx = ctx;
            this.items = items;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            if (row == null) {
                row = LayoutInflater.from(ctx).inflate(R.layout.item_tv_app, parent, false);
            }
            TvAppItem item = items.get(position);
            ImageView icon = row.findViewById(R.id.ivAppIcon);
            TextView name = row.findViewById(R.id.tvAppName);
            icon.setImageDrawable(item.icon);
            name.setText(item.label);
            return row;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ticker.removeCallbacks(tickerTask);
    }
}