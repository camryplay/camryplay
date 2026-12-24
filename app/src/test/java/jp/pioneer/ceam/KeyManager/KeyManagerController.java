package jp.pioneer.ceam.KeyManager;

import android.content.Context;

import java.lang.ref.WeakReference;

/** 测试用的替身：把登记进来的监听器记下来，测试拿它装作车机来按键。 */
public class KeyManagerController {
    private static final KeyManagerController it = new KeyManagerController();

    public static volatile WeakReference<KeyManagerListener> listener;

    public static KeyManagerController getInstance(Context context) { return it; }

    public void registerKeyManagerListener(WeakReference<KeyManagerListener> listener, int priority) {
        KeyManagerController.listener = listener;
    }
}
