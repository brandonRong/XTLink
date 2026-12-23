package cn.xtlink.camera;

public final class Photo {
    public final int id;
    public volatile String name = "";
    public volatile long size, time;
    public volatile int format;
    public Photo(int id) { this.id=id; }
}
