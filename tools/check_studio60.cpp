#include "shared/studio60/pg_studio.hpp"
#include <cassert>
#include <fstream>
#include <filesystem>
int main(){
 using namespace pgstudio;
 assert(!path("plan").empty());
 auto cfg=path("plan");
 assert(job.read() && job.passes.empty());
 {std::ofstream out(cfg);out<<"0.5 1 256 256 2\n42 0.25\n123 1";}
 assert(job.read() && job.passes.size()==2 && job.passes[0].denoise==0.25f && job.passes[1].seed==123 && job.refWidth==256);
 {std::ofstream out(cfg);out<<"0.3 1 512 256 0\n1 3\n512 256 1\n320 512 0.4\n256 256 1.5\n";}
 assert(job.read() && job.refs.size()==3 && job.refs[1].strength==0.4f && job.compact==1);
 for(auto val:{"0 0 0 0 0\n1 4","0 0 0 0 0\n2 0","0 0 16 32 0\n0 1\n16 16 1","0 0 16 16 0\n0 1\n16 16 2"}){
  {std::ofstream out(cfg);out<<val;}
  assert(!job.read());
 }
 {std::ofstream out(cfg);out<<"0.5 1 256 256 2\n42 0.25\n123 1";}
 assert(job.read() && job.refs.size()==1 && job.compact==0);
 float x[]{1,2,3},y[]{2,4,6},flat[]{1,1,1};
 assert(ratio(x,y,3,1)==0.5f && ratio(x,y,3,0.5f)==0.75f && ratio(y,x,3,1)==1 && ratio(x,flat,3,1)==1 && ratio(x,y,3,0)==1);
 unsigned char test[]{10,20,30,40,50,60};
 preview(test,2,1,3);
 assert(std::filesystem::file_size(path("preview.rgb"))==10);
 for(auto val:{"0 1 0 0 8","0 0 1 2 0","1.2 0 0 0 0","0 0 0 0 1\n42 0","0 0 0 0 2\n1 0.25"}){
  {std::ofstream out(cfg);out<<val;}
  assert(!job.read());
 }
 std::filesystem::remove(cfg);
 std::filesystem::remove(path("preview.rgb"));
 assert(job.read() && job.passes.empty() && job.rescale==0 && job.preview==0);
 puts("PASS native plan, continuation limits, rescale math, preview protocol and reset");
}

