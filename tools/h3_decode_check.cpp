// Compile as C++17 with the Android build's stable-diffusion.cpp/src on the include path.
#include "shared/h3_decode.hpp"
#include <cassert>
#include <chrono>
#include <cstring>
#include <iostream>
#include <random>
#ifdef NDEBUG
#error Tests require assertions
#endif

using Tensor = sd::Tensor<float>;
struct Tile { int start, end; bool last; };
struct Plan { std::vector<Tile> tiles; };

static void same(const Tensor& a, const Tensor& b) {
    assert(a.shape()==b.shape());
    assert(!std::memcmp(a.data(), b.data(), a.numel()*sizeof(float)));
}

static void check(int chunks, int width, int height, int batch, int last, bool rank4=false) {
    Plan plan;
    for(int i=0;i<chunks;i++) plan.tiles.push_back({i*5,i*5+7,i==chunks-1});
    Tensor input({1,1,5*chunks+2,1,1});
    for(int i=0;i<input.numel();i++) input.data()[i]=float(i);
    auto decode=[&](const Tensor& x,const Tile& t) {
        assert(x.numel()==7 && x.data()[0]==t.start && x.data()[6]==t.end-1);
        std::vector<int64_t> dims{width,height,t.last?last:17,3};
        if(!rank4) dims.push_back(batch);
        Tensor part(dims);
        for(int64_t j=0;j<part.numel();j++) part.data()[j]=float((j+13*t.start)%65537)/65536.f;
        return part;
    };
    using Clock=std::chrono::steady_clock;
    auto start=Clock::now();
    Tensor reference;
    for(auto t:plan.tiles) {
        auto part=decode(sd::ops::slice(input,2,t.start,t.end), t);
        reference=reference.empty()?std::move(part):sd::ops::concat(reference,part,2);
    }
    auto split=Clock::now();
    auto result=streamcore::join_h3(input,plan,17,5,decode);
    auto end=Clock::now();
    same(reference,result);
    assert(streamcore::join_h3(input,plan,17,5,[](const Tensor&,Tile){return Tensor{};}).empty());
    if(width==288) std::cout<<"243 frames exact, join incl fixture generation ms old/new "
        <<std::chrono::duration<double,std::milli>(split-start).count()<<" / "
        <<std::chrono::duration<double,std::milli>(end-split).count()<<std::endl;
}

static void check_blend(int w, int h, int batches, int a, int b, int extent) {
    Tensor prev({w,h,a,3,batches}), current({w,h,b,3,batches});
    std::mt19937 rng(317);
    for (auto* part : {&prev,&current})
        for (float& v:part->values()) v=float(int(rng()%65537)-32768)/32768;
    auto original=prev;
    using Clock=std::chrono::steady_clock;
    auto start=Clock::now();
    auto ref=current;
    const int n=std::min({extent,a,b});
    for(int batch=0;batch<batches;batch++) for(int c=0;c<3;c++) for(int t=0;t<n;t++) {
        float wb=float(t)/n, wa=1.f-wb;
        for(int y=0;y<h;y++) for(int x=0;x<w;x++)
            ref.index(x,y,t,c,batch) = prev.index(x,y,a-n+t,c,batch)*wa + current.index(x,y,t,c,batch)*wb;
    }
    auto split=Clock::now();
    assert(streamcore::blend_h3(prev,current,extent));
    auto end=Clock::now();
    same(original,prev);
    same(ref,current);
    if(w==288) std::cout<<"288x512 overlap exact, ms old/new "
        <<std::chrono::duration<double,std::milli>(split-start).count()<<" / "
        <<std::chrono::duration<double,std::milli>(end-split).count()<<std::endl;
}

static void check_positions() {
    streamcore::PositionKey<4> image;
    std::vector<float> table;
    int builds=0;
    auto build=[&] {return std::vector<float>{float(++builds)};};
    for (int step=0;step<4;step++) image.ensure(table,{64,80,77,128},build);
    assert(builds==1);
    image.ensure(table,{80,64,77,128},build);
    image.ensure(table,{80,64,78,128},build);
    image.ensure(table,{80,64,78,64},build);
    assert(builds==4);
    table.clear();
    image.ensure(table,{80,64,78,64},build);
    assert(builds==5);
    streamcore::PositionKey<5> video;
    Tensor rope;
    auto make=[&] { ++builds; return Tensor({2,2,32,10}); };
    for (int chunk=0;chunk<14;chunk++) video.ensure(rope,{18,32,7,4,0},make);
    assert(builds==6);
    video.ensure(rope,{18,32,6,4,0},make);
    video.ensure(rope,{18,32,6,1,0},make);
    video.ensure(rope,{18,32,6,1,1},make);
    assert(builds==9);
}

int main() {
    check_positions();
    check_blend(288,512,1,5,17,5);
    for(int size:{1,7,17,33}) for(int extent:{0,1,3,5,9})
        check_blend(size,9,2,7,4,extent);
    Tensor small({1,2,3,3,1}), bad({1,2,3,1,1});
    assert(!streamcore::blend_h3(small,bad,3));
    assert(!streamcore::blend_h3(small,small,-1));
    for(int n:{1,2,3,7,14}) for(int tail:{17,19,22,23}) check(n,13,9,2,tail);
    check(3,11,8,1,22,true);
    check(14,288,512,1,22);
    std::mt19937 rng(42);
    for(auto dims:{std::vector<int64_t>{64,64,16,1},std::vector<int64_t>{18,32,72,24,1}}) {
        Tensor pred(dims), x(dims);
        for(auto t:{&pred,&x}) for(auto& v:t->values()) v=float(int(rng()%65537)-32768)/32768;
        for(float c:{-1.f,0.f,0.1234567f,1.f,3.8f}) {
            Tensor disposable=pred;
            auto expected=pred*c+x*0.725f;
            auto actual=std::move(disposable)*c+x*0.725f;
            same(expected,actual);
        }
    }
    std::cout<<"Tile layouts, fallback, failed decode and sampler checks passed."<<std::endl;
}
