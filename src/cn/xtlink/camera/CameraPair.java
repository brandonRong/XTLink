package cn.xtlink.camera;

import java.util.Arrays;

/** One camera chosen explicitly from its pairing-registration advertisements. */
public final class CameraPair {
    final String address, name, serial;
    final boolean xapp;
    private final byte[] registration;
    CameraPair(String address,String name,boolean xapp,byte[] registration,String serial) {
        if(registration.length!=4)throw new IllegalArgumentException("无效的配对记录");
        this.address=address;this.name=name;this.xapp=xapp;
        this.registration=registration.clone();this.serial=serial;
    }
    byte[] request(){return registration.clone();}
    CameraPair identified(String id){return new CameraPair(address,name,xapp,registration,id);}
    static CameraPair candidate(String address,String name,byte[] vendor,boolean xapp,boolean classic,boolean standby){
        // Manufacturer data does not contain the company ID in Android ScanRecord.
        if(standby || (!xapp && !classic) || vendor==null || vendor.length!=5 || vendor[0]!=2)return null;
        if(name==null || name.trim().isEmpty())name="富士相机";
        return new CameraPair(address,name,xapp,Arrays.copyOfRange(vendor,1,5),"");
    }
}
