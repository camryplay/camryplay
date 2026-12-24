package jp.pioneer.ceam.MediaManager;

import java.lang.ref.WeakReference;

public class MediaController {
    private static final MediaController it = new MediaController();
    public static volatile int source = 201;                 // 收音机
    public static volatile int switches;
    /** false 时像原车通话中那样，切音源不理。 */
    public static volatile boolean accept = true;
    public static volatile String mic = "com.tencent.wecarspeech";
    public static volatile WeakReference<MediaListener> listener;

    public static MediaController getInstance() { return it; }

    public int getCurSource(int display) { return source; }

    /** 车机有哪些音源，其中哪些现在能用。 */
    public static volatile int[] sources = {201, 202, 203, 204, 205, 300};
    public static volatile java.util.List<Integer> usable = java.util.Arrays.asList(201, 205, 300);

    public int[] getSourceList(int display) { return sources; }
    public int getSourceStatus(int id) { return usable.contains(id) ? 3 : 0; }

    /** 像车机那样：先返回，换好以后才通知。 */
    public int change2Source(int display, int to) {
        switches++;
        if (accept) new android.os.Handler(android.os.Looper.myLooper()).post(() -> turn(to));
        return 0;
    }

    /** 音源变了：麦克风的归属被重置。要在车机线程上调。 */
    public static void turn(int to) {
        source = to;
        mic = "com.tencent.wecarspeech";
        listener.get().onCurSourceChanged(1, to, 2, 1);
    }

    public String getCurMicToken() { return mic; }
    public boolean requestMicOn(String token) { mic = token; return true; }
    public boolean requestMicOff(String token) { mic = "com.tencent.wecarspeech"; return true; }
    public void registerListener(WeakReference<MediaListener> l) { listener = l; }
}
