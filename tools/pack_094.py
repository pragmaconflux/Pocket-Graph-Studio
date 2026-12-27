"""Build the direct 2x RGB models and GLES coefficients from pinned weights.
Requires numpy, onnx and onnxruntime. Run from the repository root."""
from pathlib import Path
from hashlib import sha256
import urllib.request
import io
import numpy as np
import onnx
from onnx import helper as H, numpy_helper as N
import onnxruntime as ort

root=Path('app/src/main/assets')
out=root/'studio94'
out.mkdir(exist_ok=True)
revision='64914665c45893135c9e50c1c296170a121b9f77'
url=f'https://raw.githubusercontent.com/nihui/waifu2x-ncnn-vulkan/{revision}/models/models-upconv_7_'
def checked(data,digest):
    if sha256(data).hexdigest()!=digest: raise ValueError("Wrong input model")
    return data

def write_gpu(name,layers):
    with (out/(name+'.bin')).open('wb') as f:
        for W,B,slope in layers:
            co,ci,h,w=W.shape
            assert co%4==0 and h==w==3
            ci4=(ci+3)//4
            B.astype('<f4').tofile(f)
            W=np.pad(W,((0,0),(0,ci4*4-ci),(0,0),(0,0)))
            W.reshape(co//4,4,ci4,4,3,3).transpose(0,4,5,2,1,3).astype('<f4').tofile(f)
            np.broadcast_to(slope,(co,)).astype('<f4').tofile(f)

def build(name,source,digest):
    stream=io.BytesIO(checked(urllib.request.urlopen(url+source+'/scale2.0x_model.bin',timeout=60).read(),digest))
    def read(n,dtype='<f4'):
        return np.frombuffer(stream.read(n*np.dtype(dtype).itemsize),dtype).astype(np.float32)
    layers=[]
    ci=3
    for i,co in enumerate([16,32,64,128,128,256,3]):
        assert stream.read(4)==b'Gk0\x01'
        k=3 if i<6 else 4
        W=read(ci*co*k*k,'<f2').reshape(co,ci,k,k)
        B=read(co)
        if i<6: layers.append((W,B,0.1))
        else:
            # Project the stride-two transposed convolution into four subpixel channels.
            last=np.zeros((3,2,2,ci,3,3),np.float32)
            for y in range(4):
                for x in range(4):
                    last[:,(y+1)%2,(x+1)%2,:,2-(y+1)//2,2-(x+1)//2]=W[:,:,y,x]
            layers.append((last.reshape(12,ci,3,3),np.repeat(B,4),1.))
        ci=co
    assert not stream.read()
    def graph(original):
        nodes=[];params=[]
        x='input'
        for i,(kernel,bias,_) in enumerate(layers):
            a,b,y=f'w{i}',f'b{i}',f'y{i}'
            if original and i==6:
                kernel,bias=W.transpose(1,0,2,3),B
                nodes.append(H.make_node('ConvTranspose',[x,a,b],['output'],pads=[3]*4,strides=[2,2]))
            else:
                nodes.append(H.make_node('Conv',[x,a,b],[y],pads=[0 if original else 1]*4))
                x=f'x{i}'
                if i<6:nodes.append(H.make_node('LeakyRelu',[y],[x],alpha=.1))
                else:nodes.append(H.make_node('DepthToSpace',[y],['output'],blocksize=2,mode='CRD'))
            params.extend([N.from_array(kernel,a),N.from_array(bias,b)])
        def tensor(key):return [H.make_tensor_value_info(key,1,[1,3,None,None])]
        model=H.make_model(H.make_graph(nodes,name,tensor("input"),tensor("output"),params),opset_imports=[H.make_opsetid('',13)])
        model.ir_version=8
        onnx.checker.check_model(model)
        return model.SerializeToString()
    optimized=graph(False)
    pixels=np.random.default_rng(7).random((1,3,48,48),dtype=np.float32)
    def run(blob):return ort.InferenceSession(blob,providers=['CPUExecutionProvider']).run(None,{'input':pixels})[0]
    delta=np.abs(run(graph(True))-run(optimized)[:,:,14:-14,14:-14]).max()
    print(name,"native 2x vs subpixel max error",delta)
    assert delta<0.0001
    (out/(name+'.onnx')).write_bytes(optimized)
    write_gpu(name,layers)

if __name__=='__main__':
    build('photo2','photo','25a2bb25b29e43e63179aac216cd87690791243a436328506d4ef9fca88ee962')
    build('anime2','anime_style_art_rgb','27d880903ff81390a3b4a900b67af3381c465279e34297546c9a58781855f7ef')
    g=onnx.load_model_from_string(checked((root/'studio60/realesr.onnx').read_bytes(),
        'a946f7a9397021b9b6b7e71df3d2821b04cc09ff244423b7ca79cb191ce4a00e')).graph
    weights={w.name:N.to_array(w) for w in g.initializer}
    layers=[]
    for i in range(0,67,2):
        op=g.node[i]
        assert op.op_type=='Conv'
        layers.append((weights[op.input[1]],weights[op.input[2]],weights[g.node[i+1].input[1]].flatten() if i<66 else 1.))
    write_gpu('realesr',layers)

