/* SPDX-License-Identifier: Apache-2.0 */
package com.android.settings.applications;

import android.app.ActivityManager;
import android.app.CloyuriProcessUsage;
import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.android.settingslib.utils.ThreadUtils;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Windows Task Manager-inspired Processes & Performance monitor in Android 17 MD3 Expressive style.
 */
public class CloyuriTaskManager extends InstrumentedFragment {
    private static final int SAMPLE_DELAY_MS = 2000;
    private static final int TAB_PROCESSES = 0;
    private static final int TAB_PERFORMANCE = 1;

    private static final int FILTER_ALL = 0;
    private static final int FILTER_APPS = 1;
    private static final int FILTER_BG = 2;
    private static final int FILTER_CACHED = 3;

    private static final int SORT_CPU = 0;
    private static final int SORT_MEM = 1;
    private static final int SORT_NAME = 2;

    private static final Set<String> PROTECTED_PACKAGES = Set.of(
            "android",
            "com.android.settings",
            "com.android.systemui",
            "com.android.phone",
            "org.cloyuri.launcher",
            "com.android.providers.settings"
    );

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mSampleTask = this::refresh;
    private final Map<String, AppMeta> mMetaCache = new HashMap<>();

    private final float[] mCpuHistory = new float[CloyuriUsageGraphView.MAX_SAMPLES];
    private final float[] mMemHistory = new float[CloyuriUsageGraphView.MAX_SAMPLES];
    private final float[] mGpuHistory = new float[CloyuriUsageGraphView.MAX_SAMPLES];
    private int mHistoryCount = 0;

    private int mGeneration;
    private int mActiveTab = TAB_PROCESSES;
    private int mFilter = FILTER_ALL;
    private int mSortBy = SORT_CPU;
    private boolean mSortDesc = true;
    private boolean mPaused = false;
    private String mQuery = "";
    private Sample mLastSample;
    private Context mThemedContext;

    // Views
    private TextView mTabProcesses;
    private TextView mTabPerformance;
    private TextView mBtnPause;
    private TextView mBtnRefresh;

    private View mPageProcesses;
    private View mPagePerformance;
    private EditText mSearchInput;
    private View mSearchClear;

    private TextView mFilterAll;
    private TextView mFilterApps;
    private TextView mFilterBg;
    private TextView mFilterCached;

    private TextView mHdrName;
    private TextView mHdrCount;
    private TextView mHdrCpuVal;
    private TextView mHdrCpuLbl;
    private TextView mHdrMemVal;
    private TextView mHdrMemLbl;

    private RecyclerView mRecycler;
    private TextView mEmptyView;
    private ProcessAdapter mAdapter;

    // Performance views
    private TextView mPerfCpuBig;
    private TextView mPerfCpuSub;
    private CloyuriUsageGraphView mGraphCpu;
    private TextView mPerfCpuFreq;
    private TextView mPerfCpuProcs;
    private TextView mPerfCpuUptime;

    private TextView mPerfMemBig;
    private CloyuriUsageGraphView mGraphMem;
    private ProgressBar mMemBar;
    private TextView mPerfMemUsed;
    private TextView mPerfMemAvail;
    private TextView mPerfMemPressure;

    private TextView mPerfGpuBig;
    private CloyuriUsageGraphView mGraphGpu;
    private TextView mPerfGpuUtil;
    private TextView mPerfActiveApps;

    private TextView mPerfBatBig;
    private TextView mPerfBatTemp;
    private TextView mPerfBatVolt;
    private TextView mPerfOs;

    private float mDensity;

    // MD3 Monet dynamic color palette
    @ColorInt private int mColorPrimary;
    @ColorInt private int mColorOnPrimary;
    @ColorInt private int mColorPrimaryContainer;
    @ColorInt private int mColorOnPrimaryContainer;
    @ColorInt private int mColorSecondary;
    @ColorInt private int mColorSecondaryContainer;
    @ColorInt private int mColorOnSecondaryContainer;
    @ColorInt private int mColorTertiary;
    @ColorInt private int mColorTertiaryContainer;
    @ColorInt private int mColorOnTertiaryContainer;
    @ColorInt private int mColorError;
    @ColorInt private int mColorErrorContainer;
    @ColorInt private int mColorOnErrorContainer;
    @ColorInt private int mColorSurfaceContainerLow;
    @ColorInt private int mColorSurfaceContainerHigh;
    @ColorInt private int mColorSurfaceContainerHighest;
    @ColorInt private int mColorOnSurface;
    @ColorInt private int mColorOnSurfaceVariant;
    @ColorInt private int mColorOutlineVariant;

    private record AppMeta(String label, @Nullable Drawable icon, boolean isSystem) {}

    private record Entry(
            ActivityManager.RunningAppProcessInfo process,
            String primaryPkg,
            String displayName,
            @Nullable Drawable icon,
            boolean isSystemApp,
            float cpu,
            long rssKiB,
            long cachedStartSequence) {

        boolean isForegroundOrVisible() {
            return process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
        }

        boolean isCached() {
            return cachedStartSequence > 0
                    || process.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED;
        }

        boolean isUserAppEntry() {
            return !isSystemApp && !isCached();
        }
    }

    private record Sample(
            List<Entry> processes,
            float cpu,
            int gpu,
            long totalMem,
            long availMem,
            boolean lowMemory,
            long curFreqKhz,
            long maxFreqKhz,
            int coreCount,
            int batLevel,
            int batStatus,
            float batTempC,
            float batVoltV) {}

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.APPLICATIONS_PROCESS_STATS_UI;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        mThemedContext = new ContextThemeWrapper(
                requireContext(), com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        return inflater.cloneInContext(mThemedContext)
                .inflate(R.layout.cloyuri_task_manager, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mDensity = getResources().getDisplayMetrics().density;
        loadMonetColors();
        bindViews(view);
        applyMd3Styling();
        wireListeners();
        updateTabUI();
        updateFilterUI(0, 0, 0, 0);
        updateSortHeaders();
    }

    private void loadMonetColors() {
        Context c = mThemedContext != null ? mThemedContext : requireContext();
        mColorPrimary = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorPrimary);
        mColorOnPrimary = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnPrimary);
        mColorPrimaryContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorPrimaryContainer);
        mColorOnPrimaryContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnPrimaryContainer);
        mColorSecondary = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorSecondary);
        mColorSecondaryContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorSecondaryContainer);
        mColorOnSecondaryContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnSecondaryContainer);
        mColorTertiary = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorTertiary);
        mColorTertiaryContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorTertiaryContainer);
        mColorOnTertiaryContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnTertiaryContainer);
        mColorError = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorError);
        mColorErrorContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorErrorContainer);
        mColorOnErrorContainer = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnErrorContainer);
        mColorSurfaceContainerLow = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorSurfaceContainerLow);
        mColorSurfaceContainerHigh = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorSurfaceContainerHigh);
        mColorSurfaceContainerHighest = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorSurfaceContainerHighest);
        mColorOnSurface = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnSurface);
        mColorOnSurfaceVariant = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOnSurfaceVariant);
        mColorOutlineVariant = ContextCompat.getColor(c, com.android.settingslib.widget.theme.R.color.settingslib_materialColorOutlineVariant);
    }

    private void bindViews(View v) {
        mTabProcesses = v.findViewById(R.id.tm_tab_processes);
        mTabPerformance = v.findViewById(R.id.tm_tab_performance);
        mBtnPause = v.findViewById(R.id.tm_btn_pause);
        mBtnRefresh = v.findViewById(R.id.tm_btn_refresh);

        mPageProcesses = v.findViewById(R.id.tm_page_processes);
        mPagePerformance = v.findViewById(R.id.tm_page_performance);
        mSearchInput = v.findViewById(R.id.tm_search_input);
        mSearchClear = v.findViewById(R.id.tm_search_clear);

        mFilterAll = v.findViewById(R.id.tm_filter_all);
        mFilterApps = v.findViewById(R.id.tm_filter_apps);
        mFilterBg = v.findViewById(R.id.tm_filter_bg);
        mFilterCached = v.findViewById(R.id.tm_filter_cached);

        mHdrName = v.findViewById(R.id.tm_hdr_name);
        mHdrCount = v.findViewById(R.id.tm_hdr_count);
        mHdrCpuVal = v.findViewById(R.id.tm_hdr_cpu_val);
        mHdrCpuLbl = v.findViewById(R.id.tm_hdr_cpu_lbl);
        mHdrMemVal = v.findViewById(R.id.tm_hdr_mem_val);
        mHdrMemLbl = v.findViewById(R.id.tm_hdr_mem_lbl);

        mRecycler = v.findViewById(R.id.tm_recycler);
        mEmptyView = v.findViewById(R.id.tm_empty);
        mRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        mRecycler.setItemAnimator(null);
        mAdapter = new ProcessAdapter();
        mRecycler.setAdapter(mAdapter);

        mPerfCpuBig = v.findViewById(R.id.tm_perf_cpu_big);
        mPerfCpuSub = v.findViewById(R.id.tm_perf_cpu_sub);
        mGraphCpu = v.findViewById(R.id.tm_graph_cpu);
        mPerfCpuFreq = v.findViewById(R.id.tm_perf_cpu_freq);
        mPerfCpuProcs = v.findViewById(R.id.tm_perf_cpu_procs);
        mPerfCpuUptime = v.findViewById(R.id.tm_perf_cpu_uptime);

        mPerfMemBig = v.findViewById(R.id.tm_perf_mem_big);
        mGraphMem = v.findViewById(R.id.tm_graph_mem);
        mMemBar = v.findViewById(R.id.tm_mem_bar);
        mPerfMemUsed = v.findViewById(R.id.tm_perf_mem_used);
        mPerfMemAvail = v.findViewById(R.id.tm_perf_mem_avail);
        mPerfMemPressure = v.findViewById(R.id.tm_perf_mem_pressure);

        mPerfGpuBig = v.findViewById(R.id.tm_perf_gpu_big);
        mGraphGpu = v.findViewById(R.id.tm_graph_gpu);
        mPerfGpuUtil = v.findViewById(R.id.tm_perf_gpu_util);
        mPerfActiveApps = v.findViewById(R.id.tm_perf_active_apps);

        mPerfBatBig = v.findViewById(R.id.tm_perf_bat_big);
        mPerfBatTemp = v.findViewById(R.id.tm_perf_bat_temp);
        mPerfBatVolt = v.findViewById(R.id.tm_perf_bat_volt);
        mPerfOs = v.findViewById(R.id.tm_perf_os);
    }

    private GradientDrawable pillBg(@ColorInt int fill, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(radiusDp * mDensity);
        d.setColor(fill);
        return d;
    }

    private void applyMd3Styling() {
        mBtnPause.setBackground(pillBg(mColorSurfaceContainerHigh, 22f));
        mBtnPause.setTextColor(mColorOnSurface);
        mBtnRefresh.setBackground(pillBg(mColorSurfaceContainerHigh, 22f));
        mBtnRefresh.setTextColor(mColorOnSurface);

        mGraphCpu.setThemeColors(mColorSurfaceContainerLow, mColorOutlineVariant,
                mColorOnSurfaceVariant, mColorPrimary);
        mGraphMem.setThemeColors(mColorSurfaceContainerLow, mColorOutlineVariant,
                mColorOnSurfaceVariant, mColorTertiary);
        mGraphGpu.setThemeColors(mColorSurfaceContainerLow, mColorOutlineVariant,
                mColorOnSurfaceVariant, mColorSecondary);

        mMemBar.setProgressTintList(ColorStateList.valueOf(mColorTertiary));
        mMemBar.setProgressBackgroundTintList(ColorStateList.valueOf(mColorSurfaceContainerHighest));
    }

    private void wireListeners() {
        mTabProcesses.setOnClickListener(v -> {
            mActiveTab = TAB_PROCESSES;
            updateTabUI();
        });
        mTabPerformance.setOnClickListener(v -> {
            mActiveTab = TAB_PERFORMANCE;
            updateTabUI();
        });

        mBtnPause.setOnClickListener(v -> {
            mPaused = !mPaused;
            mBtnPause.setText(mPaused ? R.string.cloyuri_tasks_resume : R.string.cloyuri_tasks_pause);
            if (mPaused) {
                mBtnPause.setBackground(pillBg(mColorPrimary, 22f));
                mBtnPause.setTextColor(mColorOnPrimary);
                mHandler.removeCallbacks(mSampleTask);
            } else {
                mBtnPause.setBackground(pillBg(mColorSurfaceContainerHigh, 22f));
                mBtnPause.setTextColor(mColorOnSurface);
                refresh();
            }
        });

        mBtnRefresh.setOnClickListener(v -> {
            mHandler.removeCallbacks(mSampleTask);
            refresh();
        });

        mSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                mQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
                mSearchClear.setVisibility(mQuery.isEmpty() ? View.GONE : View.VISIBLE);
                if (mLastSample != null) renderProcesses(mLastSample);
            }
        });

        mSearchClear.setOnClickListener(v -> mSearchInput.setText(""));

        mFilterAll.setOnClickListener(v -> selectFilter(FILTER_ALL));
        mFilterApps.setOnClickListener(v -> selectFilter(FILTER_APPS));
        mFilterBg.setOnClickListener(v -> selectFilter(FILTER_BG));
        mFilterCached.setOnClickListener(v -> selectFilter(FILTER_CACHED));

        requireView().findViewById(R.id.tm_col_name).setOnClickListener(v -> toggleSort(SORT_NAME));
        requireView().findViewById(R.id.tm_col_cpu).setOnClickListener(v -> toggleSort(SORT_CPU));
        requireView().findViewById(R.id.tm_col_mem).setOnClickListener(v -> toggleSort(SORT_MEM));
    }

    private void selectFilter(int filter) {
        mFilter = filter;
        if (mLastSample != null) renderProcesses(mLastSample);
    }

    private void toggleSort(int column) {
        if (mSortBy == column) {
            mSortDesc = !mSortDesc;
        } else {
            mSortBy = column;
            mSortDesc = column != SORT_NAME;
        }
        updateSortHeaders();
        if (mLastSample != null) renderProcesses(mLastSample);
    }

    private void updateTabUI() {
        boolean proc = mActiveTab == TAB_PROCESSES;
        mTabProcesses.setBackground(proc ? pillBg(mColorSecondaryContainer, 18f) : null);
        mTabProcesses.setTextColor(proc ? mColorOnSecondaryContainer : mColorOnSurfaceVariant);

        mTabPerformance.setBackground(!proc ? pillBg(mColorSecondaryContainer, 18f) : null);
        mTabPerformance.setTextColor(!proc ? mColorOnSecondaryContainer : mColorOnSurfaceVariant);

        mPageProcesses.setVisibility(proc ? View.VISIBLE : View.GONE);
        mPagePerformance.setVisibility(proc ? View.GONE : View.VISIBLE);
    }

    private void updateFilterUI(int all, int apps, int bg, int cached) {
        mFilterAll.setText(getString(R.string.cloyuri_tasks_filter_all, all));
        mFilterApps.setText(getString(R.string.cloyuri_tasks_filter_apps, apps));
        mFilterBg.setText(getString(R.string.cloyuri_tasks_filter_background, bg));
        mFilterCached.setText(getString(R.string.cloyuri_tasks_filter_cached, cached));

        styleFilterChip(mFilterAll, mFilter == FILTER_ALL);
        styleFilterChip(mFilterApps, mFilter == FILTER_APPS);
        styleFilterChip(mFilterBg, mFilter == FILTER_BG);
        styleFilterChip(mFilterCached, mFilter == FILTER_CACHED);
    }

    private void styleFilterChip(TextView chip, boolean selected) {
        chip.setBackground(pillBg(selected ? mColorPrimaryContainer : mColorSurfaceContainerHigh, 17f));
        chip.setTextColor(selected ? mColorOnPrimaryContainer : mColorOnSurfaceVariant);
    }

    private void updateSortHeaders() {
        String arrow = mSortDesc ? " ▼" : " ▲";
        mHdrName.setText(getString(R.string.cloyuri_tasks_col_name) + (mSortBy == SORT_NAME ? arrow : ""));
        mHdrCpuLbl.setText(getString(R.string.cloyuri_tasks_col_cpu) + (mSortBy == SORT_CPU ? arrow : ""));
        mHdrMemLbl.setText(getString(R.string.cloyuri_tasks_col_mem) + (mSortBy == SORT_MEM ? arrow : ""));

        mHdrCpuLbl.setTextColor(mSortBy == SORT_CPU ? mColorPrimary : mColorOnSurfaceVariant);
        mHdrMemLbl.setTextColor(mSortBy == SORT_MEM ? mColorTertiary : mColorOnSurfaceVariant);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!mPaused) {
            refresh();
        }
    }

    @Override
    public void onPause() {
        mGeneration++;
        mHandler.removeCallbacks(mSampleTask);
        super.onPause();
    }

    private void refresh() {
        int generation = ++mGeneration;
        Context appContext = requireContext().getApplicationContext();
        ThreadUtils.postOnBackgroundThread(() -> {
            Sample sample = readSample(appContext);
            mHandler.post(() -> {
                if (generation != mGeneration || !isResumed() || getView() == null) return;
                mLastSample = sample;
                pushHistory(sample);
                renderProcesses(sample);
                renderPerformance(sample);
                if (!mPaused) {
                    mHandler.postDelayed(mSampleTask, SAMPLE_DELAY_MS);
                }
            });
        });
    }

    private void pushHistory(Sample sample) {
        float cpuVal = sample.cpu() >= 0f ? Math.min(100f, sample.cpu()) : 0f;
        float memVal = sample.totalMem() > 0
                ? 100f * (sample.totalMem() - sample.availMem()) / (float) sample.totalMem()
                : 0f;
        float gpuVal = sample.gpu() >= 0 ? Math.min(100f, sample.gpu()) : 0f;

        if (mHistoryCount < CloyuriUsageGraphView.MAX_SAMPLES) {
            mCpuHistory[mHistoryCount] = cpuVal;
            mMemHistory[mHistoryCount] = memVal;
            mGpuHistory[mHistoryCount] = gpuVal;
            mHistoryCount++;
        } else {
            System.arraycopy(mCpuHistory, 1, mCpuHistory, 0, CloyuriUsageGraphView.MAX_SAMPLES - 1);
            System.arraycopy(mMemHistory, 1, mMemHistory, 0, CloyuriUsageGraphView.MAX_SAMPLES - 1);
            System.arraycopy(mGpuHistory, 1, mGpuHistory, 0, CloyuriUsageGraphView.MAX_SAMPLES - 1);
            mCpuHistory[CloyuriUsageGraphView.MAX_SAMPLES - 1] = cpuVal;
            mMemHistory[CloyuriUsageGraphView.MAX_SAMPLES - 1] = memVal;
            mGpuHistory[CloyuriUsageGraphView.MAX_SAMPLES - 1] = gpuVal;
        }
    }

    private Sample readSample(Context context) {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        PackageManager pm = context.getPackageManager();
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);

        List<ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
        if (processes == null) processes = List.of();
        List<Entry> entries = new ArrayList<>(processes.size());
        float cpu = -1f;
        int gpu = -1;
        try {
            for (int start = 0; start < Math.max(1, processes.size()); start += 256) {
                int length = Math.min(256, processes.size() - start);
                int[] pids = new int[length];
                for (int i = 0; i < length; i++) pids[i] = processes.get(start + i).pid;
                CloyuriProcessUsage stats = ActivityManager.getService().getCloyuriProcessUsage(pids);
                cpu = stats.totalCpuPercent;
                gpu = stats.gpuBusyPercent;
                for (int i = 0; i < length; i++) {
                    ActivityManager.RunningAppProcessInfo proc = processes.get(start + i);
                    if (stats.uids[i] == proc.uid) {
                        String primaryPkg = (proc.pkgList != null && proc.pkgList.length > 0)
                                ? proc.pkgList[0] : proc.processName;
                        AppMeta meta = resolveAppMeta(pm, primaryPkg, proc.processName);
                        entries.add(new Entry(
                                proc,
                                primaryPkg,
                                meta.label(),
                                meta.icon(),
                                meta.isSystem(),
                                stats.cpuPercentOfOneCore[i],
                                stats.residentKiB[i],
                                stats.cachedStartSequences[i]));
                    }
                }
            }
        } catch (RemoteException ignored) { }

        int cores = Runtime.getRuntime().availableProcessors();
        long curFreqKhz = readMaxCurrentCpuFreqKhz(cores);
        long maxFreqKhz = readMaxPossibleCpuFreqKhz(cores);

        int batLevel = -1;
        int batStatus = BatteryManager.BATTERY_STATUS_UNKNOWN;
        float batTempC = -1f;
        float batVoltV = -1f;
        Intent bat = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat != null) {
            int lvl = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (lvl >= 0 && scale > 0) batLevel = (int) (100f * lvl / scale);
            batStatus = bat.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            int tempTenth = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            if (tempTenth > 0) batTempC = tempTenth / 10f;
            int mv = bat.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            if (mv > 0) batVoltV = mv / 1000f;
        }

        return new Sample(entries, cpu, gpu, memory.totalMem, memory.availMem, memory.lowMemory,
                curFreqKhz, maxFreqKhz, cores, batLevel, batStatus, batTempC, batVoltV);
    }

    private AppMeta resolveAppMeta(PackageManager pm, String pkg, String fallbackName) {
        synchronized (mMetaCache) {
            AppMeta cached = mMetaCache.get(pkg);
            if (cached != null) return cached;
        }
        String label = fallbackName;
        Drawable icon = null;
        boolean isSystem = true;
        try {
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence cs = pm.getApplicationLabel(ai);
            if (!TextUtils.isEmpty(cs)) label = cs.toString();
            icon = pm.getApplicationIcon(ai);
            isSystem = (ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (PackageManager.NameNotFoundException ignored) {
            icon = pm.getDefaultActivityIcon();
        }
        AppMeta meta = new AppMeta(label, icon, isSystem);
        synchronized (mMetaCache) {
            mMetaCache.put(pkg, meta);
        }
        return meta;
    }

    private static long readLongFile(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            String line = br.readLine();
            return line == null ? -1L : Long.parseLong(line.trim());
        } catch (IOException | NumberFormatException e) {
            return -1L;
        }
    }

    private static long readMaxCurrentCpuFreqKhz(int cores) {
        return readMaxCpuFreqKhz("scaling_cur_freq");
    }

    private static long readMaxPossibleCpuFreqKhz(int cores) {
        return readMaxCpuFreqKhz("cpuinfo_max_freq");
    }

    private static long readMaxCpuFreqKhz(String frequencyFile) {
        long best = -1L;
        java.io.File[] policies = new java.io.File("/sys/devices/system/cpu/cpufreq")
                .listFiles(file -> file.getName().matches("policy[0-9]+"));
        if (policies != null) {
            for (java.io.File policy : policies) {
                best = Math.max(best, readLongFile(new java.io.File(policy, frequencyFile).getPath()));
            }
        }
        if (best >= 0) return best;
        java.io.File[] cpus = new java.io.File("/sys/devices/system/cpu")
                .listFiles(file -> file.getName().matches("cpu[0-9]+"));
        if (cpus != null) {
            for (java.io.File cpu : cpus) {
                best = Math.max(best, readLongFile(
                        new java.io.File(cpu, "cpufreq/" + frequencyFile).getPath()));
            }
        }
        return best;
    }

    private String formatPercent(float value) {
        return value < 0f
                ? getString(R.string.cloyuri_tasks_unavailable)
                : String.format(Locale.getDefault(), "%.1f%%", value);
    }

    private String formatFreq(long khz) {
        if (khz <= 0) return getString(R.string.cloyuri_tasks_unavailable);
        return String.format(Locale.getDefault(), "%.2f GHz", khz / 1_000_000f);
    }

    private String formatUptime(long ms) {
        long totalSec = ms / 1000L;
        long days = totalSec / 86400L;
        long hours = (totalSec % 86400L) / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (days > 0) {
            return String.format(Locale.getDefault(), "%dd %02d:%02d:%02d", days, hours, mins, secs);
        }
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, mins, secs);
    }

    private String formatRamCompact(long kiB) {
        if (kiB < 0) return getString(R.string.cloyuri_tasks_unavailable);
        double mb = kiB / 1024.0;
        if (mb >= 1024.0) {
            return String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0);
        }
        return String.format(Locale.getDefault(), "%.1f MB", mb);
    }

    private String statusLabel(Entry e) {
        int imp = e.process().importance;
        if (imp <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
            return getString(R.string.cloyuri_tasks_state_fg);
        }
        if (imp <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) {
            return getString(R.string.cloyuri_tasks_state_vis);
        }
        if (e.isCached()) {
            return getString(R.string.cloyuri_tasks_state_cached);
        }
        return getString(R.string.cloyuri_tasks_state_svc);
    }

    private void renderProcesses(Sample sample) {
        int allCount = sample.processes().size();
        int appCount = 0;
        int bgCount = 0;
        int cachedCount = 0;

        for (Entry e : sample.processes()) {
            if (e.isCached()) {
                cachedCount++;
            } else if (e.isUserAppEntry() || e.isForegroundOrVisible()) {
                appCount++;
            } else {
                bgCount++;
            }
        }
        updateFilterUI(allCount, appCount, bgCount, cachedCount);

        mHdrCpuVal.setText(formatPercent(sample.cpu()));
        int memPct = sample.totalMem() > 0
                ? (int) Math.round(100.0 * (sample.totalMem() - sample.availMem()) / sample.totalMem())
                : 0;
        mHdrMemVal.setText(memPct + "%");

        List<Entry> filtered = new ArrayList<>();
        for (Entry e : sample.processes()) {
            boolean passFilter = switch (mFilter) {
                case FILTER_APPS -> !e.isCached() && (e.isUserAppEntry() || e.isForegroundOrVisible());
                case FILTER_BG -> !e.isCached() && !e.isUserAppEntry() && !e.isForegroundOrVisible();
                case FILTER_CACHED -> e.isCached();
                default -> true;
            };
            if (!passFilter) continue;
            if (!mQuery.isEmpty()) {
                String n = e.displayName().toLowerCase(Locale.getDefault());
                String p = e.process().processName.toLowerCase(Locale.getDefault());
                String pkg = e.primaryPkg().toLowerCase(Locale.getDefault());
                if (!n.contains(mQuery) && !p.contains(mQuery) && !pkg.contains(mQuery)) continue;
            }
            filtered.add(e);
        }

        Comparator<Entry> comparator;
        if (mSortBy == SORT_MEM) {
            comparator = Comparator.comparingLong(Entry::rssKiB)
                    .thenComparingDouble(Entry::cpu);
        } else if (mSortBy == SORT_NAME) {
            comparator = Comparator.comparing(e -> e.displayName().toLowerCase(Locale.getDefault()));
        } else {
            comparator = Comparator.comparingDouble(Entry::cpu)
                    .thenComparingLong(Entry::rssKiB);
        }
        if (mSortDesc) comparator = comparator.reversed();
        comparator = comparator.thenComparingInt(e -> e.process().pid);
        filtered.sort(comparator);

        mHdrCount.setText(getString(R.string.cloyuri_tasks_count, filtered.size()));
        mAdapter.submit(filtered);
        boolean empty = filtered.isEmpty();
        mRecycler.setVisibility(empty ? View.GONE : View.VISIBLE);
        mEmptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void renderPerformance(Sample sample) {
        Context ctx = requireContext();

        mPerfCpuBig.setText(formatPercent(sample.cpu()));
        mPerfCpuSub.setText(getString(R.string.cloyuri_tasks_perf_cores,
                sample.coreCount(), formatFreq(sample.maxFreqKhz())));
        mGraphCpu.setSamples(mCpuHistory, mHistoryCount);
        mPerfCpuFreq.setText(formatFreq(sample.curFreqKhz()));
        mPerfCpuProcs.setText(String.valueOf(sample.processes().size()));
        mPerfCpuUptime.setText(formatUptime(SystemClock.elapsedRealtime()));

        long used = Math.max(0L, sample.totalMem() - sample.availMem());
        int memPct = sample.totalMem() > 0 ? (int) Math.round(100.0 * used / sample.totalMem()) : 0;
        mPerfMemBig.setText(String.format(Locale.getDefault(), "%s / %s (%d%%)",
                Formatter.formatShortFileSize(ctx, used),
                Formatter.formatShortFileSize(ctx, sample.totalMem()),
                memPct));
        mGraphMem.setSamples(mMemHistory, mHistoryCount);
        mMemBar.setProgress(sample.totalMem() > 0 ? (int) (1000L * used / sample.totalMem()) : 0);
        mPerfMemUsed.setText(Formatter.formatShortFileSize(ctx, used));
        mPerfMemAvail.setText(Formatter.formatShortFileSize(ctx, sample.availMem()));
        mPerfMemPressure.setText(sample.lowMemory()
                ? R.string.cloyuri_tasks_perf_pressure_low
                : R.string.cloyuri_tasks_perf_pressure_ok);
        mPerfMemPressure.setTextColor(sample.lowMemory() ? mColorError : mColorPrimary);

        String gpuStr = sample.gpu() < 0
                ? getString(R.string.cloyuri_tasks_unavailable)
                : (sample.gpu() + "%");
        mPerfGpuBig.setText(gpuStr);
        mGraphGpu.setSamples(mGpuHistory, mHistoryCount);
        mPerfGpuUtil.setText(gpuStr);
        int activeApps = 0;
        for (Entry e : sample.processes()) {
            if (!e.isCached()) activeApps++;
        }
        mPerfActiveApps.setText(String.valueOf(activeApps));

        String batState = switch (sample.batStatus()) {
            case BatteryManager.BATTERY_STATUS_CHARGING -> getString(R.string.cloyuri_tasks_charging);
            case BatteryManager.BATTERY_STATUS_FULL -> getString(R.string.cloyuri_tasks_full);
            default -> getString(R.string.cloyuri_tasks_discharging);
        };
        mPerfBatBig.setText(sample.batLevel() >= 0
                ? (sample.batLevel() + "% · " + batState)
                : getString(R.string.cloyuri_tasks_unavailable));
        mPerfBatTemp.setText(sample.batTempC() > 0f
                ? String.format(Locale.getDefault(), "%.1f °C", sample.batTempC())
                : getString(R.string.cloyuri_tasks_unavailable));
        mPerfBatVolt.setText(sample.batVoltV() > 0f
                ? String.format(Locale.getDefault(), "%.2f V", sample.batVoltV())
                : getString(R.string.cloyuri_tasks_unavailable));
        mPerfOs.setText("Android " + Build.VERSION.RELEASE);
    }

    private void styleMetricPill(TextView tv, int level) {
        if (level == 0) {
            tv.setBackground(null);
            tv.setTextColor(mColorOnSurfaceVariant);
        } else if (level == 1) {
            tv.setBackground(pillBg(mColorSecondaryContainer, 16f));
            tv.setTextColor(mColorOnSecondaryContainer);
        } else if (level == 2) {
            tv.setBackground(pillBg(mColorTertiaryContainer, 16f));
            tv.setTextColor(mColorOnTertiaryContainer);
        } else {
            tv.setBackground(pillBg(mColorErrorContainer, 16f));
            tv.setTextColor(mColorOnErrorContainer);
        }
    }

    private static int cpuLevel(float cpu) {
        if (cpu < 2f) return 0;
        if (cpu < 15f) return 1;
        if (cpu < 40f) return 2;
        return 3;
    }

    private static int memLevel(long kiB) {
        double mb = kiB / 1024.0;
        if (mb < 90.0) return 0;
        if (mb < 250.0) return 1;
        if (mb < 600.0) return 2;
        return 3;
    }

    private boolean canForceStop(String pkg, Entry entry) {
        if (TextUtils.isEmpty(pkg)) return false;
        if (entry.process().uid < Process.FIRST_APPLICATION_UID) return false;
        return !PROTECTED_PACKAGES.contains(pkg);
    }

    private Context dialogContext() {
        return mThemedContext != null ? mThemedContext : requireContext();
    }

    private void onProcessClicked(Entry entry) {
        String[] pkgs = entry.process().pkgList;
        if (pkgs == null || pkgs.length == 0) return;
        if (pkgs.length == 1) {
            showProcessDialog(pkgs[0], entry);
        } else {
            new MaterialAlertDialogBuilder(dialogContext())
                    .setTitle(entry.displayName())
                    .setItems(pkgs, (d, which) -> showProcessDialog(pkgs[which], entry))
                    .show();
        }
    }

    private void showProcessDialog(String pkg, Entry entry) {
        String details = getString(R.string.cloyuri_tasks_detail_summary,
                entry.process().processName,
                entry.process().pid,
                entry.process().uid,
                statusLabel(entry),
                formatPercent(entry.cpu()),
                formatRamCompact(entry.rssKiB()));

        boolean canKillCached = entry.cachedStartSequence() > 0;
        boolean canForce = canForceStop(pkg, entry);

        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(dialogContext())
                .setTitle(entry.displayName())
                .setMessage(details)
                .setNeutralButton(R.string.cloyuri_tasks_app_control,
                        (d, w) -> launchAppScreen(pkg, Settings.ACTION_APPLICATION_DETAILS_SETTINGS))
                .setNegativeButton(R.string.cloyuri_tasks_background_control,
                        (d, w) -> launchAppScreen(pkg, Settings.ACTION_VIEW_ADVANCED_POWER_USAGE_DETAIL));

        if (entry.icon() != null) {
            b.setIcon(entry.icon());
        }

        if (canKillCached) {
            b.setPositiveButton(R.string.cloyuri_tasks_end_task, (d, w) ->
                    new MaterialAlertDialogBuilder(dialogContext())
                            .setMessage(getString(R.string.cloyuri_tasks_confirm_stop,
                                    entry.displayName(), entry.process().pid))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.cloyuri_tasks_end_task, (d2, w2) -> stopCached(entry))
                            .show());
        } else if (canForce) {
            b.setPositiveButton(R.string.cloyuri_tasks_end_task, (d, w) ->
                    new MaterialAlertDialogBuilder(dialogContext())
                            .setMessage(getString(R.string.cloyuri_tasks_confirm_force_stop,
                                    entry.displayName(), pkg))
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.cloyuri_tasks_end_task, (d2, w2) -> forceStopApp(pkg, entry.displayName()))
                            .show());
        } else {
            b.setPositiveButton(android.R.string.ok, null);
        }
        b.show();
    }

    private void launchAppScreen(String pkg, String action) {
        Context context = requireContext();
        Uri uri = Uri.fromParts("package", pkg, null);
        Intent intent = new Intent(action, uri).setPackage(context.getPackageName());
        if (intent.resolveActivity(context.getPackageManager()) != null) {
            startActivity(intent);
        }
    }

    private void stopCached(Entry entry) {
        ThreadUtils.postOnBackgroundThread(() -> {
            boolean stopped;
            try {
                stopped = ActivityManager.getService().stopCloyuriCachedProcess(
                        entry.process().pid, entry.process().uid, entry.cachedStartSequence());
            } catch (RemoteException e) {
                stopped = false;
            }
            final boolean success = stopped;
            mHandler.post(() -> {
                if (!isResumed()) return;
                Toast.makeText(requireContext(),
                        success ? getString(R.string.cloyuri_tasks_stopped_toast, entry.displayName())
                                : getString(R.string.cloyuri_tasks_process_changed),
                        Toast.LENGTH_SHORT).show();
                mHandler.removeCallbacks(mSampleTask);
                refresh();
            });
        });
    }

    private void forceStopApp(String pkg, String displayName) {
        Context appContext = requireContext().getApplicationContext();
        ThreadUtils.postOnBackgroundThread(() -> {
            ActivityManager am = appContext.getSystemService(ActivityManager.class);
            if (am != null) {
                am.forceStopPackage(pkg);
            }
            mHandler.post(() -> {
                if (!isResumed()) return;
                Toast.makeText(requireContext(),
                        getString(R.string.cloyuri_tasks_stopped_toast, displayName),
                        Toast.LENGTH_SHORT).show();
                mHandler.removeCallbacks(mSampleTask);
                refresh();
            });
        });
    }

    private final class ProcessAdapter extends RecyclerView.Adapter<ProcessAdapter.VH> {
        private List<Entry> mItems = List.of();

        void submit(List<Entry> items) {
            mItems = items;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(mThemedContext != null ? mThemedContext : parent.getContext())
                    .inflate(R.layout.cloyuri_task_manager_item, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            Entry e = mItems.get(position);
            holder.icon.setImageDrawable(e.icon());
            holder.title.setText(e.displayName());

            String procSuffix = "";
            String pname = e.process().processName;
            int colon = pname.indexOf(":");
            if (colon >= 0) {
                procSuffix = " · " + pname.substring(colon);
            }
            holder.sub.setText("PID " + e.process().pid + " · " + statusLabel(e) + procSuffix);

            holder.cpu.setText(formatPercent(e.cpu()));
            holder.mem.setText(formatRamCompact(e.rssKiB()));

            styleMetricPill(holder.cpu, cpuLevel(e.cpu()));
            styleMetricPill(holder.mem, memLevel(e.rssKiB()));

            holder.itemView.setOnClickListener(v -> onProcessClicked(e));
        }

        @Override
        public int getItemCount() {
            return mItems.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView title;
            final TextView sub;
            final TextView cpu;
            final TextView mem;

            VH(@NonNull View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.tm_item_icon);
                title = itemView.findViewById(R.id.tm_item_title);
                sub = itemView.findViewById(R.id.tm_item_sub);
                cpu = itemView.findViewById(R.id.tm_item_cpu);
                mem = itemView.findViewById(R.id.tm_item_mem);
            }
        }
    }
}
