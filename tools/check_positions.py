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
#include "shared/grid_positions.hpp"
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
 for(int head : {64, 128}) {
   a.config.head_dim=b.config.head_dim=head;
   for (int nt : {0,1,16,77,512,8192}) {
     a.image(23,15,nt); b.image(23,15,nt); check(a.pe_data,b.pe_data);
   }
   std::vector<streamcore::GridShape> grids;
   std::vector<std::vector<float>> ids;
   for(auto [w,h] : std::vector<streamcore::GridShape>{{27,19},{16,32},{1,1},{64,64}}) {
     grids.emplace_back(w,h);
     for(int64_t i=0;i<w*h;++i) {
       ids.push_back({float(grids.size()),0.f,float(i/w)-float(h-1)/2.f,float(i%w)-float(w-1)/2.f});
     }
     auto original = Rope::embed_nd(ids,1,10000.f,std::vector<int>(4,head/4));
     check(original,streamcore::moss_positions(grids,0,head,true));
   }
 }
 for(int patch : {1,4}) for(bool spatial : {true,false}) {
   a.config.patch_size_t=b.config.patch_size_t=patch;
   a.config.vit_decoder_2d=b.config.vit_decoder_2d=spatial;
   for (int t : {1,7,3}) {
     sd::Tensor<float> z({17,30,t,24,1});
     a.video(z); b.video(z);
     check(a.rope_cache.values(),b.rope_cache.values());
     assert(a.rope_cache.shape()==b.rope_cache.shape());
   }
 }
 std::cout<<"All MOSS, edit reference and H3 tables identical."<<std::endl;
 using clock=std::chrono::steady_clock;
 auto bench=[](auto& runner) {
   sd::Tensor<float> z({18,32,7,24,1});
   auto start=clock::now();
   runner.image(64,64,77);
   auto mid=clock::now();
   runner.video(z);
   auto done=clock::now();
   return std::pair<double,double>{
     std::chrono::duration<double,std::milli>(mid-start).count(),
     std::chrono::duration<double,std::milli>(done-mid).count()};
 };
 std::vector<double> prior_img, next_img, prior_video, next_video;
 for(int i=0;i<10;i++) {
   Baseline x; Updated y;
   auto [im,vid] = (i%2) ? bench(x) : bench(y);
   auto [im2,vid2] = (i%2) ? bench(y) : bench(x);
   check(x.pe_data,y.pe_data);
   check(x.rope_cache.values(),y.rope_cache.values());
   if(i==0) continue;
   prior_img.push_back(i%2?im:im2); next_img.push_back(i%2?im2:im);
   prior_video.push_back(i%2?vid:vid2); next_video.push_back(i%2?vid2:vid);
 }
 auto median=[](auto v){std::sort(v.begin(),v.end()); return v[v.size()/2];};
 std::cout<<"Median for one new MOSS position table (ms) "<<median(prior_img)<<" -> "<<median(next_img)<<std::endl;
 std::cout<<"Median for one new H3 position table (ms) "<<median(prior_video)<<" -> "<<median(next_video)<<std::endl;
}
"""
(build/"positions.cpp").write_text(code,encoding="utf8")
