package jp.pioneer.ceam.MediaManager;

/** 回调在创建它的那个线程上（那个线程要有消息循环）。 */
public class MediaListener {
    public MediaListener() { throw new RuntimeException("stub"); }
    public void onCurSourceChanged(int display, int source, int state) { }
    public void onCurSourceChanged(int display, int source, int state, int reason) { }
}
