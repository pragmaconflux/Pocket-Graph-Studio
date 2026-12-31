"""Generate a host check using the actual position builders from both Android sources.
Run after build_streamcore.py. Compile build/positions.cpp as C++17 with the
tools and stable-diffusion.cpp/src include directories and assertions enabled.
"""
import argparse
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--cache", type=Path, default=Path.home() / "AppData/Local/PocketGraph")
sd = parser.parse_args().cache / "pg35/cpp/3rdparty/stable-diffusion.cpp/src/model"
build = Path(__file__).resolve().parents[1] / "build"
out = build / "stream-native"
def read(f):return f.read_text(encoding='utf8')
def section(src,a,b):
 start=src.index(a)
 return src[start:src.index(b,start)]
rope=section(read(sd/'common/rope.hpp'),'namespace Rope {','    __STATIC_INLINE__ std::vector<float> embed_interleaved_mrope')
code="""#ifdef NDEBUG
#error Tests require assertions
#endif
#include <set>
#include <cassert>
#include <cstring>
#include <chrono>
#include <iostream>
#include "shared/h3_decode.hpp"
#define __STATIC_INLINE__ static inline
"""+rope+"""
}
struct DecoderAttention { static constexpr int head_dim=64; };
"""
for name,m,v in [('Baseline',sd/'diffusion/moss_image.hpp',sd/'vae/minimax_h3_vae.hpp'),('Updated',out/'pg_moss_image.hpp',out/'pg_h3_vae.hpp')]:
 image=section(read(m),'// Image tokens first','time_data.resize(config.freq_dim)')
 video=section(read(v),'sd::Tensor<float> build_rope(', 'sd::Tensor<float> _compute(')
 cache=section(read(v).split('auto input = ensure_video_shape(z);')[1],'if (decode_graph)', 'auto get_graph')
 code+='struct '+name+""" {
 struct {int64_t head_dim=128,patch_size_t=4;bool vit_decoder_2d=false;} config;
 std::vector<float> pe_data;
 sd::Tensor<float> rope_cache;
 streamcore::PositionKey<4> pg_position_key;
 streamcore::PositionKey<5> pg_rope_key;
 void image(int64_t w,int64_t h,int64_t nt) {
 """+image+"""
 }
 """+video+"""
 void video(const sd::Tensor<float>& input,bool decode_graph=true){
 """+cache+"""
 }
};
"""
code+="""
int main(){
 Baseline a; Updated b;
 auto check=[](const auto& x,const auto& y){
 assert(!x.empty() && x.size()==y.size() && memcmp(x.data(),y.data(),x.size()*4)==0);
 };
 for(int i=0;i<8;i++){
 int w=i<4?64:80,h=i<4?80:64,t=i<6?77:121;
 a.image(w,h,t);b.image(w,h,t);check(a.pe_data,b.pe_data);
 }
 for(int i=0;i<16;i++){
 sd::Tensor<float> z({i<14?18:32,i<14?32:18,i==15?1:7,24,1});
 a.video(z);b.video(z);check(a.rope_cache.values(),b.rope_cache.values());
 }
 auto bench=[](auto& runner){
 using clock=std::chrono::steady_clock;
 sd::Tensor<float> z({18,32,7,24,1});
 auto start=clock::now();
 for(int i=0;i<4;i++)runner.image(64,64,77);
 auto mid=clock::now();
 for(int i=0;i<14;i++)runner.video(z);
 std::cout<<"4x image / 14x video position setup (ms) "<<std::chrono::duration<double,std::milli>(mid-start).count()<<" / "<<std::chrono::duration<double,std::milli>(clock::now()-mid).count()<<std::endl;
 };
 std::cout<<"All image and video tables identical."<<std::endl;
 bench(a);bench(b);
}
"""
(build/"positions.cpp").write_text(code,encoding="utf8")
