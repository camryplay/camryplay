package jp.pioneer.ceam.MeterService;

/** 仪表和 HUD 的入口。编译用的签名，见 ../../../../../README.md。 */
public class MeterServiceController {
    public static MeterServiceController getInstance() { throw new RuntimeException("stub"); }
    public void registerMeterServiceListener(java.lang.ref.WeakReference<MeterServiceListener> l) { throw new RuntimeException("stub"); }
    public boolean setAudioIQTInfo(MeterAudioIQTInfo info) { throw new RuntimeException("stub"); }
    /** 音源编号 → 能不能用。 */
    public boolean setSourceMap(java.util.HashMap<Integer, Boolean> map) { throw new RuntimeException("stub"); }
    public boolean setNaviInfo(MeterNaviInfo info) { throw new RuntimeException("stub"); }
}
