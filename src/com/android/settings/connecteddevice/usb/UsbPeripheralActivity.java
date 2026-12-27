// SPDX-License-Identifier: Apache-2.0
package com.android.settings.connecteddevice.usb;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbPortStatus;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserManager;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.android.settings.R;
import com.android.settings.Utils;

import java.io.FileDescriptor;
import java.io.InterruptedIOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Explicit foreground session. Inputs are generated only by direct control gestures;
 * no text, key sequences, device paths or file names are accepted from intents.
 */
public final class UsbPeripheralActivity extends Activity {
    static final String EXTRA_FUNCTION = "com.android.settings.usb.SESSION_FUNCTION";
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor mIo = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(6), new ThreadPoolExecutor.DiscardPolicy());
    private long mKind;
    private UsbManager mManager;
    private TextView mStatus;
    private LinearLayout mContent;
    private final Binder mSessionToken = new Binder();
    private boolean mStarted;
    private volatile boolean mReady;
    private boolean mShift;
    private final Runnable mTimeout = () -> {
        if (!mReady) fail();
    };

    private final BroadcastReceiver mState = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!mStarted) return;
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                finish();
                return;
            }
            boolean configured = intent.getBooleanExtra(UsbManager.USB_CONNECTED, false)
                    && intent.getBooleanExtra(UsbManager.USB_CONFIGURED, false)
                    && intent.getBooleanExtra(UsbManager.usbFunctionsToString(mKind), false);
            if (configured && !mReady && mManager.getCurrentFunctions() == mKind) {
                mReady = true;
                mMain.removeCallbacks(mTimeout);
                showConnected();
                if (mKind == UsbManager.FUNCTION_HID_MOUSE) {
                    buildMouse();
                } else if (mKind == UsbManager.FUNCTION_HID_KEYBOARD) {
                    buildKeyboard();
                } else {
                    text(R.string.usb_disk_warn, 19);
                }
            } else if (mReady && !configured) {
                finish();
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        mKind = getIntent().getLongExtra(EXTRA_FUNCTION, UsbManager.FUNCTION_NONE);
        mManager = getSystemService(UsbManager.class);
        if (state != null || !canConnect()) {
            finish();
            return;
        }
        getWindow().setHideOverlayWindows(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = column();
        root.setBackgroundColor(palette(android.R.color.system_surface_light,
                android.R.color.system_surface_dark));
        root.setOnApplyWindowInsetsListener((v, wi) -> {
            Insets insets = wi.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(insets.left + dp(14), insets.top + dp(12),
                    insets.right + dp(14), insets.bottom + dp(12));
            return wi;
        });
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        mContent = column();
        scroll.addView(mContent);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(
                getResources().getConfiguration().isNightModeActive() ? 0 : lightBars, lightBars);
        text(mKind == UsbManager.FUNCTION_MASS_STORAGE ? R.string.usb_mass_storage
                : mKind == UsbManager.FUNCTION_HID_MOUSE ? R.string.usb_hid_mouse
                : R.string.usb_hid_keyboard, 28);
        mStatus = text(mKind == UsbManager.FUNCTION_MASS_STORAGE
                ? R.string.usb_disk_sub : R.string.usb_hid_sub, 17);
        mStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button action = button(getString(R.string.usb_peripheral_connect));
        styleKey(action, true, true);
        action.setOnClickListener(view -> {
            if (mStarted) {
                finish();
            } else if (canConnect()) {
                mStarted = true;
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                mStatus.setText(R.string.usb_peripheral_wait);
                action.setText(R.string.usb_peripheral_stop);
                IntentFilter filter = new IntentFilter(UsbManager.ACTION_USB_STATE);
                filter.addAction(Intent.ACTION_SCREEN_OFF);
                registerReceiver(mState, filter, Context.RECEIVER_NOT_EXPORTED);
                mMain.postDelayed(mTimeout, 8000);
                try {
                    if (!mManager.setSessionPeripheral(mSessionToken, mKind)) fail();
                } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
                    fail();
                }
            } else {
                fail();
            }
        });
        root.addView(action, new LinearLayout.LayoutParams(-1, dp(60)));
    }

    private boolean canConnect() {
        if (mManager == null || !UsbManager.isSessionPeripheral(mKind)
                || Utils.isMonkeyRunning() || getSystemService(KeyguardManager.class).isKeyguardLocked()
                || getSystemService(UserManager.class)
                        .hasUserRestriction(UserManager.DISALLOW_USB_FILE_TRANSFER)) return false;
        UsbBackend backend = new UsbBackend(this);
        return backend.areFunctionsSupported(mKind)
                && backend.getDataRole() == UsbPortStatus.DATA_ROLE_DEVICE;
    }

    @Override
    protected void onPause() {
        mReady = false;
        mIo.shutdownNow();
        mMain.removeCallbacksAndMessages(null);
        if (mStarted) {
            mStarted = false;
            unregisterReceiver(mState);
            // A newer USB selection or a different session must not be reset here.
            try {
                mManager.setSessionPeripheral(mSessionToken, UsbManager.FUNCTION_NONE);
            } catch (SecurityException | IllegalStateException unavailable) {
                android.util.Log.w("UsbPeripheralActivity", "Unable to end USB session", unavailable);
            }
        }
        super.onPause();
        finish();
    }

    private void fail() {
        if (isFinishing() || isDestroyed()) return;
        Toast.makeText(this, R.string.usb_peripheral_error, Toast.LENGTH_LONG).show();
        finish();
    }

    private void showConnected() {
        mStatus.setText(R.string.usb_peripheral_ready);
        mStatus.setTextColor(palette(android.R.color.system_primary_light,
                android.R.color.system_primary_dark));
        mStatus.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private void buildMouse() {
        TextView pad = new TextView(this);
        pad.setText(R.string.usb_mouse_pad);
        pad.setGravity(Gravity.CENTER);
        pad.setFilterTouchesWhenObscured(true);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(palette(android.R.color.system_secondary_container_light,
                android.R.color.system_secondary_container_dark));
        pad.setTextColor(palette(android.R.color.system_on_secondary_container_light,
                android.R.color.system_on_secondary_container_dark));
        pad.setPadding(dp(12), dp(12), dp(12), dp(12));
        pad.setTextSize(16);
        surface.setCornerRadius(dp(26));
        pad.setBackground(surface);
        pad.setOnClickListener(v -> click(1));
        pad.setOnTouchListener(new View.OnTouchListener() {
            private float mX;
            private float mY;
            private boolean mMoved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        mX = event.getX();
                        mY = event.getY();
                        mMoved = false;
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getX() - mX;
                        float dy = event.getY() - mY;
                        if (!mMoved && Math.hypot(dx, dy)
                                < ViewConfiguration.get(v.getContext()).getScaledTouchSlop()) break;
                        mMoved = true;
                        mX = event.getX();
                        mY = event.getY();
                        send(new byte[]{0, delta(dx), delta(dy), 0}, false);
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!mMoved) v.performClick();
                        v.getParent().requestDisallowInterceptTouchEvent(false);
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        v.getParent().requestDisallowInterceptTouchEvent(false);
                        break;
                    default:
                        mMoved = true;
                        break;
                }
                return true;
            }
        });
        mContent.addView(pad, new LinearLayout.LayoutParams(-1, dp(254), 1));
        LinearLayout wheel = row();
        add(wheel, getString(R.string.usb_mouse_up), 1,
                v -> send(new byte[]{0, 0, 0, 1}, false));
        add(wheel, getString(R.string.usb_mouse_down), 1,
                v -> send(new byte[]{0, 0, 0, -1}, false));
        LinearLayout row = row();
        add(row, getString(R.string.usb_mouse_left), 1, v -> click(1));
        add(row, getString(R.string.usb_mouse_right), 1, v -> click(2));
    }

    private byte delta(float delta) {
        return (byte) Math.max(-127, Math.min(127,
                Math.round(delta * 2 / getResources().getDisplayMetrics().density)));
    }

    private void click(int mask) {
        send(new byte[]{(byte) mask, 0, 0, 0}, true);
    }

    private void buildKeyboard() {
        text(R.string.usb_kbd_layout, 14);
        for (String keys : new String[]{"1234567890", "QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM"}) {
            LinearLayout line = row();
            for (int i = 0; i < keys.length(); ++i) {
                char c = keys.charAt(i);
                int code = c >= 'A' ? c - 'A' + 4 : c == '0' ? 39 : c - '1' + 30;
                add(line, String.valueOf(c), 1, v -> key(code));
            }
        }
        LinearLayout punctuation = row();
        for (String key : new String[]{"-", "=", "[", "]", ";", "'", ",", ".", "/"}) {
            int code = switch (key) {
                case "-" -> 45;
                case "=" -> 46;
                case "[" -> 47;
                case "]" -> 48;
                case ";" -> 51;
                case "'" -> 52;
                case "," -> 54;
                case "." -> 55;
                default -> 56;
            };
            add(punctuation, key, 1, v -> key(code));
        }
        LinearLayout bottom = row();
        add(bottom, getString(R.string.usb_key_shift), 2, v -> {
            mShift = !mShift;
            v.setSelected(mShift);
            styleKey((Button) v, mShift, false);
            ((Button) v).setText((mShift ? "✓ " : "") + getString(R.string.usb_key_shift));
        });
        add(bottom, getString(R.string.usb_key_space), 3, v -> key(44));
        add(bottom, getString(R.string.usb_key_backspace), 2, v -> key(42));
        add(bottom, getString(R.string.usb_key_enter), 2, v -> key(40));
    }

    private void key(int code) {
        send(new byte[]{(byte) (mShift ? 2 : 0), 0, (byte) code, 0, 0, 0, 0, 0}, true);
    }

    private void send(byte[] report, boolean release) {
        if (!mReady || !hasWindowFocus()) return;
        mIo.execute(() -> {
            if (!mReady) return;
            FileDescriptor fd = null;
            try {
                fd = Os.open("/dev/hidg0", OsConstants.O_WRONLY | OsConstants.O_NONBLOCK
                        | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW, 0);
                if (!mReady) return;
                write(fd, report);
                if (release) write(fd, new byte[report.length]);
            } catch (ErrnoException | InterruptedIOException e) {
                mReady = false;
                mMain.post(this::fail);
            } finally {
                if (fd != null) {
                    try {
                        Os.close(fd);
                    } catch (ErrnoException ignored) { }
                }
            }
        });
    }

    private static void write(FileDescriptor fd, byte[] report)
            throws ErrnoException, InterruptedIOException {
        final long until = SystemClock.uptimeMillis() + 200;
        while (true) {
            try {
                if (Os.write(fd, report, 0, report.length) != report.length) {
                    throw new ErrnoException("Short HID report", OsConstants.EIO);
                }
                return;
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.EAGAIN || SystemClock.uptimeMillis() >= until) throw e;
                SystemClock.sleep(2);
            }
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        mContent.addView(row, new LinearLayout.LayoutParams(-1, dp(56)));
        return row;
    }

    private Button button(String title) {
        Button b = new Button(this);
        b.setText(title);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setSingleLine();
        b.setStateListAnimator(null);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, TypedValue.COMPLEX_UNIT_SP);
        b.setFilterTouchesWhenObscured(true);
        return b;
    }

    private int palette(int light, int dark) {
        return getColor(getResources().getConfiguration().isNightModeActive() ? dark : light);
    }

    private void styleKey(Button key, boolean accented, boolean pill) {
        int foreground = accented
                ? palette(android.R.color.system_on_primary_light,
                        android.R.color.system_on_primary_dark)
                : palette(android.R.color.system_on_surface_light,
                        android.R.color.system_on_surface_dark);
        GradientDrawable face = new GradientDrawable();
        face.setCornerRadius(dp(pill ? 30 : 12));
        face.setColor(accented
                ? palette(android.R.color.system_primary_light, android.R.color.system_primary_dark)
                : palette(android.R.color.system_surface_container_highest_light,
                        android.R.color.system_surface_container_highest_dark));
        RippleDrawable feedback = new RippleDrawable(
                ColorStateList.valueOf((foreground & 0x00ffffff) | 0x33000000), face, null);
        key.setBackground(new InsetDrawable(feedback, dp(2)));
        key.setTextColor(foreground);
    }

    private void add(LinearLayout row, String label, int weight, View.OnClickListener action) {
        Button b = button(label);
        styleKey(b, false, false);
        b.setOnClickListener(action);
        row.addView(b, new LinearLayout.LayoutParams(0, -1, weight));
    }

    private TextView text(int res, int sp) {
        TextView view = new TextView(this);
        view.setText(res);
        view.setTextSize(sp);
        boolean heading = sp >= 24;
        view.setAccessibilityHeading(heading);
        view.setTextColor(heading
                ? palette(android.R.color.system_on_surface_light,
                        android.R.color.system_on_surface_dark)
                : palette(android.R.color.system_on_surface_variant_light,
                        android.R.color.system_on_surface_variant_dark));
        view.setPadding(dp(6), dp(heading ? 12 : 4), dp(6), dp(heading ? 6 : 16));
        mContent.addView(view);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
