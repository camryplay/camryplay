package jp.pioneer.ceam.MeterService;

/** 回调在创建它的那个线程上（那个线程要有消息循环）。 */
public class MeterServiceListener {
    public MeterServiceListener() { throw new RuntimeException("stub"); }
    public void OnNotifySetNaviInfo() { }
    public void OnNotifySetAudioData() { }
    public void OnNotifySetAudioSource() { }
    /** 用户在仪表上选了一个音源。 */
    public void OnNotifyChangeAudioSource(int source) { }
}
