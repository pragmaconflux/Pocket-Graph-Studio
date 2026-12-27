#pragma once
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <algorithm>
#include <vector>
namespace pgstudio {
inline std::string path(const char* file) {
    auto dir = std::getenv("PG_STUDIO_DIR");
    return dir && *dir ? std::string(dir)+"/"+file : "";
}
struct Pass { int seed; float denoise; };
struct Job {
    float rescale=0;
    int preview=0, refWidth=0, refHeight=0;
    struct Ref { int width,height; float strength; };
    std::vector<Ref> refs;
    int compact=0;
    std::vector<Pass> passes;
    bool read() {
        *this=Job{};
        auto name=path("plan");
        if(name.empty()) return true;
        FILE* f=std::fopen(name.c_str(),"rb");
        if(!f) return true;
        int count=0;
        bool ok=std::fscanf(f,"%f%d%d%d%d",&rescale,&preview,&refWidth,&refHeight,&count)==5
          && rescale>=0 && rescale<=1 && count>=0 && count<=7
          && ((refWidth==0 && refHeight==0)||(refWidth>=16 && refWidth<=1024 && refHeight>=16 && refHeight<=1024));
        for(int i=0;ok && i<count;i++) {
            Pass p{};
            ok=std::fscanf(f,"%d%f",&p.seed,&p.denoise)==2 && p.denoise>0 && p.denoise<=1;
            if(ok) passes.push_back(p);
        }
        int n=0;
        int more=std::fscanf(f,"%d%d",&compact,&n);
        if(more==EOF){
            if(refWidth)refs.push_back({refWidth,refHeight,1});
        }else{
            ok=ok && more==2 && (compact==0||compact==1) && n>=0 && n<=3;
            for(int i=0;ok && i<n;++i){
                Ref r{};
                ok=std::fscanf(f,"%d%d%f",&r.width,&r.height,&r.strength)==3 &&
                  r.width>=16 && r.width<=1024 && r.height>=16 && r.height<=1024 &&
                  r.strength>0 && r.strength<=1.5f;
                if(ok)refs.push_back(r);
            }
            ok=ok && (refs.empty()?(!refWidth&&!refHeight):(refs[0].width==refWidth&&refs[0].height==refHeight));
        }
        std::fclose(f);
        return ok;
    }
};
inline Job job;
inline float ratio(const float* cond,const float* cfg,size_t n,float mix) {
    if(n<2 || mix<=0) return 1;
    double a=0,b=0,aa=0,bb=0;
    for(size_t i=0;i<n;i++){
        double x=cond[i], y=cfg[i]; a+=x; b+=y; aa+=x*x; bb+=y*y;
    }
    const double vx=aa-a*a/n, vy=bb-b*b/n;
    if(!(vx>0 && vy>1e-12)) return 1;
    return 1.f+mix*(std::clamp(float(std::sqrt(vx/vy)),0.25f,1.f)-1.f);
}
inline void preview(const unsigned char* data,int w,int h,int channels){
    if(!job.preview || !data || channels!=3 || w<1 || h<1 || w>1024 || h>1024)return;
    auto temp=path("preview.tmp"), out=path("preview.rgb");
    auto f=std::fopen(temp.c_str(),"wb");
    if(!f)return;
    size_t bytes=size_t(w)*h*3;
    bool ok=std::fprintf(f,"%d %d\n",w,h)>0 && std::fwrite(data,1,bytes,f)==bytes;
    if(!std::fclose(f)&&ok)std::rename(temp.c_str(),out.c_str());
}
}
