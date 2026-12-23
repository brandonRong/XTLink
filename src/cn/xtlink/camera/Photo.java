package cn.xtlink.camera;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** The numeric handle is valid only for the current camera connection. */
public final class Photo {
    public final int id;
    public volatile String name = "";
    public volatile long size, time;
    public volatile int format, width, height, storage, folder;
    volatile int slot, stars=-1;
    volatile boolean protectedFile,checkedStars;
    boolean wireless;
    // USB storage is already part of the identity. Partition the Wi-Fi gallery only when
    // firmware aliases storage IDs across two slots. Keep the existing primary-slot receipts.
    String partition(){return slot<=1 || !wireless?"":":slot-"+slot;}
    volatile int actualWidth,actualHeight;
    boolean smaller(){
        return actualWidth>0 && actualHeight>0 && width>0 && height>0 &&
                Math.max(actualWidth,actualHeight)<Math.max(width,height) &&
                Math.min(actualWidth,actualHeight)<Math.min(width,height);
    }
    String document = "";
    // Frozen after initial inspection. Wi-Fi reports its real length only in transfer mode.
    volatile String key;
    public Photo(int id) { this.id=id; }

    void identify(String source) {
        if (key!=null || name.isEmpty() || time<=0) return;
        key=digest(source+"\0"+storage+"\0"+folder+"\0"+document+"\0"+name+"\0"+time
                +"\0"+format+"\0"+width+"x"+height+"\0"+size);
    }

    static String digest(String text) {
        try {
            byte[] bytes=MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            char[] hex="0123456789abcdef".toCharArray();
            char[] result=new char[bytes.length*2];
            int i=0;
            for(byte b:bytes){result[i++]=hex[(b&255)>>>4];result[i++]=hex[b&15];}
            return new String(result);
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
