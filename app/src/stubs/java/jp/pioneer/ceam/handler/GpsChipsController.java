package jp.pioneer.ceam.handler;

import java.lang.ref.WeakReference;

public class GpsChipsController {
    public static class GC_Speed {
        public int interval;
        public byte reverse;
        /** 米每秒，倒车时是负的。 */
        public float speed;
        public long ticTime;
    }

    public static GpsChipsController getInstance() { throw new RuntimeException("stub"); }
    public void registerListener(WeakReference<GpsChipsListener> listener) { throw new RuntimeException("stub"); }
}
