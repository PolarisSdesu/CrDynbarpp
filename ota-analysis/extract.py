import zipfile,struct,hashlib,bz2,lzma,sys
def fields(b):
 i=0
 def read():
  nonlocal i
  a=0;s=0
  while True:
   t=b[i];i+=1;a|=(t&127)<<s
   if t<128:return a
   s+=7
 while i<len(b):
  k=read()
  if k%8==0:v=read()
  elif k%8==2:
   n=read();v=b[i:i+n];i+=n
  else:raise ValueError(k)
  yield k>>3,v
z=zipfile.ZipFile('D:/PolarisS/Downloads/songyuan-ota_full-OS4.0.100.4.XGNCNXM-user-17.0-0fbb5ed111.zip')
f=z.open('payload.bin')
_,_,n,s=struct.unpack('>4sQQI',f.read(24))
manifest=list(fields(f.read(n)))
base=24+n+s
block=dict(manifest)[3]
for k,p in manifest:
 if k!=13:continue
 info=dict(fields(p));name=info[1].decode()
 if name not in sys.argv:continue
 size,digest=map(dict(fields(info[7])).__getitem__,[1,2])
 print(name,size,flush=True)
 with open('ota-analysis/'+name+'.img','w+b') as out:
  out.truncate(size)
  for key,op in fields(p):
   if key!=8:continue
   d=dict(fields(op));typ=d[1]
   if typ in (6,7):continue
   f.seek(base+d[2]);b=f.read(d[3])
   if typ==1:b=bz2.decompress(b)
   elif typ==8:b=lzma.decompress(b)
   elif typ!=0:raise ValueError(typ)
   pos=0
   for j,e in fields(op):
    if j==6:
     a=dict(fields(e));length=a[2]*block
     out.seek(a[1]*block);out.write(b[pos:pos+length]);pos+=length
  out.seek(0);assert hashlib.file_digest(out,'sha256').digest()==digest
 print(name,'OK',flush=True)
