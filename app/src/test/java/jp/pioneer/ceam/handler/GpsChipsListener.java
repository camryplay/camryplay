package jp.pioneer.ceam.handler;

import android.os.Looper;

public class GpsChipsListener {
    public GpsChipsListener(Looper looper) { }
    public void OnSpeedChanged(GpsChipsController.GC_Speed speed) { }
    public void OnGyroscopeInfoChanged(GpsChipsController.GC_Gyro gyro) { }
}
