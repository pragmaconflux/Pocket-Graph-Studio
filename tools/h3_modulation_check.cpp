// Host test for H3 view offsets, grouping and fallback. The small eager
// operations below simulate GGML semantics, not the device's runtime or speed.
#include <cassert>
#include <cstdint>
#include <cstddef>
#include <deque>
#include <random>
#include <vector>

constexpr int GGML_TYPE_F32 = 0;
struct ggml_tensor {
    int64_t ne[4];
    size_t nb[2];
    std::vector<float> values;
    int type = GGML_TYPE_F32;
    bool contiguous = true;
};
struct Context {
    std::deque<ggml_tensor> tensors;
    int calls = 0;
    ggml_tensor* make(int64_t w, int64_t h) {
        tensors.push_back({{w,h,1,1},{4,4*size_t(w)},std::vector<float>(w*h)});
        return &tensors.back();
    }
};
struct Backend { bool cpu = false, supports = true; };
struct Runner { Backend* backend; Context* ggml_ctx; };
struct Span { int64_t start, end, modulation_row; };
bool ggml_is_contiguous(const ggml_tensor* t) { return t->contiguous; }
bool sd_backend_is_cpu(Backend* b) { return b->cpu; }
bool ggml_backend_supports_op(Backend* b, ggml_tensor*) { return b->supports; }
bool ggml_are_same_shape(ggml_tensor* a, ggml_tensor* b) {
    return a->ne[0]==b->ne[0] && a->ne[1]==b->ne[1];
}
ggml_tensor* ggml_view_2d(Context* c, ggml_tensor* t, int64_t w, int64_t h, size_t stride, size_t offset) {
    assert(stride==4*size_t(w) && offset%4==0 && offset/4+size_t(w*h)<=t->values.size());
    auto out = c->make(w,h);
    out->values.assign(t->values.begin()+offset/4,t->values.begin()+offset/4+w*h);
    return out;
}
ggml_tensor* ggml_view_1d(Context* c, ggml_tensor* t, int64_t w, size_t offset) {
    return ggml_view_2d(c,t,w,1,4*w,offset);
}
ggml_tensor* ggml_concat(Context* c, ggml_tensor* a, ggml_tensor* b, int axis) {
    assert(axis==1 && a->ne[0]==b->ne[0]);
    auto out = c->make(a->ne[0],a->ne[1]+b->ne[1]);
    out->values=a->values;
    out->values.insert(out->values.end(),b->values.begin(),b->values.end());
    return out;
}
ggml_tensor* ggml_modulate(Context* c, ggml_tensor* x, ggml_tensor* scale, ggml_tensor* shift,
                           int64_t split, ggml_tensor* scale2, ggml_tensor* shift2) {
    ++c->calls;
    auto out = c->make(x->ne[0],x->ne[1]);
    for(size_t i=0;i<x->values.size();++i) {
        auto j=i%x->ne[0];
        bool second=int64_t(i)/x->ne[0]>=split;
        const float v=x->values[i];
        out->values[i]=(v+v*(second?scale2:scale)->values[j])+(second?shift2:shift)->values[j];
    }
    return out;
}
ggml_tensor* ggml_gated_residual(Context* c, ggml_tensor* x, ggml_tensor* add,
                                 ggml_tensor* g, int64_t split, ggml_tensor* g2) {
    ++c->calls;
    auto out = c->make(x->ne[0],x->ne[1]);
    for(size_t i=0;i<x->values.size();++i)
        out->values[i]=x->values[i]+add->values[i]*(int64_t(i)/x->ne[0]<split?g:g2)->values[i%x->ne[0]];
    return out;
}
#include "shared/h3_modulation.hpp"

int main() {
    std::mt19937 rng(42);
    std::uniform_real_distribution<float> random(-1,1);
    for(int n=1;n<=19;++n) {
        const int d=64;
        Context c;
        Backend b;
        Runner runner{&b,&c};
        std::vector<Span> spans;
        int rows=0;
        for(int i=0;i<n;++i) {
            int end=rows+1+int(rng()%18);
            spans.push_back({rows,end,(i*7+n)%12});
            rows=end;
        }
        auto x=c.make(d,rows), add=c.make(d,rows), p=c.make(d*18,4);
        for(auto t : {x,add,p}) for(float& f:t->values) f=random(rng);
        auto apply=[&](int k){
            return streamcore::h3_modulation(&runner,x,k%3==2?add:nullptr,p,spans,d,k);
        };
        for(int k : {0,2,3,5}) {
            c.calls=0;
            auto y=apply(k);
            assert(y && ggml_are_same_shape(x,y) && c.calls==(n+1)/2);
            for(auto s:spans) for(auto i=s.start*d;i<s.end*d;++i) {
                auto j=(s.modulation_row*6+k)*d+i%d;
                float v=x->values[i];
                float expected=k%3==2?v+add->values[i]*p->values[j]:(v+v*p->values[j+d])+p->values[j];
                assert(y->values[i]==expected);
            }
        }
        b.supports=false; assert(!apply(0)); b.supports=true;
        b.cpu=true; assert(!apply(2)); b.cpu=false;
        add->contiguous=false; assert(!apply(2)); add->contiguous=true;
        x->type=1; assert(!apply(0)); x->type=0;
        assert(!apply(4));
        spans.back().modulation_row=12; assert(!apply(0)); spans.back().modulation_row=0;
        spans.back().end--; assert(!apply(5)); spans.back().end++;
        spans.back().start++; assert(!apply(3));
        spans.clear(); assert(!apply(2));
    }
}
