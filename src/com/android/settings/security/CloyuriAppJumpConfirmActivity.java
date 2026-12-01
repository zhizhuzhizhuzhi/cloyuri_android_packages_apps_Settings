// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.ActivityOptions;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.FragmentActivity;

import com.android.settings.R;

/**
 * Biometric-prompt-style bottom sheet asking whether srcPkg is allowed to open dstPkg.
 * Replays the original IntentSender seamlessly on approval.
 */
public final class CloyuriAppJumpConfirmActivity extends FragmentActivity {
    private static final String TAG = "CloyuriAppJumpConfirm";
    private static final PathInterpolator EMPHASIZED_DECEL =
            new PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f);

    private String mSrcPkg;
    private String mDstPkg;
    private IntentSender mTargetSender;
    private boolean mResultNeeded;
    private boolean mHandled;

    private View mSheet;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.cloyuri_app_jump_sheet);

        mSheet = findViewById(R.id.jump_sheet);
        final View scrim = findViewById(R.id.jump_scrim);

        final int baseBottom = dp(16);
        final int baseSide = dp(24);
        final int baseTop = dp(28);
        ViewCompat.setOnApplyWindowInsetsListener(mSheet, (v, insets) -> {
            final Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(baseSide, baseTop, baseSide, baseBottom + bars.bottom);
            return insets;
        });

        bindIntent(getIntent());

        scrim.setOnClickListener(v -> handleDeny(false));
        findViewById(R.id.jump_btn_always_allow).setOnClickListener(v -> handleAllow(true));
        findViewById(R.id.jump_btn_allow_once).setOnClickListener(v -> handleAllow(false));
        findViewById(R.id.jump_btn_always_deny).setOnClickListener(v -> handleDeny(true));
        findViewById(R.id.jump_btn_deny).setOnClickListener(v -> handleDeny(false));

        // Biometric-prompt-style upward reveal animation
        mSheet.setAlpha(0f);
        mSheet.post(() -> {
            mSheet.setTranslationY(Math.max(mSheet.getHeight(), dp(260)));
            mSheet.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(EMPHASIZED_DECEL)
                    .start();
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        bindIntent(intent);
    }

    private void bindIntent(@Nullable Intent intent) {
        if (intent == null) {
            finishImmediate();
            return;
        }
        mSrcPkg = intent.getStringExtra("src_pkg");
        mDstPkg = intent.getStringExtra("dst_pkg");
        mTargetSender = intent.getParcelableExtra(Intent.EXTRA_INTENT, IntentSender.class);
        mResultNeeded = intent.getBooleanExtra(Intent.EXTRA_RESULT_NEEDED, false);

        if (TextUtils.isEmpty(mSrcPkg) || TextUtils.isEmpty(mDstPkg)) {
            finishImmediate();
            return;
        }

        final PackageManager pm = getPackageManager();
        final String srcLabel = CloyuriSecurityStore.resolveAppLabel(pm, mSrcPkg);
        final String dstLabel = CloyuriSecurityStore.resolveAppLabel(pm, mDstPkg);

        ((ImageView) findViewById(R.id.jump_src_icon)).setImageDrawable(loadIcon(pm, mSrcPkg));
        ((ImageView) findViewById(R.id.jump_dst_icon)).setImageDrawable(loadIcon(pm, mDstPkg));
        ((TextView) findViewById(R.id.jump_title)).setText(
                getString(R.string.cloyuri_sec_jump_prompt_title, srcLabel, dstLabel));
    }

    private Drawable loadIcon(PackageManager pm, String pkg) {
        try {
            return pm.getApplicationIcon(pkg);
        } catch (Exception e) {
            return pm.getDefaultActivityIcon();
        }
    }

    private boolean canPersistRule() {
        // Anti-spoofing: only persist rules when IntentSender creator matches srcPkg
        return mTargetSender != null && mSrcPkg != null
                && mSrcPkg.equals(mTargetSender.getCreatorPackage());
    }

    private void handleAllow(boolean always) {
        if (mHandled) return;
        mHandled = true;
        if (always && canPersistRule()) {
            CloyuriSecurityStore.setJumpRule(this, mSrcPkg, mDstPkg, true);
        } else {
            CloyuriSecurityStore.grantOnceJump(this, mSrcPkg, mDstPkg);
        }
        if (mTargetSender != null) {
            try {
                final Intent fillIn = new Intent();
                final int flagsMask = mResultNeeded ? Intent.FLAG_ACTIVITY_FORWARD_RESULT : 0;
                final int flagsValues = mResultNeeded ? Intent.FLAG_ACTIVITY_FORWARD_RESULT : 0;
                final ActivityOptions opts = ActivityOptions.makeBasic();
                opts.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                startIntentSender(
                        mTargetSender, fillIn, flagsMask, flagsValues, 0, opts.toBundle());
            } catch (Exception e) {
                Log.w(TAG, "Failed to replay approved jump " + mSrcPkg + " -> " + mDstPkg, e);
            }
        }
        finishImmediate();
    }

    private void handleDeny(boolean always) {
        if (mHandled) return;
        mHandled = true;
        if (always && canPersistRule()) {
            CloyuriSecurityStore.setJumpRule(this, mSrcPkg, mDstPkg, false);
        }
        if (!TextUtils.isEmpty(mSrcPkg) && !TextUtils.isEmpty(mDstPkg)) {
            CloyuriSecurityStore.recordBlockedJump(this, mSrcPkg, mDstPkg);
        }
        setResult(RESULT_CANCELED);
        animateDismiss();
    }

    @Override
    public void onBackPressed() {
        handleDeny(false);
    }

    private void animateDismiss() {
        if (mSheet == null) {
            finishImmediate();
            return;
        }
        mSheet.animate()
                .translationY(Math.max(mSheet.getHeight(), dp(260)))
                .alpha(0f)
                .setDuration(140L)
                .withEndAction(this::finishImmediate)
                .start();
    }

    private void finishImmediate() {
        finish();
        overridePendingTransition(0, 0);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
