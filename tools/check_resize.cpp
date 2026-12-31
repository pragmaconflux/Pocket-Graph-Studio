// C++17 standalone regression check for the RGB24 to RGBA path.
// c++ -std=c++17 -O2 tools/check_resize.cpp -o check_resize
#include "chat/resize.hpp"
#include <cassert>
#include <cmath>
#include <iostream>
#include <random>
#include <vector>
#ifdef NDEBUG
#error "Build with assertions enabled"
#endif

using Buffer = std::vector<uint8_t>;
using Axis = std::vector<int32_t>;

// Exercise clamped edges, negative lobes, half and exact pixel positions.
static Axis axis(int n, int count) {
    Axis a(8*count);
    for (int i=0;i<count;i++) {
        const int pos = (i*2+1)*n/count - 1;
        const int base = pos < 0 ? -1 : pos/2;
        auto* t = a.data()+8*i;
        for (int k=0;k<4;k++) t[k]=std::clamp(base+k-1,0,n-1);
        if (pos%2) {
            t[4]=t[7]=-16;
            t[5]=t[6]=144;
        } else {
            t[5]=256;
        }
    }
    return a;
}

static int blend(const uint8_t* src, int step, const int32_t* t) {
    double v = 0;
    for (int j=0;j<4;j++) v += src[t[j]*step]*(t[j+4]/256.0);
    const int b=src[t[1]*step], c=src[t[2]*step];
    return std::clamp(static_cast<int>(std::floor(v+0.5)),std::min(b,c),std::max(b,c));
}

int main() {
    std::mt19937 rng(77);
    int cases=0;
    for (int sw : {1,2,5,13,192,288,672})
    for (int sh : {1,3,8,11})
    for (int w : {sw,sw+1,2*sw+1,1344})
    for (int h : {sh,sh+1,3*sh}) {
        if (w>1344) continue;
        const int stride=w*4+7;
        Buffer rgb(sw*sh*3), dest(stride*h+1,23), tmp(w*sh*3);
        auto x=axis(sw,w), y=axis(sh,h);
        for (auto& p:rgb) p=static_cast<uint8_t>(rng());
        auto run = [&](int s) {
            return pocket_resize::scale(rgb.data(),sw,sh,dest.data(),s,w,h,x.data(),y.data());
        };
        assert(!run(4*w-1));
        int k=x[0]; x[0]=-1; assert(!run(stride)); x[0]=k;
        k=y[y.size()-5]; y[y.size()-5]=sh; assert(!run(stride)); y[y.size()-5]=k;
        x[4]--; assert(!run(stride)); x[4]++;
        k=y[4]; y[4]=257; assert(!run(stride)); y[4]=k;
        assert(std::all_of(dest.begin(), dest.end(), [](uint8_t b){return b==23;}));
        assert(run(stride));
        for (int r=0;r<sh;r++)
            for (int i=0;i<3*w;i++)
                tmp[r*w*3+i]=static_cast<uint8_t>(
                    blend(rgb.data()+r*sw*3+i%3,3,x.data()+i/3*8));
        for (int r=0;r<h;r++) {
            const auto* out=dest.data()+r*stride;
            for (int i=0;i<w;i++) {
                for (int j=0;j<3;j++)
                    assert(out[i*4+j]==blend(tmp.data()+i*3+j,w*3,y.data()+r*8));
                assert(out[i*4+3]==255);
            }
            for (int i=w*4;i<stride;i++) assert(out[i]==23);
        }
        assert(dest.back()==23);
        cases++;
    }
    std::cout << cases << " resize cases passed\n";
}
