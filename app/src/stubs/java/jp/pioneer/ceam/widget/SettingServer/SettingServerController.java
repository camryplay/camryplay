package jp.pioneer.ceam.widget.SettingServer;

public class SettingServerController {
    public static SettingServerController getInstance() { throw new RuntimeException("stub"); }
    /** 车机当前选的地图：0 腾讯，1 高德，-1 读不到。 */
    public int getMapType() { throw new RuntimeException("stub"); }
    /** 声音设置里的「导航混音」：1 音乐衰减输出，0 直混。 */
    public int getMixATT() { throw new RuntimeException("stub"); }
    /** 返回 1 是收下了。 */
    public int setMixATT(int value) { throw new RuntimeException("stub"); }
}
