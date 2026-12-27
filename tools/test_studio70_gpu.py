from pathlib import Path
import sys,numpy as np,moderngl as gl,onnxruntime as ort
a=Path(sys.argv[1]);root=a/'studio70'
env=gl.create_standalone_context(require=430)
s=env.compute_shader((root/'sr.comp').read_text().replace('#version 310 es','#version 430').replace('precision highp float;','').replace('precision highp int;',''))
x=np.random.default_rng(42).random((224,224),dtype=np.float32)
f=np.zeros((224,224,4),np.float32);f[:,:,0]=x
buf=[env.buffer(reserve=224*224*64*4) for i in range(2)]
buf[0].write(f.tobytes())
params=env.buffer((root/'sr-gpu.bin').read_bytes());params.bind_to_storage_buffer(2)
s["edge"].value=224
s["rgb"].value=0
offset=0
for i,(m,n,r) in enumerate([(1,16,2),(16,16,1),(16,8,1),(8,3,1)]):
 buf[i%2].bind_to_storage_buffer(0);buf[1-i%2].bind_to_storage_buffer(1)
 for k,v in zip(('offset4','inputs4','outputs4','radius'),(offset,m,n,r)):s[k].value=v
 s.run(28,28,n);env.memory_barrier()
 offset+=n+n*m*4*(2*r+1)**2
assert offset*16==params.size
y=np.frombuffer(buf[0].read(224*224*12*4),dtype=np.float32).reshape(224,224,12)[:,:,:9].reshape(224,224,3,3).transpose(0,2,1,3).reshape(672,672)
target=ort.InferenceSession(str(a/'studio54/sr.onnx')).run(None,{'input':x[None,None]})[0].squeeze()
print('GPU vs CPU',env.info['GL_RENDERER'],np.max(abs(target-y)),np.mean(abs(target-y)))
assert np.max(abs(target-y))<0.002
mask=ort.InferenceSession(str(root/'u2netp.onnx')).run(['1959'],{'input.1':np.random.default_rng(123).normal(size=(1,3,320,320)).astype('f')})[0]
assert mask.shape==(1,1,320,320) and np.isfinite(mask).all()
print('U2Net inference',mask.shape)
