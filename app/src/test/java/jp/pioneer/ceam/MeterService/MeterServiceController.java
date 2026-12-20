package jp.pioneer.ceam.MeterService;

import java.util.ArrayList;
import java.util.List;

/** 测试用的假仪表：把收到的东西记下来。车机上是系统自带的那一份。 */
public class MeterServiceController {
    private static final MeterServiceController it = new MeterServiceController();
    public static final List<String> seen = new ArrayList<>();
    public static volatile boolean accept = true;

    public static MeterServiceController getInstance() { return it; }

    public boolean setSourceType(int sourceType) {
        synchronized (seen) { seen.add("source " + sourceType); }
        return accept;
    }

    public boolean setAudioIQTInfo(MeterAudioIQTInfo i) {
        synchronized (seen) { seen.add("track " + i.source + "|" + i.num + "|" + i.name + "|" + i.artist + "|" + i.album); }
        return accept;
    }

    public boolean setNaviInfo(MeterNaviInfo i) {
        synchronized (seen) { seen.add("navi state=" + i.naviState + " guide=" + i.guideState + " dir=" + i.dir + " exit=" + i.exit + " dist=" + i.distance + " type=" + i.type + " road=" + i.road); }
        return accept;
    }
}
