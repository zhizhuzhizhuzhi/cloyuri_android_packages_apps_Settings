/*
 * Copyright (C) 2026 CloyuriOS
 */

package com.android.settings.system;

import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.SharedPreferences;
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
import android.os.UserHandle;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.android.settings.system.CloyuriOtaSession.Phase;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.IOException;

/** Local and online A/B updates. Each installation and reboot is user initiated. */
public class CloyuriSystemUpdateFragment extends InstrumentedFragment {
    private static final int ERROR_CODE_USER_CANCELED = 48;
    private static final String TAG = "CloyuriSystemUpdate";

    private final CloyuriOtaSession mSession = CloyuriOtaSession.INSTANCE;
    private final boolean mOwner = UserHandle.myUserId() == UserHandle.USER_SYSTEM;
    private boolean mHasEngineStatus;
    @Nullable private Uri mPendingUri;
    @Nullable private AlertDialog mServerDialog;
    private MaterialButton mBtnCheck;
    private MaterialButton mBtnSource;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private UpdateEngine mUpdateEngine;
    private boolean mBound = false;
    private boolean mPaused = false;
    private int mEngineStatus = UpdateEngine.UpdateStatusConstants.IDLE;
    private float mEngineProgress = 0f;

    @Nullable private String mErrorMessage;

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
            if (!isAdded() || !mBound) return;
            boolean firstReport = !mHasEngineStatus;
            mHasEngineStatus = true;
            mEngineStatus = status;
            mEngineProgress = percent;
            if (status != UpdateEngine.UpdateStatusConstants.IDLE) {
                mErrorMessage = null;
            } else {
                mPaused = false;
            }
            if (status == UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT
                    || (firstReport && status == UpdateEngine.UpdateStatusConstants.IDLE)) {
                // Reconcile a session whose completion callback was missed while detached.
                mSession.completed();
            }
            consumePendingUri();
            syncSystemUpdateManager(status);
            render();
        }

        @Override
        public void onPayloadApplicationComplete(int errorCode) {
            if (!isAdded() || !mBound) return;
            mHasEngineStatus = true;
            mPaused = false;
            mErrorMessage = null;
            if (errorCode == UpdateEngine.ErrorCodeConstants.SUCCESS) {
                mEngineStatus = UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT;
            } else {
                mEngineStatus = UpdateEngine.UpdateStatusConstants.IDLE;
                if (errorCode != ERROR_CODE_USER_CANCELED) {
                    mErrorMessage = getString(R.string.cloyuri_ota_status_error,
                            errorCode, describeErrorCode(errorCode));
                }
            }
            mSession.completed();
            syncSystemUpdateManager(mEngineStatus);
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
        mBtnCheck = root.findViewById(R.id.ota_btn_check);
        mBtnSource = root.findViewById(R.id.ota_btn_source);
        mBtnSource.setOnClickListener(v -> editServer());
        mBtnCheck.setOnClickListener(v -> {
            if (canStart()) {
                mErrorMessage = null;
                mSession.check(server());
            }
        });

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
            if (canStart()) {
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
        if (mOwner) bindUpdateEngine();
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
        mHasEngineStatus = false;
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

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mSession.state.observe(getViewLifecycleOwner(), phase -> render());
    }

    @Override
    public void onDestroyView() {
        if (mServerDialog != null) mServerDialog.dismiss();
        mServerDialog = null;
        mUpdateCard = null;
        super.onDestroyView();
    }

    private SharedPreferences preferences() {
        return requireContext().getSharedPreferences("cloyuri_ota", Context.MODE_PRIVATE);
    }

    private String server() {
        return preferences().getString("url", CloyuriOtaClient.DEFAULT_SERVER);
    }

    private boolean canStart() {
        return mOwner && mBound && mHasEngineStatus
                && mEngineStatus == UpdateEngine.UpdateStatusConstants.IDLE && mSession.canStart();
    }

    private void editServer() {
        if (!mOwner || !mSession.canStart()) return;
        EditText input = new EditText(requireContext());
        input.setSingleLine();
        input.setHint(CloyuriOtaClient.DEFAULT_SERVER);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setText(server());
        input.selectAll();
        int margin = Math.round(24 * getResources().getDisplayMetrics().density);
        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.cloyuri_ota_source)
                .setMessage(R.string.cloyuri_ota_source_hint)
                .setView(input, margin, 0, margin, 0)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.cloyuri_ota_reset, (d, w) -> {
                    if (mSession.canStart()) {
                        preferences().edit().remove("url").apply();
                        mErrorMessage = null;
                        mSession.clearOffer();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (!mSession.canStart()) {
                        dialog.dismiss();
                        return;
                    }
                    try {
                        String url = CloyuriOtaClient.normalizeServer(input.getText().toString());
                        preferences().edit().putString("url", url).apply();
                        mErrorMessage = null;
                        mSession.clearOffer();
                        dialog.dismiss();
                    } catch (IOException e) {
                        input.setError(getString(R.string.cloyuri_ota_bad_source));
                    }
                }));
        mServerDialog = dialog;
        dialog.show();
    }

    private void onLocalOtaSelected(@Nullable Uri uri) {
        if (uri == null || !isAdded() || !mOwner) return;
        // Activity results can arrive before UpdateEngine reports its first status.
        mPendingUri = uri;
        consumePendingUri();
    }

    private void consumePendingUri() {
        if (mPendingUri == null || !mHasEngineStatus || !isAdded()) return;
        Uri uri = mPendingUri;
        mPendingUri = null;
        if (canStart()) {
            mErrorMessage = null;
            mSession.local(requireContext(), uri);
        }
    }

    private void render() {
        if (!isAdded() || mUpdateCard == null) return;
        final boolean needReboot =
                mEngineStatus == UpdateEngine.UpdateStatusConstants.UPDATED_NEED_REBOOT;
        final boolean applying = isEngineRunning() || mSession.phase() == Phase.INSTALLING;
        final boolean checking = mSession.phase() == Phase.CHECKING;
        mBtnLocal.setEnabled(canStart());
        mBtnCheck.setEnabled(canStart());
        mBtnSource.setEnabled(mOwner && mSession.canStart() && !applying && !needReboot);
        mBtnCheck.setText(checking ? R.string.cloyuri_ota_checking : R.string.cloyuri_ota_check);
        final boolean card = mOwner && (needReboot || applying || mSession.transferring()
                || mSession.phase() == Phase.READY || mSession.phase() == Phase.OFFERED);
        mUpdateCard.setVisibility(card ? View.VISIBLE : View.GONE);
        mEmptyText.setVisibility(card ? View.GONE : View.VISIBLE);
        mIdleHint.setVisibility(card ? View.GONE : View.VISIBLE);
        if (!card) {
            if (!mOwner) {
                mEmptyText.setText(R.string.cloyuri_ota_owner_only);
                mIdleHint.setVisibility(View.GONE);
            } else {
                if (!TextUtils.isEmpty(mErrorMessage)) {
                    mEmptyText.setText(mErrorMessage);
                } else if (checking) {
                    mEmptyText.setText(R.string.cloyuri_ota_checking);
                } else {
                    mEmptyText.setText(mSession.message != 0 ? mSession.message
                            : R.string.cloyuri_ota_title);
                }
                mIdleHint.setText(getString(R.string.cloyuri_ota_hint, server()));
            }
            return;
        }

        final CloyuriOtaClient.Update offer = mSession.offer;
        final CloyuriOtaPackageParser.ParsedPackage pkg = mSession.ready;
        String title = getString(R.string.cloyuri_ota_title);
        String meta = "";
        if (pkg != null) {
            title = "CloyuriOS " + pkg.getTargetVersion();
            final String type = getString(pkg.isIncremental()
                    ? R.string.cloyuri_ota_pkg_type_incremental : R.string.cloyuri_ota_pkg_type_full);
            meta = type + " · " + Formatter.formatFileSize(requireContext(), pkg.file.length())
                    + " · " + pkg.getSecurityPatch();
        } else if (offer != null) {
            title = "CloyuriOS " + offer.version;
            meta = Formatter.formatFileSize(requireContext(), offer.size) + " · " + offer.url.getHost()
                    + (offer.notes.isEmpty() ? "" : "\n" + offer.notes);
        }
        mCardTitle.setText(title);
        mCardMeta.setVisibility(meta.isEmpty() ? View.GONE : View.VISIBLE);
        mCardMeta.setText(meta);
        mCardProgress.setVisibility(View.GONE);
        mCardPercent.setText("");
        mCardBtnPrimary.setEnabled(true);
        if (needReboot) {
            mCardStatus.setText(R.string.cloyuri_ota_status_need_reboot);
            mCardMeta.setVisibility(View.VISIBLE);
            mCardMeta.setText(R.string.cloyuri_ota_status_need_reboot_desc);
            setCardButtons(null, null, getString(R.string.cloyuri_ota_reboot_title),
                    v -> confirmAndReboot());
        } else if (applying) {
            mCardStatus.setText(mPaused
                    ? getString(R.string.cloyuri_ota_status_paused)
                    : engineStatusLabel(mEngineStatus));
            showProgress(Math.max(0, Math.min(100, Math.round(mEngineProgress * 100f))));
            setCardButtons(getString(R.string.cloyuri_ota_cancel_title), v -> cancelActiveUpdate(),
                    getString(mPaused ? R.string.cloyuri_ota_resume_title
                            : R.string.cloyuri_ota_pause_title), v -> togglePauseResume());
        } else if (mSession.transferring()) {
            boolean verifying = mSession.phase() == Phase.VERIFYING;
            mCardStatus.setText(verifying ? R.string.cloyuri_ota_status_verifying
                    : offer == null ? R.string.cloyuri_ota_status_staging
                            : R.string.cloyuri_ota_downloading);
            showProgress(verifying ? 0 : mSession.progress);
            setCardButtons(null, null, getString(R.string.cloyuri_ota_cancel_title),
                    v -> mSession.cancel());
        } else if (mSession.phase() == Phase.OFFERED && offer != null) {
            mCardStatus.setText(R.string.cloyuri_ota_available);
            setCardButtons(getString(R.string.cloyuri_ota_cancel_title), v -> mSession.cancel(),
                    getString(R.string.cloyuri_ota_download), v -> {
                        if (canStart()) mSession.download(offer);
                    });
            mCardBtnPrimary.setEnabled(canStart());
        } else if (mSession.phase() == Phase.READY && pkg != null) {
            mCardStatus.setText(R.string.cloyuri_ota_status_ready_install);
            setCardButtons(getString(R.string.cloyuri_ota_cancel_title), v -> mSession.cancel(),
                    getString(R.string.cloyuri_ota_install_button), v -> applyParsedPackage(pkg));
            mCardBtnPrimary.setEnabled(mBound && mHasEngineStatus
                    && mEngineStatus == UpdateEngine.UpdateStatusConstants.IDLE);
        }
    }

    private void showProgress(int percent) {
        mCardPercent.setText(percent > 0 ? (percent + "%") : "");
        mCardProgress.setVisibility(View.VISIBLE);
        mCardProgress.setIndeterminate(percent <= 0);
        if (percent > 0) mCardProgress.setProgress(percent);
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

    private void applyParsedPackage(@NonNull CloyuriOtaPackageParser.ParsedPackage pkg) {
        if (!mOwner || !mBound || !mHasEngineStatus || mUpdateEngine == null
                || mEngineStatus != UpdateEngine.UpdateStatusConstants.IDLE
                || !mSession.claim(pkg)) return;
        try {
            mErrorMessage = null;
            mPaused = false;
            mEngineStatus = UpdateEngine.UpdateStatusConstants.DOWNLOADING;
            mEngineProgress = 0f;
            mUpdateEngine.applyPayload("file://" + pkg.file.getAbsolutePath(), pkg.payloadOffset,
                    pkg.payloadSize, pkg.headers);
            syncSystemUpdateManager(mEngineStatus);
        } catch (Exception e) {
            Log.e(TAG, "applyPayload failed", e);
            mEngineStatus = UpdateEngine.UpdateStatusConstants.IDLE;
            mSession.completed();
            mErrorMessage = getString(R.string.cloyuri_ota_start_failed);
        }
        render();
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
}
