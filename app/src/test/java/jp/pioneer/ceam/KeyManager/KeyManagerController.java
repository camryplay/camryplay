package jp.pioneer.ceam.KeyManager;

import android.content.Context;

import java.lang.ref.WeakReference;

/** 测试用的替身：登记了什么也不做。 */
public class KeyManagerController {
    private static final KeyManagerController it = new KeyManagerController();

    public static KeyManagerController getInstance(Context context) { return it; }

    public void registerKeyManagerListener(WeakReference<KeyManagerListener> listener, int priority) {
    }
}
