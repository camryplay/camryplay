package jp.pioneer.ceam.handler;

import java.lang.ref.WeakReference;

public class GpsChipsController {
    public static class GC_Speed {
        public int interval;
        public byte reverse;
        public float speed;
        public long ticTime;
    }

    public static class GC_Gyro {
        /** 离上一次多少毫秒。 */
        public int interval;
        public float valueX;
        public float valueY;
        /** 竖直轴，度每秒。 */
        public float valueZ;
    }

    private static final GpsChipsController it = new GpsChipsController();
    public static volatile WeakReference<GpsChipsListener> listener;
    public static GpsChipsController getInstance() { return it; }
    public void registerListener(WeakReference<GpsChipsListener> l) { listener = l; }
    public void removeListener(WeakReference<GpsChipsListener> l) { if (listener == l) listener = null; }
}
