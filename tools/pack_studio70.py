from pathlib import Path
import numpy as np,onnx,sys,hashlib,shutil
p=Path(sys.argv[1]);a=p/'studio70'
assert hashlib.sha256(Path('u2netp.onnx').read_bytes()).hexdigest()=='309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8'
for f in ['u2netp.onnx','U2NET-LICENSE.txt']:shutil.copyfile(f,a/f)
m=onnx.load(p/'studio54/sr.onnx').graph
x={t.name:onnx.numpy_helper.to_array(t) for t in m.initializer}
with open(a/'sr-gpu.bin','wb') as out:
 for i in range(1,5):
  w=x['conv%d.weight'%i];b=x['conv%d.bias'%i]
  o,c,h,_=w.shape
  b=np.pad(b, (0,(-o)%4))
  w=np.pad(w,((0,(-o)%4),(0,(-c)%4),(0,0),(0,0)))
  o,c=w.shape[:2]
  # Per output group / kernel y / kernel x / input group / output lane / input lane
  w=w.reshape(o//4,4,c//4,4,h,h).transpose(0,4,5,2,1,3)
  print(b.size,w.size)
  out.write(b.astype('<f4').tobytes());out.write(w.astype('<f4').tobytes())
