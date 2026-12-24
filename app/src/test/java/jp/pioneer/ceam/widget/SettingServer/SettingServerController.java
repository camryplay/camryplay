package jp.pioneer.ceam.widget.SettingServer;

public class SettingServerController {
    private static final SettingServerController it = new SettingServerController();
    /** 0 腾讯，1 高德。 */
    public static volatile int mapType = 1;
    public static SettingServerController getInstance() { return it; }
    public int getMapType() { return mapType; }

    public int getAudioMixMode() { return 1; }

    public int getMixATT() { return 1; }
}
