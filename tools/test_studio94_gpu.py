"""Use desktop GL 4.3 to compare the packaged ES shader with CPU ONNX."""
from pathlib import Path
import sys
import moderngl as gl
import numpy as np
import onnxruntime as ort
a=Path(sys.argv[1])
env=gl.create_standalone_context(require=430)
source=(a/'studio70/sr.comp').read_text().replace('#version 310 es','#version 430').replace('precision highp float;','').replace('precision highp int;','')
s=env.compute_shader(source)
for name in ('photo2','anime2','realesr'):
    real=name=='realesr'
    size=160
    scale=4 if real else 2
    groups=[1]+[16]*33+[12] if real else [1,4,8,16,32,32,64,3]
    rgb=np.random.default_rng(123).random((size,size,3),dtype=np.float32)
    buf=[env.buffer(reserve=size*size*max(groups)*16) for i in range(2)]
    buf[0].write(np.pad(rgb,((0,0),(0,0),(0,1))).tobytes())
    params=env.buffer((a/'studio94'/(name+'.bin')).read_bytes())
    params.bind_to_storage_buffer(2)
    offset=0
    for i,(ci,co) in enumerate(zip(groups,groups[1:])):
        buf[i%2].bind_to_storage_buffer(0)
        buf[1-i%2].bind_to_storage_buffer(1)
        for k,v in zip(('offset4','inputs4','outputs4','radius','edge','rgb'),(offset,ci,co,1,size,1)):s[k].value=v
        s.run(size//8,size//8,co)
        env.memory_barrier()
        offset+=2*co+ci*co*36
    assert offset*16==params.size
    raw=np.frombuffer(buf[(len(groups)-1)%2].read(size*size*3*scale**2*4),np.float32)
    y=raw.reshape(size,size,3,scale,scale).transpose(2,0,3,1,4).reshape(3,size*scale,size*scale)
    if real:y+=rgb.transpose(2,0,1).repeat(4,1).repeat(4,2)
    model=a/('studio60' if real else 'studio94')/(name+'.onnx')
    cpu=ort.InferenceSession(str(model),providers=['CPUExecutionProvider']).run(None,{'input':rgb.transpose(2,0,1)[None]})[0][0]
    error=np.max(abs(y-cpu))
    print(name,env.info['GL_RENDERER'],'max error',error)
    assert error<=0.004
    for b in buf+[params]:b.release()

