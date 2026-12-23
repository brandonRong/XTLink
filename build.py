"""Windows build of XT Link with a JDK, Android SDK (platform 35) and Python 3."""
import os,subprocess,zipfile,shutil,sys,secrets,pathlib,ctypes,hashlib
from ctypes import wintypes as w
from pathlib import Path
base=Path(__file__).resolve().parent
os.chdir(base)
tools=Path(os.getenv('XT_TOOLS',base/'tools'))
sdk=Path(os.environ.get('ANDROID_HOME',os.environ.get('ANDROID_SDK_ROOT','sdk')))
bt=Path(os.environ.get('XT_BUILD_TOOLS',sdk/'build-tools'/'35.0.0'))
def pick(component, fallback):
 path=tools/component
 return path if path.is_file() else fallback
platform=base/'tools/android.jar'
if not platform.is_file():platform=pick('android.jar',sdk/'platforms'/'android-35'/'android.jar')
packager=pick('aapt2.exe',bt/'aapt2.exe')
align=pick('zipalign.exe',bt/'zipalign.exe')
dexer=pick('r8-8.3.8.jar',bt/'lib'/'d8.jar')
apk_signer=pick('apksigner.jar',bt/'lib'/'apksigner.jar')
jdk=Path(os.getenv("JAVA_HOME",r"C:\Program Files\JetBrains\PyCharm 2025.3.5\jbr"))/'bin'
def run(*args,env=None):
 subprocess.run([str(v) for v in args],check=True,env=env)
out=base/'build'
out.mkdir(exist_ok=True)
for d in ('classes','dex'):
 folder=out/d
 if folder.is_dir() and folder.resolve().parent==out.resolve() and out.resolve().parent==base:
  for f in folder.rglob('*'):
   if f.is_file() and f.suffix in ('.class','.dex'):f.unlink()
 folder.mkdir(exist_ok=True)
java=jdk/'java.exe'
def resources():
 run(packager,'compile','--dir','res','-o',out/'res.zip')
 run(packager,'link','-o',out/'base.apk','--manifest','AndroidManifest.xml','-I',platform,'--java',out/'gen',out/'res.zip')
def compile_classes():
 files=[*Path('src').rglob('*.java'),*(out/'gen').rglob('*.java')]
 run(jdk/'javac.exe','-J-Dfile.encoding=UTF-8','-encoding','UTF-8','-Xlint:-options','--release','8','-classpath',platform,'-d',out/'classes',*files)
 with zipfile.ZipFile(out/'classes.jar','w') as z:
  for f in sorted((out/'classes').rglob('*.class')):z.write(f,f.relative_to(out/'classes'))
 run(java,'-cp',dexer,'com.android.tools.r8.D8','--release','--min-api','29','--lib',platform,'--output',out/'dex',out/'classes.jar')
 shutil.copyfile(out/'base.apk',out/'unsigned.apk')
 with zipfile.ZipFile(out/'unsigned.apk','a') as z:z.write(out/'dex/classes.dex','classes.dex')
 run(align,'-f','4',out/'unsigned.apk',out/'aligned.apk')
class Blob(ctypes.Structure):
 _fields_=[('size',w.DWORD),('data',ctypes.c_void_p)]
def dpapi(data,decode):
 buf=ctypes.create_string_buffer(data)
 src=Blob(len(data),ctypes.cast(buf,ctypes.c_void_p))
 dest=Blob()
 fn=ctypes.windll.crypt32.CryptUnprotectData if decode else ctypes.windll.crypt32.CryptProtectData
 if not fn(ctypes.byref(src),None,None,None,None,1,ctypes.byref(dest)): raise ctypes.WinError()
 try:return ctypes.string_at(dest.data,dest.size)
 finally:ctypes.windll.kernel32.LocalFree(ctypes.c_void_p(dest.data))
def sign():
 # Run with XT_KEY_DIR set to a persistent, private user directory.
 directory=Path(os.environ['XT_KEY_DIR'])
 directory.mkdir(parents=True,exist_ok=True)
 key=directory/'xtlink.p12'
 locked=directory/'xtlink.dpapi'
 if key.exists() and not locked.exists():raise Exception("Missing password file")
 if not locked.exists():
  with locked.open('xb') as f:f.write(dpapi(secrets.token_urlsafe(36).encode(),False))
 env=dict(os.environ,XT_PASSWORD=dpapi(locked.read_bytes(),True).decode())
 if not key.exists():
  run(jdk/'keytool.exe','-genkeypair','-alias','xtlink','-dname','CN=XT Link Local','-keyalg','EC','-groupname','secp256r1','-validity','12000','-keystore',key,'-storetype','PKCS12','-storepass:env','XT_PASSWORD','-keypass:env','XT_PASSWORD',env=env)
 apk=out/'XTLink-1.3.apk'
 signer=[java,'--enable-native-access=ALL-UNNAMED','-jar',apk_signer]
 run(*signer,'sign','--ks',key,'--ks-key-alias','xtlink','--ks-pass','env:XT_PASSWORD','--key-pass','env:XT_PASSWORD','--v4-signing-enabled','false','--out',apk,out/'aligned.apk',env=env)
 run(*signer,'verify','--verbose','--print-certs',apk)
 run(align,'-c','4',apk)
 run(packager,'dump','badging',apk)
 with zipfile.ZipFile(apk) as z:
  assert z.testzip() is None
  assert {'AndroidManifest.xml','resources.arsc','classes.dex'}<=set(z.namelist())
  assert z.getinfo('resources.arsc').compress_type==0
  print(z.namelist())
 print('sha256',hashlib.sha256(apk.read_bytes()).hexdigest())
resources()
if 'res' not in sys.argv:compile_classes()
if 'sign' in sys.argv:sign()
