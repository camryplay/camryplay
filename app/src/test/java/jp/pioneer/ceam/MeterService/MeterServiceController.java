package jp.pioneer.ceam.MeterService;

import java.util.ArrayList;
import java.util.List;

/** 测试用的假仪表：把收到的东西记下来。车机上是系统自带的那一份。 */
public class MeterServiceController {
    private static final MeterServiceController it = new MeterServiceController();
    public static final List<String> seen = new ArrayList<>();
    public static volatile boolean accept = true;

    /** 登记进来的监听器，测试拿它装作仪表来叫。 */
    public static volatile java.lang.ref.WeakReference<MeterServiceListener> listener;

    public static MeterServiceController getInstance() { return it; }

    public void registerMeterServiceListener(java.lang.ref.WeakReference<MeterServiceListener> l) { listener = l; }

    public boolean setAudioIQTInfo(MeterAudioIQTInfo i) {
        synchronized (seen) { seen.add("track " + i.name + "|" + i.artist + "|" + i.album); }
        return accept;
    }

    public boolean setSourceMap(java.util.HashMap<Integer, Boolean> map) {
        synchronized (seen) { seen.add("sources " + map); }
        return accept;
    }

    public boolean setNaviInfo(MeterNaviInfo i) {
        synchronized (seen) { seen.add("navi state=" + i.naviState + " guide=" + i.guideState + " dir=" + i.dir + " exit=" + i.exit + " dist=" + i.distance + " type=" + i.type + " road=" + i.road + " arrive=" + i.arrive + " draw=" + i.drawing + " head=" + i.heading); }
        return accept;
    }
}
