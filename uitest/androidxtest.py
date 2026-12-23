import urllib.request as q, concurrent.futures as f, json, base64, zipfile, io, hashlib, pathlib
root='https://android.googlesource.com/platform/prebuilts/misc/+/refs/heads/main/common/androidx-test/androidx/test/'
def test(name):
 with q.urlopen(root+name+'?format=JSON',timeout=8) as res:
  listing=json.loads(res.read().decode()[5:])['entries']
 print(name,listing)
 for ent in listing:
  fname=ent['name']
  if not fname.endswith(('.jar','.aar')):continue
  with q.urlopen(root+name+fname+'?format=TEXT', timeout=20) as res:
   blob=base64.b64decode(res.read()); assert hashlib.sha1(('blob %d\0'%len(blob)).encode()+blob).hexdigest()==ent['id']
   if fname.endswith('.aar'):blob=zipfile.ZipFile(io.BytesIO(blob)).read('classes.jar')
   with zipfile.ZipFile(io.BytesIO(blob)) as z:print(fname,z.namelist()[:5])
   pathlib.Path('lib',fname.split('.')[0]+'.jar').write_bytes(blob)
list(f.ThreadPoolExecutor(4).map(test,['monitor/1.7.0/','espresso/espresso-idling-resource/3.6.0/']))
