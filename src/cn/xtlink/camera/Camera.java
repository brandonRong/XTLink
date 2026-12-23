package cn.xtlink.camera;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

public interface Camera extends Closeable {
    interface Status { void show(String message); }
    void open(Status status) throws IOException;
    List<Photo> list() throws IOException;
    void inspect(Photo p) throws IOException;
    byte[] thumbnail(Photo p) throws IOException;
    void download(Photo p, OutputStream out) throws IOException;
    @Override void close();
}
