// Standalone check for the non-wrapping spatial decoder merge. Compile with
// C++17 and the pinned stable-diffusion.cpp/src include path, assertions on.
#include "shared/merge_rows.hpp"
#include "core/tensor.hpp"
#include <cassert>
#include <cstring>
#include <iostream>
#include <random>

using Tensor = sd::Tensor<float>;

static float curve(float f) {
    assert(f >= 0.f && f <= 1.f);
    return f * f * f * (f * (6.f * f - 15.f) + 10.f);
}

static void check(int w, int h, int fw, int fh, int x, int y, int ox, int oy,
                  int sx, int sy, int planes, std::mt19937& rng) {
    std::uniform_real_distribution<float> dist(-3, 3);
    Tensor in({w,h,planes,1}), expected({fw,fh,planes,1});
    for (int64_t i=0; i<in.numel(); ++i) in[i] = dist(rng);
    for (int64_t i=0; i<expected.numel(); ++i) expected[i] = dist(rng);
    Tensor actual = expected;
    for (int j=sy; j<h; ++j) for (int i=sx; i<w; ++i) {
        const float xf = std::min({1.f, (ox && x) ? (i-sx)/float(ox) : 1.f,
                                   (ox && x<fw-w) ? (w-i)/float(ox) : 1.f});
        const float yf = std::min({1.f, (oy && y) ? (j-sy)/float(oy) : 1.f,
                                   (oy && y<fh-h) ? (h-j)/float(oy) : 1.f});
        for (int p=0; p<planes; ++p) {
            float v = in[(p*h+j)*w+i];
            float& a = expected[(p*fh+y+j)*fw+x+i];
            a = (ox || oy) ? a + v * curve(yf) * curve(xf) : v;
        }
    }
    bool used = streamcore::merge_video_rows(in.data(), actual.data(), planes,
            w, h, fw, fh, x, y, ox, oy, sx, sy, curve);
    assert(used && std::memcmp(actual.data(), expected.data(), actual.numel()*sizeof(float)) == 0);
}

int main() {
    std::mt19937 rng(142);
    for (int i=0; i<500; ++i) {
        const int w=rng()%119+1, h=rng()%81+1, fw=w+rng()%85, fh=h+rng()%104;
        check(w,h,fw,fh,i%3==0 ? 0 : i%3==1 ? fw-w : (fw-w)/2,
              i%4==0 ? 0 : i%4==1 ? fh-h : (fh-h)/2, i%5==0 ? 0 : rng()%w,
              i%7==0 ? 0 : rng()%h, rng()%w, rng()%h, rng()%6+1, rng);
    }
    check(288,224,288,512,0,144,0,80,0,0,84,rng);
    check(224,288,512,288,288,0,80,0,0,0,84,rng);
    check(256,256,384,384,128,128,128,128,0,0,84,rng);
    check(384,160,384,384,0,224,0,48,0,0,84,rng);
    float src = 1.f, dst = 3.f;
    auto rejected = [&](int x,int y,int sx,int sy,int overlap) {
        return !streamcore::merge_video_rows(&src,&dst,1,1,1,1,1,x,y,overlap,0,sx,sy,curve);
    };
    assert(rejected(-1,0,0,0,0) && rejected(1,0,0,0,0) && rejected(0,1,0,0,0));
    assert(rejected(0,0,-1,0,0) && rejected(0,0,0,1,0) && rejected(0,0,0,0,-1));
    assert(dst==3.f);
    std::cout << "504 row merges bit-identical and 6 invalid requests left untouched\n";
}
