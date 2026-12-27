// SPDX-License-Identifier: Apache-2.0
package com.android.settings.system;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.RecoverySystem;
import android.os.SystemProperties;
import android.provider.OpenableColumns;
import android.system.Os;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.lifecycle.MutableLiveData;

import com.android.settings.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One staging file and one worker per Settings process. Views can be recreated while a
 * transfer is running. No Activity, Fragment or user credentials are retained here.
 */
final class CloyuriOtaSession {
    enum Phase { IDLE, CHECKING, OFFERED, STAGING, VERIFYING, READY, INSTALLING }

    private static final String TAG = "CloyuriOtaSession";
    private static final File DIR = new File("/data/ota_package");
    private static final File ZIP = new File(DIR, "cloyuri_ota_package.zip");
    static final CloyuriOtaSession INSTANCE = new CloyuriOtaSession();

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mWorker = Executors.newSingleThreadExecutor();
    private final CloyuriOtaClient mClient = new CloyuriOtaClient(Build.DEVICE, Build.PRODUCT,
            SystemProperties.get("ro.cloyuri.edition"), Build.TYPE, Build.FINGERPRINT,
            Build.VERSION.INCREMENTAL, Build.TIME / 1000L);
    private final AtomicBoolean mCancelled = new AtomicBoolean();

    final MutableLiveData<Phase> state = new MutableLiveData<>(Phase.IDLE);
    CloyuriOtaClient.Update offer;
    CloyuriOtaPackageParser.ParsedPackage ready;
    int message;
    int progress;

    private CloyuriOtaSession() {}

    Phase phase() {
        return state.getValue();
    }

    boolean canStart() {
        return phase() == Phase.IDLE || phase() == Phase.OFFERED;
    }

    boolean transferring() {
        return phase() == Phase.STAGING || phase() == Phase.VERIFYING;
    }

    @MainThread
    void clearOffer() {
        if (canStart()) reset(0);
    }

    private void reset(int notice) {
        message = notice;
        progress = 0;
        ready = null;
        offer = null;
        state.setValue(Phase.IDLE);
    }

    @MainThread
    void check(String server) {
        if (!canStart()) return;
        offer = null;
        message = 0;
        state.setValue(Phase.CHECKING);
        mWorker.execute(() -> {
            try {
                CloyuriOtaClient.Update found = mClient.check(server);
                mMain.post(() -> {
                    if (phase() != Phase.CHECKING) return;
                    if (found == null) {
                        reset(R.string.cloyuri_ota_no_update);
                    } else {
                        offer = found;
                        state.setValue(Phase.OFFERED);
                    }
                });
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Update check failed: " + e.getClass().getSimpleName());
                mMain.post(() -> {
                    if (phase() == Phase.CHECKING) reset(R.string.cloyuri_ota_check_failed);
                });
            }
        });
    }

    @MainThread
    void download(CloyuriOtaClient.Update selected) {
        if (phase() != Phase.OFFERED || selected != offer) return;
        stage(null, null, selected);
    }

    @MainThread
    void local(Context context, Uri source) {
        if (!canStart() || !"content".equals(source.getScheme())) return;
        offer = null;
        stage(context.getApplicationContext(), source, null);
    }

    private void stage(Context context, Uri source, CloyuriOtaClient.Update update) {
        message = 0;
        progress = 0;
        mCancelled.set(false);
        state.setValue(Phase.STAGING);
        mWorker.execute(() -> {
            int failure = update == null ? R.string.cloyuri_ota_read_failed
                    : R.string.cloyuri_ota_download_failed;
            try {
                if (!DIR.isDirectory() && !DIR.mkdirs()) throw new IOException("Staging unavailable");
                if (ZIP.exists() && !ZIP.delete()) throw new IOException("Cannot clear staging");
                if (!ZIP.createNewFile()) throw new IOException("Cannot stage package");
                if (update == null) {
                    copyLocal(context, source);
                } else {
                    CloyuriOtaClient.download(update, ZIP, mCancelled::get, this::onProgress);
                }
                checkCancellation();
                failure = R.string.cloyuri_ota_verify_failed;
                mMain.post(() -> state.setValue(Phase.VERIFYING));
                // Null selects the installed otacerts.zip. Never trust a key from the server.
                RecoverySystem.verifyPackage(ZIP, null, null);
                checkCancellation();
                CloyuriOtaPackageParser.ParsedPackage parsed = CloyuriOtaPackageParser.parse(ZIP);
                mClient.checkMetadata(update, parsed.metadata);
                Os.chmod(ZIP.getAbsolutePath(), 0644);
                mMain.post(() -> {
                    if (mCancelled.get()) {
                        discard();
                    } else {
                        ready = parsed;
                        state.setValue(Phase.READY);
                    }
                });
            } catch (Exception e) {
                Log.w(TAG, "OTA staging failed: " + e.getClass().getSimpleName());
                deleteStagedFile();
                int notice;
                if (e instanceof CloyuriOtaClient.InsufficientSpaceException) {
                    notice = R.string.cloyuri_ota_no_space;
                } else if (e instanceof CloyuriOtaClient.BaseMismatchException) {
                    notice = R.string.cloyuri_ota_base_failed;
                } else {
                    notice = failure;
                }
                mMain.post(() -> reset(mCancelled.get() ? 0 : notice));
            }
        });
    }

    private void onProgress(int percent) {
        mMain.post(() -> {
            progress = percent;
            state.setValue(Phase.STAGING);
        });
    }

    private void checkCancellation() throws InterruptedIOException {
        if (mCancelled.get()) throw new InterruptedIOException("Cancelled");
    }

    private void copyLocal(Context context, Uri uri) throws IOException {
        long size = -1;
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                size = cursor.getLong(0);
            }
        }
        long limit = Math.min(CloyuriOtaClient.MAX_ZIP_BYTES, DIR.getUsableSpace() - (512L << 20));
        if (size > limit || limit <= 0) throw new CloyuriOtaClient.InsufficientSpaceException();
        long copied = 0;
        int previous = -1;
        byte[] buffer = new byte[256 * 1024];
        try (InputStream in = context.getContentResolver().openInputStream(uri);
                FileOutputStream out = new FileOutputStream(ZIP)) {
            if (in == null) throw new IOException("Cannot read update");
            int n;
            while ((n = in.read(buffer)) != -1) {
                checkCancellation();
                copied += n;
                if (copied > limit) throw new CloyuriOtaClient.InsufficientSpaceException();
                out.write(buffer, 0, n);
                if (size > 0) {
                    int percent = (int) Math.min(100, copied * 100 / size);
                    if (percent != previous) {
                        previous = percent;
                        onProgress(percent);
                    }
                }
            }
            out.getFD().sync();
        }
        if (size > 0 && copied != size) throw new IOException("Incomplete update");
    }

    @MainThread
    void cancel() {
        if (transferring()) {
            mCancelled.set(true);
        } else if (phase() == Phase.READY || phase() == Phase.OFFERED) {
            discard();
        }
    }

    @MainThread
    boolean claim(CloyuriOtaPackageParser.ParsedPackage pkg) {
        if (phase() != Phase.READY || ready != pkg) return false;
        state.setValue(Phase.INSTALLING);
        return true;
    }

    @MainThread
    void completed() {
        if (phase() == Phase.INSTALLING) discard();
    }

    private void discard() {
        mWorker.execute(CloyuriOtaSession::deleteStagedFile);
        reset(0);
    }

    private static void deleteStagedFile() {
        if (ZIP.exists() && !ZIP.delete()) Log.w(TAG, "Could not remove staged update");
    }
}
