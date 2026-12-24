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

    public static class GC_Gyro {
        /** 离上一次多少毫秒。 */
        public int interval;
        public float valueX;
        public float valueY;
        /** 竖直轴，度每秒。 */
        public float valueZ;
    }

    public static GpsChipsController getInstance() { throw new RuntimeException("stub"); }
    public void registerListener(WeakReference<GpsChipsListener> listener) { throw new RuntimeException("stub"); }
    public void removeListener(WeakReference<GpsChipsListener> listener) { throw new RuntimeException("stub"); }
}
