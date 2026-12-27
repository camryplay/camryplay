package jp.pioneer.ceam.DataManager;

public class DataManager {
    public static DataManager getInstance() { throw new RuntimeException("车机上才有"); }
    /** 回 0 是成功。[size] 进去是缓冲区大小，出来是实际字节数。 */
    public int GetDataInfo(String key, byte[] data, Integer size) { throw new RuntimeException("车机上才有"); }
    public int SetDataInfo(String key, byte[] data, int size) { throw new RuntimeException("车机上才有"); }
}
