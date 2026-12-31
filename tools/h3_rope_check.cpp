// Verify the same view, concat and reshape calls used in the NDK overlay.
#include <cassert>
#ifdef NDEBUG
#error "Build with assertions enabled"
#endif
#include <array>
#include <cmath>
#include <cstdint>
#include <deque>
#include <iostream>
#include <random>
#include <vector>

constexpr int GGML_TYPE_F32 = 0;
struct ggml_tensor {
    int type = GGML_TYPE_F32;
    std::array<int64_t,4> ne;
    bool contiguous = true;
    std::vector<float> data;
};
struct Arena {
    std::deque<ggml_tensor> items;
    ggml_tensor* make(int64_t a, int64_t b=1, int64_t c=1, int64_t d=1) {
        items.push_back({0,{a,b,c,d},true,std::vector<float>(a*b*c*d)});
        return &items.back();
    }
};
struct Backend { bool cpu=false, enabled=true; };
struct Runner { Backend* backend; Arena* ggml_ctx; };
bool ggml_is_contiguous(const ggml_tensor* x) { return x->contiguous; }
bool sd_backend_is_cpu(Backend* b) { return b->cpu; }
bool ggml_backend_supports_op(Backend* b, ggml_tensor*) { return b->enabled; }
int64_t ggml_nelements(ggml_tensor* x) { return int64_t(x->data.size()); }
ggml_tensor* ggml_view_3d(Arena* a, ggml_tensor* x, int64_t w, int64_t h, int64_t z,
                          size_t stride, size_t slab, size_t offset) {
    auto* y=a->make(w,h,z);
    for(int i=0;i<z;++i) for(int j=0;j<h;++j) for(int k=0;k<w;++k)
        y->data[(i*h+j)*w+k]=x->data.at((offset+i*slab+j*stride)/sizeof(float)+k);
    return y;
}
ggml_tensor* ggml_concat(Arena* a, ggml_tensor* x, ggml_tensor* y, int dim) {
    assert(dim==0 && x->ne[1]==y->ne[1] && x->ne[2]==y->ne[2]);
    auto* z=a->make(x->ne[0]+y->ne[0],x->ne[1],x->ne[2]);
    for(int j=0;j<z->ne[2]*z->ne[1];++j) for(int k=0;k<z->ne[0];++k)
        z->data[j*z->ne[0]+k] = k<x->ne[0] ? x->data.at(j*x->ne[0]+k) : y->data.at(j*y->ne[0]+k-x->ne[0]);
    return z;
}
ggml_tensor* ggml_reshape_4d(Arena*, ggml_tensor* x, int64_t a, int64_t b, int64_t c, int64_t d) {
    assert(ggml_nelements(x)==a*b*c*d); x->ne={a,b,c,d}; return x;
}
ggml_tensor* ggml_reshape_1d(Arena* a,ggml_tensor* x,int64_t n) {return ggml_reshape_4d(a,x,n,1,1,1);}
ggml_tensor* ggml_qknorm_rope_half(Arena* a,ggml_tensor* x,ggml_tensor* w,ggml_tensor* theta,float eps) {
    auto* out=a->make(128,x->ne[1],x->ne[2]);
    for(int row=0;row<x->ne[1]*x->ne[2];++row) {
        int off=row*128;
        double sum=0;
        for(int j=0;j<128;++j) sum+=double(x->data[off+j])*x->data[off+j];
        double rms=std::sqrt(sum/128+eps);
        for(int j=0;j<64;++j) {
            const double l=x->data[off+j]*w->data[j]/rms, r=x->data[off+j+64]*w->data[j+64]/rms;
            int idx=4*(row/x->ne[1]*64+j);
            double co=theta->data[idx], si=theta->data[idx+2];
            out->data[off+2*j]=l*co-r*si;
            out->data[off+2*j+1]=r*co+l*si;
        }
    }
    return out;
}
#include "shared/h3_rope.hpp"

int main() {
    Arena a;
    Backend b;
    Runner runner{&b,&a};
    constexpr int heads=5, tokens=7;
    auto* x=a.make(128,heads,tokens);
    auto* w=a.make(128);
    auto* theta=a.make(2,2,64,tokens);
    std::mt19937 rng(42);
    std::uniform_real_distribution<float> gen(-2,2);
    for(auto* t:{x,w}) for(float& v:t->data) v=gen(rng);
    for(int i=0;i<tokens*64;++i) {
        float angle=i%64<48 ? gen(rng) : 0;
        theta->data[i*4]=std::cos(angle); theta->data[i*4+2]=std::sin(angle);
    }
    constexpr float eps=1e-5f;
    auto run=[&](int rot=96){return streamcore::h3_rope_halves(&runner,x,w,theta,rot,eps);};
    auto* y=run();
    assert(y && x->ne==y->ne);
    std::vector<double> original(x->data.size());
    for(int row=0;row<tokens*heads;++row) {
        int off=128*row;
        double sum=0;
        for(int j=0;j<128;++j) sum+=double(x->data[off+j])*x->data[off+j];
        for(int j=0;j<128;++j) original[off+j]=x->data[off+j]*w->data[j]/std::sqrt(sum/128+eps);
        for(int j=0;j<48;++j) {
            int idx=4*(row/heads*64+j);
            double co=theta->data[idx], si=theta->data[idx+2];
            double l=original[off+j], r=original[off+j+48];
            original[off+j]=l*co-r*si;
            original[off+j+48]=r*co+l*si;
        }
        for(int j=0;j<64;++j) {
            int lane=j<48 ? j : 96+j-48;
            assert(std::abs(y->data[off+2*j]-original[off+lane])<1e-6);
            assert(std::abs(y->data[off+2*j+1]-original[off+lane+(j<48?48:16)])<1e-6);
        }
    }
    for(int q=0;q<tokens*heads;++q) for(int k=0;k<tokens*heads;++k) {
        double left=0,right=0;
        for(int j=0;j<128;++j) {
            left+=original[128*q+j]*original[128*k+j];
            right+=double(y->data[128*q+j])*y->data[128*k+j];
        }
        assert(std::abs(left-right)<1e-4);
    }
    assert(!run(128) && !run(64));
    x->contiguous=false; assert(!run()); x->contiguous=true;
    b.cpu=true; assert(!run()); b.cpu=false;
    b.enabled=false; assert(!run()); b.enabled=true;
    w->type=1; assert(!run()); w->type=0;
    --theta->ne[3]; assert(!run()); ++theta->ne[3];
    x->ne[3]=2; assert(!run());
    std::cout<<"H3 split-half views, rotation pairs, 1225 attention scores and fallback checks passed\n";
}
