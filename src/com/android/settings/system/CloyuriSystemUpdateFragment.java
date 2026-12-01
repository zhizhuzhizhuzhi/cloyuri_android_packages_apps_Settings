/*
 * Copyright (C) 2026 CloyuriOS
 */

package com.android.settings.system;

import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.os.SystemProperties;
import android.os.SystemUpdateManager;
import android.os.UpdateEngine;
import android.os.UpdateEngineCallback;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AOSPA ParanoidHub-style local-only System Update page for CloyuriOS.
 */
public class CloyuriSystemUpdateFragment extends InstrumentedFragment {
    private static final int ERROR_CODE_USER_CANCELED = 48;
    private static final String TAG = "CloyuriSystemUpdate";

    private static final File OTA_STAGING_DIR = new File("/data/ota_package");
    private static final File OTA_STAGED_ZIP = new File(OTA_STAGING_DIR, "cloyuri_ota_package.zip");

    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean sTransferCancelled = new AtomicBoolean(false);

    private enum LocalPhase {
        NONE,
        STAGING,
        LOCAL_READY
    }

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private UpdateEngine mUpdateEngine;
    private boolean mBound = false;
    private boolean mPaused = false;
    private int mEngineStatus = UpdateEngine.UpdateStatusConstants.IDLE;
    private float mEngineProgress = 0f;

    private LocalPhase mLocalPhase = LocalPhase.NONE;
    private int mTransferPercent = 0;
    @Nullable private CloyuriOtaPackageParser.ParsedPackage mReadyPackage = null;
    @Nullable private String mErrorMessage = null;
    @Nullable private String mActiveTargetVersion = null;
    @Nullable private String mActiveTargetMeta = null;

    private TextView mHeaderOs;
    private TextView mHeaderBuild;
    private MaterialButton mBtnLocal;

    private View mUpdateCard;
    private TextView mCardTitle;
    private TextView mCardMeta;
    private TextView mCardStatus;
    private TextView mCardPercent;
    private LinearProgressIndicator mCardProgress;
    private MaterialButton mCardBtnSecondary;
    private View mCardBtnSpace;
    private MaterialButton mCardBtnPrimary;

    private TextView mEmptyText;
    private TextView mIdleHint;

    private ActivityResultLauncher<String[]> mPickOtaLauncher;

    private final UpdateEngineCallback mCallback = new UpdateEngineCallback() {
        @Override
        public void onStatusUpdate(int status, float percent) {
            mEngineStatus = status;
            mEngineProgress = percent;
            if (status != UpdateEngine.UpdateStatusConstants.IDLE) {
                mErrorMessage = null;
                mLocalPhase = LocalPhase.NONE;
            }
            if (status == UpdateEngine.UpdateStatusConstants.IDLE) {
                mPaused = false;
            }
            syncSystemUpdateManager(status);
            render();
        }

        @Override
        public void onPayloadApplicationComplete(int errorCode) {
            if (errorCode == UpdateEngine.ErrorCodeConstants.SUCCESS) {
                mEngineStatus = UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT;
                mErrorMessage = null;
                mReadyPackage = null;
                cleanupStagedZipQuietly();
                syncSystemUpdateManager(UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT);
            } else if (errorCode == ERROR_CODE_USER_CANCELED) {
                mEngineStatus = UpdateEngine.UpdateStatusConstants.IDLE;
                mPaused = false;
                mErrorMessage = null;
                mReadyPackage = null;
                cleanupStagedZipQuietly();
                syncSystemUpdateManager(UpdateEngine.UpdateStatusConstants.IDLE);
            } else {
                mEngineStatus = UpdateEngine.UpdateStatusConstants.IDLE;
                mPaused = false;
                mReadyPackage = null;
                cleanupStagedZipQuietly();
                mErrorMessage = getString(
                        R.string.cloyuri_ota_status_error,
                        errorCode,
                        describeErrorCode(errorCode));
                syncSystemUpdateManager(UpdateEngine.UpdateStatusConstants.IDLE);
            }
            render();
        }
    };

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SETTINGS_SYSTEM_CATEGORY;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mPickOtaLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                this::onLocalOtaSelected);
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        final Context themedCtx = new android.view.ContextThemeWrapper(
                requireContext(), com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        final View root = inflater.cloneInContext(themedCtx)
                .inflate(R.layout.cloyuri_system_update, container, false);
        mHeaderOs = root.findViewById(R.id.ota_header_os);
        mHeaderBuild = root.findViewById(R.id.ota_header_build);
        mBtnLocal = root.findViewById(R.id.ota_btn_local);

        mUpdateCard = root.findViewById(R.id.ota_update_card);
        mCardTitle = root.findViewById(R.id.ota_card_title);
        mCardMeta = root.findViewById(R.id.ota_card_meta);
        mCardStatus = root.findViewById(R.id.ota_card_status);
        mCardPercent = root.findViewById(R.id.ota_card_percent);
        mCardProgress = root.findViewById(R.id.ota_card_progress);
        mCardBtnSecondary = root.findViewById(R.id.ota_card_btn_secondary);
        mCardBtnSpace = root.findViewById(R.id.ota_card_btn_space);
        mCardBtnPrimary = root.findViewById(R.id.ota_card_btn_primary);

        mEmptyText = root.findViewById(R.id.ota_empty_text);
        mIdleHint = root.findViewById(R.id.ota_idle_hint);

        populateHeader();

        mBtnLocal.setOnClickListener(v -> {
            if (!isBusy()) {
                mPickOtaLauncher.launch(
                        new String[]{"application/zip", "application/octet-stream", "*/*"});
            }
        });

        render();
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_ota_title);
        }
        bindUpdateEngine();
        render();
    }

    @Override
    public void onStop() {
        super.onStop();
        unbindUpdateEngine();
    }

    private void populateHeader() {
        final String buildInc = SystemProperties.get(
                "ro.build.version.incremental", Build.VERSION.INCREMENTAL);
        mHeaderOs.setText(getString(R.string.cloyuri_ota_version_fmt,
                Build.VERSION.RELEASE_OR_PREVIEW_DISPLAY + " (" + buildInc + ")"));
        mHeaderBuild.setText(getString(R.string.cloyuri_ota_security_patch_fmt,
                Build.VERSION.SECURITY_PATCH));
    }

    private void bindUpdateEngine() {
        if (mBound) return;
        try {
            if (mUpdateEngine == null) {
                mUpdateEngine = new UpdateEngine();
            }
            mBound = mUpdateEngine.bind(mCallback, mMainHandler);
            if (!mBound) {
                mErrorMessage = getString(R.string.cloyuri_ota_status_bind_failed);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to bind UpdateEngine", e);
            mBound = false;
            mErrorMessage = getString(R.string.cloyuri_ota_status_bind_failed);
        }
    }

    private void unbindUpdateEngine() {
        if (mBound && mUpdateEngine != null) {
            try {
                mUpdateEngine.unbind();
            } catch (Exception e) {
                Log.w(TAG, "Failed to unbind UpdateEngine", e);
            }
        }
        mBound = false;
    }

    private boolean isEngineRunning() {
        return mEngineStatus == UpdateEngine.UpdateStatusConstants.CHECKING_FOR_UPDATE
                || mEngineStatus == UpdateEngine.UpdateStatusConstants.UPDATE_AVAILABLE
                || mEngineStatus == UpdateEngine.UpdateStatusConstants.DOWNLOADING
                || mEngineStatus == UpdateEngine.UpdateStatusConstants.VERIFYING
                || mEngineStatus == UpdateEngine.UpdateStatusConstants.FINALIZING;
    }

    private boolean isBusy() {
        return isEngineRunning() || mLocalPhase == LocalPhase.STAGING;
    }

    private void render() {
        if (!isAdded() || mUpdateCard == null) return;

        final boolean needReboot =
                mEngineStatus == UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT;
        final boolean engineActive = isEngineRunning();
        final boolean busy = isBusy();

        mBtnLocal.setEnabled(!busy && !needReboot);

        final boolean showCard = needReboot || engineActive
                || mLocalPhase == LocalPhase.STAGING
                || mLocalPhase == LocalPhase.LOCAL_READY;

        if (!showCard) {
            mUpdateCard.setVisibility(View.GONE);
            mEmptyText.setVisibility(View.VISIBLE);
            mIdleHint.setVisibility(View.VISIBLE);
            if (!TextUtils.isEmpty(mErrorMessage)) {
                mEmptyText.setText(mErrorMessage);
                mIdleHint.setText(R.string.cloyuri_ota_local_hint);
            } else {
                mEmptyText.setText(R.string.cloyuri_ota_status_idle);
                mIdleHint.setText(R.string.cloyuri_ota_local_hint);
            }
            return;
        }

        mEmptyText.setVisibility(View.GONE);
        mIdleHint.setVisibility(View.GONE);
        mUpdateCard.setVisibility(View.VISIBLE);

        String title = mActiveTargetVersion;
        String meta = mActiveTargetMeta;
        if (mReadyPackage != null) {
            title = "CloyuriOS " + mReadyPackage.getTargetVersion();
            final String type = getString(mReadyPackage.isIncremental()
                    ? R.string.cloyuri_ota_pkg_type_incremental
                    : R.string.cloyuri_ota_pkg_type_full);
            meta = type + " · " + Formatter.formatFileSize(requireContext(), mReadyPackage.file.length())
                    + " · " + mReadyPackage.getSecurityPatch();
        }
        mCardTitle.setText(!TextUtils.isEmpty(title) ? title : getString(R.string.cloyuri_ota_title));
        mCardMeta.setVisibility(TextUtils.isEmpty(meta) ? View.GONE : View.VISIBLE);
        mCardMeta.setText(meta != null ? meta : "");

        if (needReboot) {
            mCardStatus.setText(R.string.cloyuri_ota_status_need_reboot);
            mCardPercent.setText("100%");
            mCardMeta.setVisibility(View.VISIBLE);
            mCardMeta.setText(R.string.cloyuri_ota_status_need_reboot_desc);
            mCardProgress.setVisibility(View.VISIBLE);
            mCardProgress.setIndeterminate(false);
            mCardProgress.setProgress(100);
            setCardButtons(
                    null, null,
                    getString(R.string.cloyuri_ota_reboot_title), v -> confirmAndReboot());
        } else if (engineActive) {
            final int pct = Math.max(0, Math.min(100, Math.round(mEngineProgress * 100f)));
            mCardStatus.setText(mPaused
                    ? getString(R.string.cloyuri_ota_status_paused)
                    : engineStatusLabel(mEngineStatus));
            mCardPercent.setText(pct + "%");
            mCardProgress.setVisibility(View.VISIBLE);
            mCardProgress.setIndeterminate(
                    mEngineStatus == UpdateEngine.UpdateStatusConstants.CHECKING_FOR_UPDATE);
            if (!mCardProgress.isIndeterminate()) {
                mCardProgress.setProgress(pct);
            }
            setCardButtons(
                    getString(R.string.cloyuri_ota_cancel_title), v -> cancelActiveUpdate(),
                    getString(mPaused ? R.string.cloyuri_ota_resume_title : R.string.cloyuri_ota_pause_title),
                    v -> togglePauseResume());
        } else if (mLocalPhase == LocalPhase.STAGING) {
            mCardStatus.setText(R.string.cloyuri_ota_status_staging);
            mCardPercent.setText(mTransferPercent > 0 ? (mTransferPercent + "%") : "");
            mCardProgress.setVisibility(View.VISIBLE);
            mCardProgress.setIndeterminate(mTransferPercent <= 0);
            if (mTransferPercent > 0) {
                mCardProgress.setProgress(mTransferPercent);
            }
            setCardButtons(
                    null, null,
                    getString(R.string.cloyuri_ota_cancel_title), v -> cancelActiveUpdate());
        } else if (mLocalPhase == LocalPhase.LOCAL_READY && mReadyPackage != null) {
            mCardStatus.setText(R.string.cloyuri_ota_status_ready_install);
            mCardPercent.setText("");
            mCardProgress.setVisibility(View.GONE);
            final CloyuriOtaPackageParser.ParsedPackage pkg = mReadyPackage;
            setCardButtons(
                    getString(R.string.cloyuri_ota_cancel_title), v -> {
                        mReadyPackage = null;
                        mLocalPhase = LocalPhase.NONE;
                        cleanupStagedZipQuietly();
                        render();
                    },
                    getString(R.string.cloyuri_ota_install_button), v -> applyParsedPackage(pkg));
        }
    }

    private void setCardButtons(
            @Nullable String secText, @Nullable View.OnClickListener secClick,
            @Nullable String priText, @Nullable View.OnClickListener priClick) {
        final boolean hasSec = !TextUtils.isEmpty(secText);
        final boolean hasPri = !TextUtils.isEmpty(priText);
        mCardBtnSecondary.setVisibility(hasSec ? View.VISIBLE : View.GONE);
        mCardBtnSecondary.setText(hasSec ? secText : "");
        mCardBtnSecondary.setOnClickListener(secClick);

        mCardBtnPrimary.setVisibility(hasPri ? View.VISIBLE : View.GONE);
        mCardBtnPrimary.setText(hasPri ? priText : "");
        mCardBtnPrimary.setOnClickListener(priClick);

        mCardBtnSpace.setVisibility(hasSec && hasPri ? View.VISIBLE : View.GONE);
    }

    @NonNull
    private String engineStatusLabel(int status) {
        switch (status) {
            case UpdateEngine.UpdateStatusConstants.CHECKING_FOR_UPDATE:
            case UpdateEngine.UpdateStatusConstants.UPDATE_AVAILABLE:
                return getString(R.string.cloyuri_ota_status_staging);
            case UpdateEngine.UpdateStatusConstants.DOWNLOADING:
                return getString(R.string.cloyuri_ota_status_installing);
            case UpdateEngine.UpdateStatusConstants.VERIFYING:
                return getString(R.string.cloyuri_ota_status_verifying);
            case UpdateEngine.UpdateStatusConstants.FINALIZING:
                return getString(R.string.cloyuri_ota_status_finalizing);
            default:
                return getString(R.string.cloyuri_ota_status_idle);
        }
    }

    private void onLocalOtaSelected(@Nullable Uri uri) {
        if (uri == null || !isAdded()) return;
        final Context appCtx = requireContext().getApplicationContext();
        sTransferCancelled.set(false);
        mErrorMessage = null;
        mReadyPackage = null;
        mLocalPhase = LocalPhase.STAGING;
        mTransferPercent = 0;
        mActiveTargetVersion = getString(R.string.cloyuri_ota_local_button);
        mActiveTargetMeta = null;
        render();

        sExecutor.execute(() -> {
            try {
                copyUriToStagedZip(appCtx, uri);
                if (sTransferCancelled.get()) {
                    cleanupStagedZipQuietly();
                    postUi(() -> {
                        mLocalPhase = LocalPhase.NONE;
                        render();
                    });
                    return;
                }
                final CloyuriOtaPackageParser.ParsedPackage pkg =
                        CloyuriOtaPackageParser.parse(OTA_STAGED_ZIP);
                postUi(() -> validateAndStageCard(pkg));
            } catch (Exception e) {
                Log.e(TAG, "Failed to stage/parse local OTA", e);
                cleanupStagedZipQuietly();
                postUi(() -> {
                    mLocalPhase = LocalPhase.NONE;
                    mErrorMessage = getString(
                            R.string.cloyuri_ota_invalid_package,
                            e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                    render();
                });
            }
        });
    }

    private void validateAndStageCard(@NonNull CloyuriOtaPackageParser.ParsedPackage pkg) {
        if (!isAdded()) return;
        final String preDevice = pkg.getPreDevice();
        if (!TextUtils.isEmpty(preDevice) && !TextUtils.equals(preDevice, Build.DEVICE)) {
            cleanupStagedZipQuietly();
            mLocalPhase = LocalPhase.NONE;
            mErrorMessage = getString(R.string.cloyuri_ota_device_mismatch, preDevice, Build.DEVICE);
            render();
            return;
        }
        final String preInc = pkg.getPreBuildIncremental();
        final String curInc = SystemProperties.get(
                "ro.build.version.incremental", Build.VERSION.INCREMENTAL);
        if (!TextUtils.isEmpty(preInc) && !TextUtils.equals(preInc, curInc)) {
            cleanupStagedZipQuietly();
            mLocalPhase = LocalPhase.NONE;
            mErrorMessage = getString(R.string.cloyuri_ota_incremental_base_mismatch, preInc, curInc);
            render();
            return;
        }

        mReadyPackage = pkg;
        mActiveTargetVersion = "CloyuriOS " + pkg.getTargetVersion();
        final String type = getString(pkg.isIncremental()
                ? R.string.cloyuri_ota_pkg_type_incremental
                : R.string.cloyuri_ota_pkg_type_full);
        mActiveTargetMeta = type + " · "
                + Formatter.formatFileSize(requireContext(), pkg.file.length())
                + " · " + pkg.getSecurityPatch();
        mLocalPhase = LocalPhase.LOCAL_READY;
        mErrorMessage = null;
        render();
    }

    private void copyUriToStagedZip(@NonNull Context context, @NonNull Uri uri) throws IOException {
        if (!OTA_STAGING_DIR.exists() && !OTA_STAGING_DIR.mkdirs()) {
            throw new IOException("Cannot access " + OTA_STAGING_DIR);
        }
        final ContentResolver cr = context.getContentResolver();
        long totalSize = -1L;
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                totalSize = c.getLong(0);
            }
        } catch (Exception ignored) {
        }

        if (OTA_STAGED_ZIP.exists()) OTA_STAGED_ZIP.delete();
        final byte[] buf = new byte[256 * 1024];
        long copied = 0L;
        int lastPct = -1;
        try (InputStream in = cr.openInputStream(uri);
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(OTA_STAGED_ZIP))) {
            if (in == null) throw new IOException("Unable to open file");
            int n;
            while ((n = in.read(buf)) > 0) {
                if (sTransferCancelled.get()) return;
                out.write(buf, 0, n);
                copied += n;
                if (totalSize > 0) {
                    final int pct = (int) Math.min(100L, (copied * 100L) / totalSize);
                    if (pct != lastPct) {
                        lastPct = pct;
                        postUi(() -> {
                            mTransferPercent = pct;
                            render();
                        });
                    }
                }
            }
            out.flush();
        }
        ensureReadableByUpdateEngine(OTA_STAGED_ZIP);
    }

    private void applyParsedPackage(@NonNull CloyuriOtaPackageParser.ParsedPackage pkg) {
        bindUpdateEngine();
        if (!mBound || mUpdateEngine == null) {
            mErrorMessage = getString(R.string.cloyuri_ota_status_bind_failed);
            mLocalPhase = LocalPhase.NONE;
            render();
            return;
        }
        try {
            mErrorMessage = null;
            mPaused = false;
            mLocalPhase = LocalPhase.NONE;
            final String fileUrl = "file://" + pkg.file.getAbsolutePath();
            mUpdateEngine.applyPayload(fileUrl, pkg.payloadOffset, pkg.payloadSize, pkg.headers);
            syncSystemUpdateManager(UpdateEngine.UpdateStatusConstants.DOWNLOADING);
            render();
        } catch (Exception e) {
            Log.e(TAG, "applyPayload failed", e);
            mErrorMessage = getString(
                    R.string.cloyuri_ota_invalid_package,
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            mReadyPackage = null;
            cleanupStagedZipQuietly();
            render();
        }
    }

    private void togglePauseResume() {
        if (!mBound || mUpdateEngine == null) return;
        try {
            if (mPaused) {
                mUpdateEngine.resume();
                mPaused = false;
            } else {
                mUpdateEngine.suspend();
                mPaused = true;
            }
            render();
        } catch (Exception e) {
            Log.w(TAG, "Failed to toggle pause/resume", e);
        }
    }

    private void cancelActiveUpdate() {
        if (mLocalPhase == LocalPhase.STAGING) {
            sTransferCancelled.set(true);
            return;
        }
        if (mBound && mUpdateEngine != null) {
            try {
                mUpdateEngine.cancel();
            } catch (Exception e) {
                Log.w(TAG, "Failed to cancel UpdateEngine", e);
            }
        }
    }

    private void confirmAndReboot() {
        if (!isAdded()) return;
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.cloyuri_ota_confirm_reboot_title)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.cloyuri_ota_confirm_reboot_button, (d, w) -> {
                    final PowerManager pm = requireContext().getSystemService(PowerManager.class);
                    if (pm != null) pm.reboot(null);
                })
                .show();
    }

    private static void ensureReadableByUpdateEngine(@NonNull File file) {
        try {
            Os.chmod(file.getAbsolutePath(), 0644);
        } catch (ErrnoException e) {
            file.setReadable(true, false);
        }
    }

    private static void cleanupStagedZipQuietly() {
        try {
            if (OTA_STAGED_ZIP.exists()) OTA_STAGED_ZIP.delete();
        } catch (Exception ignored) {
        }
    }

    private void syncSystemUpdateManager(int engineStatus) {
        if (!isAdded()) return;
        try {
            final SystemUpdateManager sum =
                    requireContext().getSystemService(SystemUpdateManager.class);
            if (sum == null) return;
            final PersistableBundle info = new PersistableBundle();
            final int mapped;
            if (engineStatus == UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT) {
                mapped = SystemUpdateManager.STATUS_WAITING_REBOOT;
            } else if (engineStatus == UpdateEngine.UpdateStatusConstants.DOWNLOADING
                    || engineStatus == UpdateEngine.UpdateStatusConstants.VERIFYING
                    || engineStatus == UpdateEngine.UpdateStatusConstants.FINALIZING) {
                mapped = SystemUpdateManager.STATUS_IN_PROGRESS;
            } else {
                mapped = SystemUpdateManager.STATUS_IDLE;
            }
            info.putInt(SystemUpdateManager.KEY_STATUS, mapped);
            info.putString(SystemUpdateManager.KEY_TITLE, Build.VERSION.RELEASE_OR_PREVIEW_DISPLAY);
            sum.updateSystemUpdateInfo(info);
        } catch (Exception e) {
            Log.w(TAG, "Failed to update SystemUpdateManager", e);
        }
    }

    @NonNull
    private static String describeErrorCode(int errorCode) {
        switch (errorCode) {
            case UpdateEngine.ErrorCodeConstants.FILESYSTEM_COPIER_ERROR:
                return "Filesystem copier error";
            case UpdateEngine.ErrorCodeConstants.POST_INSTALL_RUNNER_ERROR:
                return "Post-install verification failed";
            case UpdateEngine.ErrorCodeConstants.PAYLOAD_MISMATCHED_TYPE_ERROR:
                return "Payload type mismatch";
            case UpdateEngine.ErrorCodeConstants.DOWNLOAD_TRANSFER_ERROR:
                return "Transfer error";
            case UpdateEngine.ErrorCodeConstants.PAYLOAD_HASH_MISMATCH_ERROR:
                return "Payload hash mismatch";
            case UpdateEngine.ErrorCodeConstants.PAYLOAD_SIZE_MISMATCH_ERROR:
                return "Payload size mismatch";
            case UpdateEngine.ErrorCodeConstants.DOWNLOAD_PAYLOAD_VERIFICATION_ERROR:
                return "Payload signature verification failed";
            case UpdateEngine.ErrorCodeConstants.PAYLOAD_TIMESTAMP_ERROR:
                return "Downgrade blocked";
            case UpdateEngine.ErrorCodeConstants.NOT_ENOUGH_SPACE:
                return "Not enough space";
            case UpdateEngine.ErrorCodeConstants.DEVICE_CORRUPTED:
                return "Device partitions corrupted";
            default:
                return "Error " + errorCode;
        }
    }

    private void postUi(@NonNull Runnable r) {
        mMainHandler.post(() -> {
            if (isAdded()) r.run();
        });
    }
}
