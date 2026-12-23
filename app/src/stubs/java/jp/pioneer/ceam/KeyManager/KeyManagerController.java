package jp.pioneer.ceam.KeyManager;

import android.content.Context;

import java.lang.ref.WeakReference;

/** 编译用的空壳，真正的类在车机的启动类路径里。 */
public class KeyManagerController {
    public static KeyManagerController getInstance(Context context) {
        throw new UnsupportedOperationException();
    }

    public void registerKeyManagerListener(WeakReference<KeyManagerListener> listener, int priority) {
    }
}
