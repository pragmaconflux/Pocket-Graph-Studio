// Host model of the graph edits. Compare exact float bits reaching the
// half cast. Device conversion and timing still require a real phone pair.
#include <array>
#include <cassert>
#include <cstdint>
#include <cstring>
#include <deque>
#include <iostream>
#include <random>
#include <vector>
#ifdef NDEBUG
#error "Build with assertions enabled"
#endif
constexpr int GGML_TYPE_F32=0, GGML_TYPE_F16=1;
struct ggml_tensor {
    std::array<int64_t,4> ne;
    std::vector<float> data;
    int type=GGML_TYPE_F32;
    bool flat=true;
};
struct Context {
    std::deque<ggml_tensor> pool;
    ggml_tensor* make(int64_t w, int64_t h, int64_t z) {
        pool.push_back({{w,h,z,1},std::vector<float>(w*h*z)});
        return &pool.back();
    }
};
struct Backend { bool cpu=false, scale=true, cast=true; };
bool sd_backend_is_cpu(Backend* b) {return b->cpu;}
bool ggml_is_contiguous(ggml_tensor* t) {return t->flat;}
bool ggml_backend_supports_op(Backend* b, ggml_tensor* t) {
    return t->type==GGML_TYPE_F16 ? b->cast : b->scale;
}
ggml_tensor* ggml_ext_scale(Context* c, ggml_tensor* v, float factor, bool inplace) {
    assert(!inplace && v->flat);
    auto* t=c->make(v->ne[0],v->ne[1],v->ne[2]);
    for(size_t i=0;i<v->data.size();++i)t->data[i]=v->data[i]*factor;
    return t;
}
ggml_tensor* ggml_permute(Context* c, ggml_tensor* v, int a,int b,int d,int e) {
    assert(a==0 && b==2 && d==1 && e==3);
    auto w=v->ne[0],h=v->ne[1],s=v->ne[2];
    auto* t=c->make(w,s,h);
    t->flat=false;
    for(int64_t i=0;i<s;i++) for(int64_t j=0;j<h;j++)
        std::memcpy(t->data.data()+(j*s+i)*w,v->data.data()+(i*h+j)*w,sizeof(float)*w);
    return t;
}
ggml_tensor* ggml_cast(Context*,ggml_tensor* v,int type) {
    assert(type==GGML_TYPE_F16 && v->type==GGML_TYPE_F32 && !v->flat);
    v->type=type; v->flat=true; // Keep exact input floats for the test below.
    return v;
}
ggml_tensor* ggml_reshape_3d(Context*,ggml_tensor* t,int64_t w,int64_t h,int64_t s) {
    assert(t->flat && t->ne[0]==w && t->ne[1]==h && t->ne[2]==s);
    return t;
}
#include "shared/h3_scaled_values.hpp"
int main(){
    std::mt19937 rng(42);
    std::uniform_real_distribution<float> dist(-8000,8000);
    for(int n:{1,2,63,64,65,257}){
        Context c;
        Backend b;
        auto* v=c.make(128,42,n);
        for(float& f:v->data) f=dist(rng);
        v->data[0]=-0.f;
        auto original=v->data;
        auto run=[&]{return streamcore::h3_scaled_values(&c,&b,v,42,n,1.f/128);};
        auto* t=run();
        assert(t && t->type==GGML_TYPE_F16);
        for(int i=0;i<n;++i) for(int j=0;j<42;++j) for(int k=0;k<128;++k){
            const float reference=original.at((i*42+j)*128+k)*(1.f/128);
            assert(!std::memcmp(&reference,&t->data.at((j*n+i)*128+k),sizeof(float)));
        }
        assert(!std::memcmp(original.data(),v->data.data(),original.size()*sizeof(float)));
        b.cpu=true; assert(!run()); b.cpu=false;
        b.scale=false; assert(!run()); b.scale=true;
        b.cast=false; assert(!run()); b.cast=true;
        v->flat=false; assert(!run()); v->flat=true;
        v->type=1; assert(!run()); v->type=0;
        assert(!streamcore::h3_scaled_values(&c,&b,v,42,n,1.f));
        assert(!streamcore::h3_scaled_values(&c,&b,v,41,n,1.f/128));
        assert(!streamcore::h3_scaled_values(&c,&b,v,42,n+1,1.f/128));
        v->ne[3]=2; assert(!run());
    }
    std::cout<<"H3 direct V: six shapes matched every pre-cast float, inputs intact, 54 fallback cases passed\n";
}
