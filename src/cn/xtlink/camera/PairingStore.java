package cn.xtlink.camera;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.*;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** The registration is local to this installation. No exported data, backup or diagnostics. */
public final class PairingStore {
    private static final String ALIAS="xtlink.camera.registration.v1";
    private final SharedPreferences prefs;
    public PairingStore(Context context){prefs=context.getSharedPreferences("camera_prefs",Context.MODE_PRIVATE);}
    public boolean paired(){return prefs.contains("link");}
    public boolean automatic(){return prefs.getBoolean("on_open",true);}
    public void automatic(boolean enabled){prefs.edit().putBoolean("on_open",enabled).apply();}
    public void forget(){prefs.edit().clear().apply();}
    public SecretKey key() throws GeneralSecurityException,IOException{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        Key existing=store.getKey(ALIAS,null);
        if(existing!=null)return (SecretKey)existing;
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }
    public void save(CameraPair pair)throws GeneralSecurityException,IOException{
        if(pair.serial.isEmpty())throw new IOException("相机没有可识别的编号");
        ByteArrayOutputStream raw=new ByteArrayOutputStream();
        try(DataOutputStream fields=new DataOutputStream(raw)){
            fields.writeUTF(pair.address);fields.writeUTF(pair.name);fields.writeUTF(pair.serial);
            fields.writeBoolean(pair.xapp);fields.write(pair.request());
        }
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        ByteArrayOutputStream encoded=new ByteArrayOutputStream();
        encoded.write(cipher.getIV());encoded.write(cipher.doFinal(raw.toByteArray()));
        if(!prefs.edit().putString("link",Base64.encodeToString(encoded.toByteArray(),Base64.NO_WRAP)).commit())
            throw new IOException("无法保存配对记录");
    }
    public CameraPair load()throws GeneralSecurityException,IOException{
        byte[] payload=Base64.decode(prefs.getString("link",""),Base64.NO_WRAP);
        if(payload.length<29)throw new IOException("配对记录缺失");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,payload,0,12));
        byte[] decoded=cipher.doFinal(payload,12,payload.length-12);
        try(DataInputStream fields=new DataInputStream(new ByteArrayInputStream(decoded))){
            String address=fields.readUTF(),name=fields.readUTF(),serial=fields.readUTF();
            boolean xapp=fields.readBoolean();byte[] bytes=new byte[4];fields.readFully(bytes);
            return new CameraPair(address,name,xapp,bytes,serial);
        }finally{Arrays.fill(decoded,(byte)0);}
    }
}
