package jp.pioneer.ceam.MediaManager;

import java.lang.ref.WeakReference;

public class MediaController {
    public static MediaController getInstance() { throw new RuntimeException("stub"); }
    /** 现在的音源编号。[display]：1 前排。 */
    public int getCurSource(int display) { throw new RuntimeException("stub"); }
    public int[] getSourceList(int display) { throw new RuntimeException("stub"); }
    /** 3 是能用。 */
    public int getSourceStatus(int source) { throw new RuntimeException("stub"); }
    public int change2Source(int display, int source) { throw new RuntimeException("stub"); }
    /** 麦克风现在归谁（包名）。 */
    public String getCurMicToken() { throw new RuntimeException("stub"); }
    public boolean requestMicOn(String token) { throw new RuntimeException("stub"); }
    public boolean requestMicOff(String token) { throw new RuntimeException("stub"); }
    public void registerListener(WeakReference<MediaListener> listener) { throw new RuntimeException("stub"); }
}
