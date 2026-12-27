"""Re-link from the known Studio native build without modifying the original objects.
Windows, NDK r29. By default only stage output in the build cache. --install replaces
the private runtime and its size/digest pins after ABI and capability checks.
"""
import hashlib, json, os, subprocess, shutil, re, zipfile, sys
from pathlib import Path
root=Path(__file__).resolve().parents[1]
cache=Path(os.environ['LOCALAPPDATA'])/'PocketGraph'
build=cache/'pg35/native'
dst=cache/'studio094/guidance'
dst.mkdir(parents=True,exist_ok=True)
original=build/'lib/arm64-v8a/libdit_engine.so'
def digest(f):return hashlib.sha256(f.read_bytes()).hexdigest()
if digest(original)!='de23d8c0008fd9283636c04a378a455814ef7052993c5a04d466d9f093a4656e':
    raise RuntimeError('The native input must match the 0.9.3 engine.')
item=next(i for i in json.loads((build/'compile_commands.json').read_text()) if i['file'].endswith('diffusion_engine.cpp'))
src=Path(item['file'])
modified=dst/src.name
code=src.read_text(encoding='utf8')
def change(old,new):
    global code
    if code.count(old)!=1:raise ValueError(old)
    code=code.replace(old,new)
change('#include "pg_studio.hpp"','#include "pg_studio.hpp"\n#include "pg_guidance.hpp"')
change('    auto denoise = [&](const sd::Tensor<float>& x, float sigma, int step) -> sd::guidance::GuiderOutput {',
'''    bool taper_cfg=false, acknowledged=false;
    if(version==VERSION_MOSS_IMAGE && cfg_scale>1 && guidance_schedule.empty()){
        const auto path=pgstudio::path("curve");
        if(!path.empty())if(auto f=std::fopen(path.c_str(),"rb")){
            taper_cfg=std::fgetc(f)=='1';std::fclose(f);
        }
    }
    auto denoise = [&](const sd::Tensor<float>& x, float sigma, int step) -> sd::guidance::GuiderOutput {''')
change('guided = guidance_schedule.empty() ? primary_guidance.forward(guidance_input, {}) :',
'''guided = taper_cfg ? primary_guidance.forward(guidance_input, {}, pg094::taper(cfg_scale,sigma))
            : guidance_schedule.empty() ? primary_guidance.forward(guidance_input, {}) :''')
change('auto gain=pgstudio::ratio(', 'auto gain=pg094::gain(')
change('        denoised = guided.pred * c_out + x * c_skip;', '''        if(taper_cfg && !acknowledged && !uncond_out.empty()){
            if(auto f=std::fopen(pgstudio::path("curve-ack").c_str(),"wb")){
                std::fputs("1",f); std::fclose(f); acknowledged=true;
                LOG_INFO("PG_CFG_FADE starting guidance %.4f",cfg_scale);
            }
        }
        denoised = guided.pred * c_out + x * c_skip;''')
modified.write_text(code,encoding='utf8')
def run(cmd):
    subprocess.run(cmd,check=True,cwd=build)
obj=dst/'diffusion_engine.cpp.o'
compile_cmd=item['command'].split(' -o ')[0]
run(compile_cmd+f' -I"{src.parent}" -I"{root}/tools/shared" -o "{obj}" -c "{modified}"')
lib=dst/'libstable-diffusion.a'
shutil.copyfile(build/'sdcpp/libstable-diffusion.a',lib)
ndk=cache/'pg34/android-ndk-r29/toolchains/llvm/prebuilt/windows-x86_64/bin'
run([ndk/'llvm-ar.exe','rcs',lib,obj])
cmd=subprocess.check_output([cache/'pg34/bin/ninja.exe','-C',build,'-t','commands','lib/arm64-v8a/libdit_engine.so'],text=True).splitlines()[-1].split(' && ')[1]
output=dst/'libdit_engine.so'
cmd=cmd.replace('sdcpp/libstable-diffusion.a','"'+str(lib)+'"').replace(r'lib\arm64-v8a\libdit_engine.so','"'+str(output)+'"').replace(r'CMakeFiles\dit_engine.dir\link.d',str(dst/'link.d'))
assert str(output) in cmd and str(lib) in cmd
run(cmd)
data=output.read_bytes()
assert data[:4]==b'\x7fELF' and data[18:20]==b'\xb7\x00'
for key in (b'PG_CFG_FADE',b'PG_LATENT',b'PG_RESCALE',b'PG_REFERENCE',b'PG_SUBTRACT_ACK',b'PG_DENOISE4',b'PG_SFT4',b'NM_TE_CACHE',b'PG_MOSS_CONTEXT_8192'):
    assert key in data,key
def exports(file):
    raw=subprocess.check_output([ndk/'llvm-nm.exe','--dynamic','--defined-only',file],text=True)
    return {s.split()[-1] for s in raw.splitlines() if s.strip()}
assert exports(original)==exports(output)
z=dst/'engine.zip'
with zipfile.ZipFile(z,'w') as bundle:
    bundle.writestr(zipfile.ZipInfo(output.name,(2026,1,1,0,0,0)),data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=7)
print('Native ABI and markers verified',len(data),digest(z))
if '--install' in sys.argv:
    app=root/'app/src/main'
    pin=app/'java/com/abrah/nightmare/DitEngine.kt'
    s=pin.read_bytes().decode()
    for key,val in [('NPU_BYTES',str(z.stat().st_size)+'L'),('NPU_FILE_BYTES',str(len(data))+'L'),('NPU_SHA256','"'+digest(z)+'"')]:
        s,count=re.subn(r'(private const val '+key+r' = )\S+',lambda m:m[1]+val,s)
        assert count==1
    target=app/'assets/pocket-runtime/engine.zip'
    if not (dst/'baseline.zip').exists():shutil.copyfile(target,dst/'baseline.zip')
    shutil.copyfile(z,target)
    pin.write_bytes(s.encode())

