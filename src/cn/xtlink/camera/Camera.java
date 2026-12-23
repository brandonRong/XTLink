package cn.xtlink.camera;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

public interface Camera extends Closeable {
    interface Status { void show(String message); }
    void open(Status status) throws IOException;
    List<Photo> list() throws IOException;
    /** Stable local partition for a source. Never put this value in a log. */
    String source();
    void inspect(Photo p) throws IOException;
    byte[] thumbnail(Photo p) throws IOException;
    /** Optional short read for the explicit on-camera rating search. */
    default byte[] header(Photo p,int maximum)throws IOException{return null;}
    /** A new, read-only snapshot. Handles can change on every refresh. */
    default List<Photo> refresh()throws IOException{return list();}
    default int slot(){return 0;}
    default boolean onCameraQueue(){return false;}
    void download(Photo p, OutputStream out) throws IOException;
    @Override void close();
}
