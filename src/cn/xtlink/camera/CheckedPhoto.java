package cn.xtlink.camera;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** Streaming validation for JPEG and original RAF, without recoding pixels or EXIF. */
final class CheckedPhoto extends OutputStream {
    interface Progress { void onProgress(long written) throws IOException; }
    private final OutputStream target;
    private final Progress report;
    private final byte[] header=new byte[16];
    private long count, eoi;
    private int prev=-1;
    CheckedPhoto(OutputStream target, Progress report){this.target=target;this.report=report;}
    public void write(int b) throws IOException { write(new byte[]{(byte)b},0,1); }
    public void write(byte[] b,int off,int len) throws IOException {
        if(len==0)return;
        if(count<header.length)System.arraycopy(b,off,header,(int)count,Math.min(len,header.length-(int)count));
        if((header[0]&255)==255){
            for(int j=off+len-1,k=Math.max(off+1,off+len-65538);j>=k;--j){
                if(b[j]==(byte)217 && b[j-1]==(byte)255){eoi=count+j-off+1;break;}
            }
            if(eoi<=count && prev==255 && (b[off]&255)==217)eoi=count+1;
        }
        prev=b[off+len-1]&255;
        target.write(b,off,len);count+=len;report.onProgress(count);
    }
    void finish(long size,boolean raw)throws IOException{
        if(count<16 || (size>0 && size!=count))throw new IOException("文件长度不符，已取消保存");
        if(raw){
            if(!new String(header,StandardCharsets.US_ASCII).equals("FUJIFILMCCD-RAW "))
                throw new IOException("无效的 RAF 文件");
        }else if(header[0]!=(byte)255 || header[1]!=(byte)216 || header[2]!=(byte)255 || eoi==0 || count-eoi>65536)
            throw new IOException("JPEG 数据不完整，已取消保存");
        target.flush();
    }
    public void close()throws IOException{target.close();}
}
