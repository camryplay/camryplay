package jp.pioneer.ceam.widget.MiscManager;

import java.lang.ref.WeakReference;

public class MiscController {
    public static MiscController getInstance() { throw new RuntimeException("stub"); }
    /** 返回 0 是读到了，结果写进传进去的那个对象：0 白天，1 黑夜。 */
    public native int getDayNightSts(Integer out);
    public void registerMiscManagerListener(WeakReference<MiscManagerListener> listener) { throw new RuntimeException("stub"); }
}
