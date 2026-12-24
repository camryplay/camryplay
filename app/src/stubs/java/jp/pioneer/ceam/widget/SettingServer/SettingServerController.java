package jp.pioneer.ceam.widget.SettingServer;

public class SettingServerController {
    public static SettingServerController getInstance() { throw new RuntimeException("stub"); }
    /** 车机当前选的地图：0 腾讯，1 高德，-1 读不到。 */
    public int getMapType() { throw new RuntimeException("stub"); }
    /** 原厂声音设置里的「导航混音」：0 关，1、5 是导航低、高，2 消息，3 语音合成，4 系统提示。 */
    public int getAudioMixMode() { throw new RuntimeException("stub"); }
    /** 原厂声音设置里的「音乐衰减输出」。 */
    public int getMixATT() { throw new RuntimeException("stub"); }
}
