package com.treadmill.home;

import android.accessibilityservice.AccessibilityService;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/**
 * Auto-confirms the one USB-permission dialog STRIDE needs on boot.
 *
 * Why this exists: the control board enumerates during early boot, before
 * STRIDE (the home app) is alive, so Android never delivers STRIDE a
 * USB_DEVICE_ATTACHED intent and never creates the in-memory permission grant
 * that would let it open the board silently. The board reports no serial, so a
 * persistent "use by default" grant can't be saved either. A normal app cannot
 * inject the "OK" tap (that needs the system INJECT_EVENTS permission the adb
 * shell has but an app does not), and the console is a locked "user" build with
 * no root. An AccessibilityService is the only on-device, standalone,
 * reboot-persistent way left to dismiss it without a human tap.
 *
 * Scope is deliberately narrow. The manifest config only ever wakes this
 * service for SystemUI windows; this code then acts ONLY when the dialog's own
 * message text both names STRIDE and mentions the USB device — i.e. exactly the
 * "Allow the app STRIDE to access the USB device?" prompt. It clicks that
 * dialog's OK button (android:id/button1) and nothing else. It does not read,
 * log, or act on any other screen content.
 */
public class UsbGrantService extends AccessibilityService {
    private static final String TAG = "UsbGrant";
    /** Debounce: the dialog fires several content events; one click is enough. */
    private long lastClickAt = 0L;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null || !"com.android.systemui".contentEquals(pkg)) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        try {
            if (!isStrideUsbPrompt(root)) return;

            long now = SystemClock.elapsedRealtime();
            if (now - lastClickAt < 2000L) return;

            if (clickOk(root)) {
                lastClickAt = now;
                Log.i(TAG, "auto-confirmed STRIDE USB permission dialog");
            }
        } finally {
            root.recycle();
        }
    }

    /** True only for the "Allow the app STRIDE to access the USB device?" prompt. */
    private boolean isStrideUsbPrompt(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> msgs =
                root.findAccessibilityNodeInfosByViewId("android:id/message");
        if (msgs == null) return false;
        for (AccessibilityNodeInfo m : msgs) {
            if (m == null) continue;
            CharSequence t = m.getText();
            if (t == null) continue;
            String s = t.toString().toLowerCase();
            if (s.contains("usb device") && s.contains("stride")) return true;
        }
        return false;
    }

    /** Click the dialog's OK button: by framework id first, then by button text. */
    private boolean clickOk(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> byId =
                root.findAccessibilityNodeInfosByViewId("android:id/button1");
        if (byId != null) {
            for (AccessibilityNodeInfo n : byId) {
                if (perform(n)) return true;
            }
        }
        // Fallback: a clickable Button labelled OK / ALLOW.
        return clickByLabel(root);
    }

    private boolean clickByLabel(AccessibilityNodeInfo node) {
        if (node == null) return false;
        CharSequence cls = node.getClassName();
        CharSequence txt = node.getText();
        if (cls != null && txt != null && cls.toString().contains("Button")) {
            String s = txt.toString().trim();
            if (s.equalsIgnoreCase("OK") || s.equalsIgnoreCase("ALLOW")) {
                if (perform(node)) return true;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c != null) {
                boolean done = clickByLabel(c);
                c.recycle();
                if (done) return true;
            }
        }
        return false;
    }

    private boolean perform(AccessibilityNodeInfo n) {
        if (n == null) return false;
        if (n.isClickable() && n.isEnabled()) {
            return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }

    @Override
    public void onInterrupt() { }
}
