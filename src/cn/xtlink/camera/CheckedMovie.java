package cn.xtlink.camera;

import java.io.*;

/** Check MOV/MP4 top-level boxes as the bytes pass to MediaStore, with no video decode. */
final class CheckedMovie extends OutputStream {
    private final OutputStream out;
    private final CheckedPhoto.Progress report;
    private final byte[] header=new byte[16];
    private int used,need=8;
    private long count,left,openPayload;
    private boolean media,metadata,toEnd;
    CheckedMovie(OutputStream out,CheckedPhoto.Progress report){this.out=out;this.report=report;}
    long bytes(){return count;}
    private long uint(int pos){
        long n=0;
        for(int i=pos;i<pos+4;i++)n=n*256+(header[i]&255);
        return n;
    }
    private void box()throws IOException{
        long size=uint(0);
        if(size==1){
            if(need==8){need=16;return;}
            if((header[8]&128)!=0)throw new IOException("视频分段过大");
            size=(uint(8)<<32)|uint(12);
            if(size<16)throw new IOException("无效的视频扩展长度");
        }
        if(size!=0 && size<need)throw new IOException("无效的视频分段长度");
        int type=(int)uint(4);
        toEnd=size==0;
        left=toEnd?0:size-need;
        if(type==0x6d646174 && (toEnd || left>0))media=true; // mdat
        if(type==0x6d6f6f76 && (toEnd || left>=8))metadata=true; // moov
        need=8;used=0;
    }
    @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
    @Override public void write(byte[] b,int off,int len)throws IOException{
        int pos=off,end=off+len;
        while(pos<end){
            if(toEnd){openPayload+=end-pos;break;}
            if(left>0){int n=(int)Math.min(left,end-pos);left-=n;pos+=n;continue;}
            int n=Math.min(need-used,end-pos);
            System.arraycopy(b,pos,header,used,n);used+=n;pos+=n;
            if(used==need)box();
        }
        out.write(b,off,len);count+=len;report.onProgress(count);
    }
    void finish(long expected)throws IOException{
        if(expected>0 && expected!=count || used!=0 || left!=0 || !media || !metadata ||
                toEnd && (openPayload==0 || expected<=0))
            throw new IOException("视频不完整或格式不支持，未写入相册");
        out.flush();
    }
    @Override public void close()throws IOException{out.close();}
}
