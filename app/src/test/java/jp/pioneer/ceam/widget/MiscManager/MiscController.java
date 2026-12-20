package jp.pioneer.ceam.widget.MiscManager;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;

public class MiscController {
    private static final MiscController it = new MiscController();
    /** 0 白天，1 黑夜。 */
    public static volatile int now = 0;
    public static volatile WeakReference<MiscManagerListener> listener;
    /** 传进来的是不是系统缓存里共用的那个对象：是的话调用方就写错了。 */
    public static volatile boolean sharedObject;

    public static MiscController getInstance() { return it; }

    /** 车机上这是本地方法，直接改传进来的对象。这里照样改。 */
    @SuppressWarnings("all")
    public int getDayNightSts(Integer out) {
        if (out == Integer.valueOf(out.intValue())) sharedObject = true;
        try {
            Field f = Integer.class.getDeclaredField("value");
            f.setAccessible(true);
            f.setInt(out, now);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return 0;
    }

    public void registerMiscManagerListener(WeakReference<MiscManagerListener> l) { listener = l; }
}
