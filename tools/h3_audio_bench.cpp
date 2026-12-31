#include "shared/h3_audio.hpp"
#include <vector>
#include <algorithm>
#include <cstdio>
#include <chrono>
#include <random>
// Fixed pre-optimization reference for host comparisons. Measure the complete
// up/down filter pair on one thread, alternating after one warm-up per path.
namespace old_fir {
// BigVGAN 2x anti-alias filters. Samples for each channel are contiguous.
// Partition destination samples, so worker boundaries need no overlap buffers.
template<bool Up>
inline void audio_fir(float* dst, const float* src, const float* taps,
                      int64_t n, int64_t channels, int worker, int workers) {
    const int64_t m = Up ? 2*n : n/2;
    const int64_t end = m*channels*(worker+1)/workers;
    for (int64_t off = m*channels*worker/workers; off < end;) {
        const int64_t c = off/m;
        const float* x = src+c*n;
        float* y = dst+c*m;
        const int64_t stop = std::min(m,end-c*m);
        for (int64_t j = off-c*m; j < stop; ++j) {
            float sum = 0;
            if constexpr (Up) {
                // Five replicated samples then a 15-sample crop on each end.
                // Only six of the twelve taps see nonzero inputs at each phase.
                for (int k=int((j+5)&1); k<12; k+=2)
                    sum += taps[k]*x[std::clamp<int64_t>((j+5-k)/2,0,n-1)];
                y[j] = 2*sum;
            } else {
                // Replicate five on the left and six on the right, stride two.
                for (int k=0; k<12; ++k)
                    sum += taps[k]*x[std::clamp<int64_t>(2*j+k-5,0,n-1)];
                y[j] = sum;
            }
        }
        off = c*m+stop;
    }
}
}

using namespace std;
// Approximate the sequence of F32 tensor operations in the prior graph.
// Time the filter and activation only, excluding allocation and graph setup.
static int benchmark_snake(int n, int channels) {
    const int size = n*channels;
    mt19937 random(411);
    uniform_real_distribution<float> sample(-1.f,1.f);
    vector<float> x(size),y(2*size),z(2*size),ref(size),result(size),a(channels),d(channels);
    for (auto& v:x) v=sample(random);
    for (auto& v:a) v=exp(sample(random));
    for (auto& v:d) v=exp(sample(random))+1e-9f;
    float taps[12]; for(float& v:taps) v=sample(random)/5;
    vector<double> prior, tiled;
    for(int i=0;i<12;i++) {
        const auto start=chrono::steady_clock::now();
        if(i%2) {
            streamcore::snake_fir(result.data(),x.data(),taps,taps,a.data(),d.data(),n,channels,0,1);
        } else {
            streamcore::audio_fir<true>(y.data(),x.data(),taps,n,channels,0,1);
            for(int c=0;c<channels;c++) for(int j=c*2*n;j<(c+1)*2*n;j++) z[j]=y[j]*a[c];
            for(float& v:z) v=sin(v);
            for(float& v:z) v*=v;
            for(int c=0;c<channels;c++) for(int j=c*2*n;j<(c+1)*2*n;j++) z[j]/=d[c];
            for(int j=0;j<2*size;j++) z[j]+=y[j];
            streamcore::audio_fir<false>(ref.data(),z.data(),taps,n*2,channels,0,1);
        }
        const auto ms=chrono::duration<double,milli>(chrono::steady_clock::now()-start).count();
        if(i%2 && ref!=result) return 1;
        if(i>=2) (i%2?tiled:prior).push_back(ms);
    }
    sort(prior.begin(),prior.end()); sort(tiled.begin(),tiled.end());
    printf("SnakeBeta %dx%d median full %.2f ms, tiled %.2f ms, equal samples\n",n,channels,prior[2],tiled[2]);
    return 0;
}

int main(){
    for(auto sh: {pair{3000,256},pair{12000,128},pair{320000,8}})
        if(benchmark_snake(sh.first,sh.second)) return 1;
    mt19937 gen(93); uniform_real_distribution<float> sample(-1,1);
    float taps[12];for(float& t:taps)t=sample(gen);
    for(auto sh: {pair{3000,256},pair{12000,128},pair{76800,8}}) {
        auto [n,c]=sh;
        vector<float>x(n*c), y(n*c*2), z(n*c),ref, ref2;
        for(float& t:x)t=sample(gen);
        vector<double> before,after;
        for(int i=0;i<16;i++){
            const auto t=chrono::steady_clock::now();
            if(i%2){
                streamcore::audio_fir<true>(y.data(),x.data(),taps,n,c,0,1);
                streamcore::audio_fir<false>(z.data(),y.data(),taps,n*2,c,0,1);
            }else{
                old_fir::audio_fir<true>(y.data(),x.data(),taps,n,c,0,1);
                old_fir::audio_fir<false>(z.data(),y.data(),taps,n*2,c,0,1);
            }
            auto ms=chrono::duration<double,milli>(chrono::steady_clock::now()-t).count();
            if(i==0){ref=y;ref2=z;}else if(y!=ref || z!=ref2) {
                const bool up = y!=ref;
                const auto& expected = up ? ref : ref2;
                const auto& actual = up ? y : z;
                const auto j = mismatch(expected.begin(),expected.end(),actual.begin()).first - expected.begin();
                fprintf(stderr,"%s at %dx%d, sample %td: expected %a, got %a\n",
                        up ? "Upsampling" : "Downsampling",n,c,j,expected[j],actual[j]);
                return 1;
            }
            if(i>=2)(i%2?after:before).push_back(ms);
        }
        sort(before.begin(),before.end());sort(after.begin(),after.end());
        printf("%dx%d median original %.2f ms, paired %.2f ms, equal samples\n",n,c,before[3],after[3]);
    }
}
