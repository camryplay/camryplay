package jp.pioneer.ceam.MeterService;

public class MeterNaviInfo {
    int naviState, guideState, dir, exit, distance, type, arrive = 99, drawing = 99;
    float heading = 99f;
    String road;
    public void setNaviState(int v) { naviState = v; }
    public void setGuideState(int v) { guideState = v; }
    public void setGuideDir(int v) { dir = v; }
    public void setRoundAboutNum(int v) { exit = v; }
    public void setNextRdDistance(int v) { distance = v; }
    public void setNaviInfoType(int v) { type = v; }
    public void setNextRdName(String v) { road = v; }
    public void setArriveEventType(int v) { arrive = v; }
    public void setMapDrawingMode(int v) { drawing = v; }
    public void setVehicleDir(float v) { heading = v; }
}
