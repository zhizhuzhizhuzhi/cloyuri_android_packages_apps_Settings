// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import com.android.settingslib.Utils;
import com.android.settingslib.applications.AppIconCacheManager;
import com.android.settingslib.utils.ThreadUtils;

import java.util.concurrent.Future;

/** Reuse the Settings icon cache without holding one drawable per installed application. */
final class PermissionAppIcon {
    private final ImageView mView;
    private int mGeneration;
    private Future<?> mRequest;

    PermissionAppIcon(ImageView view) {
        mView = view;
    }

    void clear() {
        ++mGeneration;
        if (mRequest != null) {
            mRequest.cancel(false);
            mRequest = null;
        }
        mView.setImageDrawable(null);
    }

    void bind(ApplicationInfo app) {
        clear();
        AppIconCacheManager cache = AppIconCacheManager.getInstance();
        Drawable cached = cache.get(app.packageName, app.uid);
        if (cached != null) {
            display(cached);
            return;
        }
        int generation = mGeneration;
        Context context = mView.getContext().getApplicationContext();
        mRequest = ThreadUtils.postOnBackgroundThread(() -> {
            Drawable icon = Utils.getBadgedIcon(context, app);
            if (icon == null) return;
            cache.put(app.packageName, app.uid, icon);
            ThreadUtils.postOnMainThread(() -> {
                if (mGeneration == generation) display(icon);
            });
        });
    }

    private void display(Drawable icon) {
        Drawable.ConstantState state = icon.getConstantState();
        mView.setImageDrawable(state == null ? icon
                : state.newDrawable(mView.getResources()).mutate());
    }
}
