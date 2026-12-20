package jp.pioneer.ceam.handler;

import java.lang.ref.WeakReference;

public class GpsChipsController {
    public static class GC_Speed {
        public int interval;
        public byte reverse;
        public float speed;
        public long ticTime;
    }

    private static final GpsChipsController it = new GpsChipsController();
    public static volatile WeakReference<GpsChipsListener> listener;
    public static GpsChipsController getInstance() { return it; }
    public void registerListener(WeakReference<GpsChipsListener> l) { listener = l; }
}
