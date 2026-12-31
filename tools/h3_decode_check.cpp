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

// Previous production assembly retained only for benchmark comparisons.
namespace baseline {
// H3 produces 17 frames per tile and five extra on the last tile. The
// decoder callback still owns the original overlap blend and padding.
// Only the join changes: copy each channel/batch plane to its final offset.
template<class Plan, class Decode>
sd::Tensor<float> join_h3(const sd::Tensor<float>& input, const Plan& plan,
                          int64_t stride, int64_t tail, Decode decode) {
    using Tensor = sd::Tensor<float>;
    if (plan.tiles.empty() || stride <= 0 || tail < 0 ||
        plan.tiles.size() > size_t((std::numeric_limits<int64_t>::max() - tail) / stride)) return {};
    const auto frames = stride * int64_t(plan.tiles.size()) + tail;
    Tensor result;
    int64_t used = 0;
    bool fast = plan.tiles.size() > 1;
    for (const auto& tile : plan.tiles) {
        auto part = decode(sd::ops::slice(input, 2, tile.start, tile.end), tile);
        if (part.empty()) return {};
        const auto& shape = part.shape();
        if (fast && (shape.size() != 5 || shape[2] != stride + (tile.last ? tail : 0) ||
                     shape[2] > frames - used ||
                     part.numel()/shape[2] > std::numeric_limits<int64_t>::max()/frames)) {
            // An unusual frame layout keeps the upstream concatenation semantics.
            if (used) result = sd::ops::slice(result, 2, 0, used);
            fast = false;
        }
        if (!fast) {
            result = result.empty() ? std::move(part) : sd::ops::concat(result, part, 2);
            continue;
        }
        auto full = shape;
        full[2] = frames;
        if (result.empty()) result = Tensor(full);
        if (result.shape() != full) return {};
        const auto plane = shape[0] * shape[1];
        const auto count = plane * shape[2];
        for (int64_t k=0; k<shape[3]*shape[4]; ++k)
            std::copy_n(part.data() + k*count, count, result.data() + (k*frames + used)*plane);
        used += shape[2];
    }
    if (fast && used != frames) return {};
    return result;
}
}

static void check(int chunks, int width, int height, int batch, int unusual=-1, int depth=28, bool rank4=false) {
    Plan plan;
    for(int i=0;i<chunks;i++) plan.tiles.push_back({i*5,i*5+7,i==chunks-1});
    Tensor input({1,1,5*chunks+2,1,1});
    for(int i=0;i<input.numel();i++) input.data()[i]=float(i);

    int calls=0, slow=0;
    auto raw=[&](const Tensor& x) {
        const int i=calls++;
        assert(x.numel()==7 && x.data()[0]==i*5 && x.data()[6]==i*5+6);
        std::vector<int64_t> dims{width,height,i==unusual?depth:28,3};
        if(!rank4) dims.push_back(batch);
        Tensor tile(dims);
        for(int64_t j=0;j<tile.numel();++j) tile.data()[j]=float(int((j+7919*i)%65537)-32768)/32768.f;
        return tile;
    };
    auto crop=[&](const Tensor& decoded, const Tile& tile, Tensor& overlap) {
        ++slow;
        int64_t end=std::min<int64_t>(20,decoded.shape()[2]);
        auto first=sd::ops::slice(decoded,2,std::min<int64_t>(3,end),end);
        if(!overlap.empty()) {
            assert(streamcore::blend_h3(overlap,first,5));
            overlap={};
        }
        if(decoded.shape()[2]>23) overlap=sd::ops::slice(decoded,2,23,decoded.shape()[2]);
        if(tile.last && !overlap.empty()) {
            first=sd::ops::concat(first,overlap,2);
            overlap={};
        }
        return first;
    };
    auto previous=[&]() {
        Tensor overlap;
        return baseline::join_h3(input,plan,17,5,[&](const Tensor& x, const Tile& t) {
            return crop(raw(x),t,overlap);
        });
    };
    auto direct=[&]() { return streamcore::decode_h3(input,plan,20,3,5,raw,crop); };
    using Clock=std::chrono::steady_clock;
    auto start=Clock::now();
    auto ref=previous();
    auto split=Clock::now();
    assert(calls==chunks && slow==chunks);
    calls=slow=0;
    auto result=direct();
    auto finish=Clock::now();
    assert(calls==chunks && slow==(rank4?chunks:unusual<0?0:chunks-unusual));
    same(ref,result);
    if(width>=288) std::cout<<width<<"x"<<height<<" x "<<result.shape()[2]
        <<" frames exact, assembly including fixture generation ms previous/direct "
        <<std::chrono::duration<double,std::milli>(split-start).count()<<" / "
        <<std::chrono::duration<double,std::milli>(finish-split).count()<<std::endl;
    assert(streamcore::decode_h3(input,plan,20,3,5,[](const Tensor&){return Tensor{};},crop).empty());
    assert(streamcore::decode_h3(input,plan,20,3,25,raw,crop).empty());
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
    for(int n:{1,2,3,7,14}) {
        check(n,13,9,2);
        for(int odd:{0,n/2,n-1}) for(int depth:{18,20,23,26,29})
            check(n,11,8,2,odd,depth);
    }
    check(1,11,8,1,-1,28,true);
    check(14,288,512,1);
    check(3,544,960,1);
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
