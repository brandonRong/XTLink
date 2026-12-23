package cn.xtlink.camera;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** Streaming validation for JPEG and original RAF, without recoding pixels or EXIF. */
final class CheckedPhoto extends OutputStream {
    interface Progress { void onProgress(long written) throws IOException; }
    private final OutputStream target;
    private final Progress report;
    private final byte[] header=new byte[16];
    private long count, eoi, scanStart;
    private int prev=-1;
    private int state,marker,skip,dimensionBytes,width,height,segmentLength;
    long bytes(){return count;}
    int width(){return dimensionBytes==5?width:0;}
    int height(){return dimensionBytes==5?height:0;}

    // The first SOF outside APP segments describes the image, not the embedded EXIF thumbnail.
    private void dimensions(byte[] data,int off,int length){
        int start=off,end=off+length;
        while(off<end && state>=0){
            if(skip>0){int n=Math.min(skip,end-off);off+=n;skip-=n;continue;}
            int b=data[off++]&255;
            switch(state){
                case 0:state=b==255?1:-1;break;
                case 1:
                    if(b==255)break;
                    if(b==216){state=0;break;}
                    if(b==217 || b==0){state=-1;break;}
                    marker=b;state=2;break;
                case 2:state=3;segmentLength=b<<8;break;
                case 3:
                    segmentLength+=b;
                    if(segmentLength<2){state=-1;break;}
                    if(marker==218){
                        // An EXIF thumbnail can end with FF D9 well before the main scan begins.
                        if(dimensionBytes==5 && segmentLength>=6)scanStart=count+off-start+segmentLength-2;
                        state=-1;
                    }else if(marker>=192 && marker<=207 && marker!=196 && marker!=200 && marker!=204)
                        state=segmentLength>=8 && dimensionBytes==0?4:-1;
                    else{skip=segmentLength-2;state=0;}
                    break;
                case 4:
                    dimensionBytes++;
                    if(dimensionBytes==2 || dimensionBytes==3)height=(height<<8)+b;
                    if(dimensionBytes>=4)width=(width<<8)+b;
                    if(dimensionBytes==5){skip=segmentLength-7;state=0;}
                    break;
            }
        }
    }
    CheckedPhoto(OutputStream target, Progress report){this.target=target;this.report=report;}
    public void write(int b) throws IOException { write(new byte[]{(byte)b},0,1); }
    public void write(byte[] b,int off,int len) throws IOException {
        if(len==0)return;
        if(count<header.length)System.arraycopy(b,off,header,(int)count,Math.min(len,header.length-(int)count));
        if((header[0]&255)==255){
            if(state>=0)dimensions(b,off,len);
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
        }else if(header[0]!=(byte)255 || header[1]!=(byte)216 || header[2]!=(byte)255 ||
                 width()==0 || height()==0 || scanStart==0 || eoi<=scanStart+2 || count-eoi>65536)
            throw new IOException("JPEG 数据不完整，已取消保存");
        target.flush();
    }
    public void close()throws IOException{target.close();}
}
