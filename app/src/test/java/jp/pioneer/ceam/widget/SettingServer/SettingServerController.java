package jp.pioneer.ceam.widget.SettingServer;

public class SettingServerController {
    private static final SettingServerController it = new SettingServerController();
    /** 0 腾讯，1 高德。 */
    public static volatile int mapType = 1;
    public static SettingServerController getInstance() { return it; }
    public int getMapType() { return mapType; }
    /** 导航混音：1 音乐衰减输出，0 直混。 */
    public static volatile int mixATT = 1;
    /** 车机收不收。 */
    public static volatile boolean takes = true;
    public int getMixATT() { return mixATT; }
    public int setMixATT(int value) {
        if (!takes) return 0;
        mixATT = value;
        return 1;
    }
}
