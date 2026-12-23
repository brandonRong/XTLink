import urllib.request as q, concurrent.futures as f, pathlib as p, hashlib, time
def get(path):
 a='https://repo.maven.apache.org/maven2/'+path
 dest=p.Path('lib/'+path.split('/')[-1])
 for i in range(3):
  try:
   h=q.urlopen(a+'.sha1',timeout=10).read().decode().split()[0].lower()
   if not dest.exists() or hashlib.sha1(dest.read_bytes()).hexdigest()!=h:
    t=dest.with_suffix('.tmp')
    with q.urlopen(a,timeout=60) as r,open(t,'wb') as out:
     while chunk:=r.read(1024**2):out.write(chunk)
    if hashlib.sha1(t.read_bytes()).hexdigest()!=h:raise ValueError("checksum mismatch")
    t.replace(dest)
   print('OK',dest,dest.stat().st_size,flush=True)
   return
  except Exception as e:
   print(dest,e,flush=True)
   if hasattr(e,'code'):break
   time.sleep(0.4)
 raise Exception('dependency failed '+path)
if __name__=='__main__':
 p.Path('lib').mkdir(exist_ok=True)
 libs=['org.robolectric:android-all:15-robolectric-12650502','org.robolectric:nativeruntime-dist-compat:1.0.16']
 libs += ['org.robolectric:'+a+':4.14.1' for a in ('robolectric junit annotations pluginapi resources sandbox utils utils-reflector plugins-maven-dependency-resolver shadows-framework shadowapi nativeruntime shadows-versioning').split()]
 libs+='''junit:junit:4.13.2 org.hamcrest:hamcrest-core:1.3 javax.inject:javax.inject:1 javax.annotation:javax.annotation-api:1.3.2
 org.bouncycastle:bcprov-jdk18on:1.78.1 org.conscrypt:conscrypt-openjdk-uber:2.5.2 org.yaml:snakeyaml:2.3 com.google.testparameterinjector:test-parameter-injector:1.18
 com.google.guava:guava:33.3.1-jre com.google.guava:failureaccess:1.0.2 com.google.code.findbugs:jsr305:3.0.2
 com.google.auto.value:auto-value-annotations:1.11.0 com.google.errorprone:error_prone_annotation:2.34.0 com.google.errorprone:error_prone_annotations:2.34.0
 com.almworks.sqlite4java:sqlite4java:1.0.392 com.ibm.icu:icu4j:75.1 org.checkerframework:checker-qual:3.43.0 org.jetbrains:annotations:23.0.0'''.split()
 libs+=['org.ow2.asm:'+a+':9.8' for a in ['asm','asm-commons','asm-util','asm-tree','asm-analysis']]
 paths=[g.replace('.','/')+'/'+a+'/'+v+'/'+a+'-'+v+'.jar' for g,a,v in map(lambda s:s.split(':'),libs)]
 list(f.ThreadPoolExecutor(8).map(get,paths))
