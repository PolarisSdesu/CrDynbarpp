from androguard.core.dex import DEX
from loguru import logger
import zipfile,re,pathlib
logger.remove()
z=zipfile.ZipFile('ota-analysis/MIUISystemUIPlugin.apk')
out=pathlib.Path('ota-analysis/trace')
out.mkdir(exist_ok=True)
for n in ['classes.dex','classes2.dex']:
 d=DEX(z.read(n))
 for c in d.get_classes():
  if '/dynamicisland/' not in c.get_name():continue
  name=c.get_name().split('/')[-1][:-1]
  for m in c.get_methods():
   mname=m.get_name()
   if not m.get_code():continue
   a=[i.get_name()+' '+i.get_output() for i in m.get_instructions()]
   if re.search('touch|swipe|drag|click|fling|gesture|velocity|expand|collapse|intercept|horizontal|scroll|dismiss|longpress',mname+' '+name,re.I) or any(re.search('MotionEvent;->getAction|VelocityTracker;|GestureDetector;|onFling|onScroll|onClick\(',l) for l in a):
    (out/(name+'--'+mname.replace('<','').replace('>','')+'-'+str(m.get_method_idx())+'.txt')).write_text(c.get_name()+' '+mname+m.get_descriptor()+'\n'+'\n'.join(a),encoding='utf8')
