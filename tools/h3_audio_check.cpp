#include "shared/h3_audio.hpp"
#include <cassert>
#include <cstring>
#include <cmath>
#include <fstream>
#include <iostream>
#include <random>
#include <vector>

static void check_snake(const float* up, const float* down) {
    std::mt19937 gen(94);
    std::uniform_real_distribution<float> value(-2.f,2.f);
    for (int n : {1,2,3,4,6,7,17,127,500,511,512,513,514,1023,1024,1025,4000,32191,320000}) {
        constexpr int channels = 3;
        const int size = n*channels;
        float a[channels]={0.008f,1.25f,7.332f};
        float d[channels]={0.75f,0.029f,2.07f};
        std::vector<float> x(size), high(2*size), ref(size), y(size+2);
        for (float& v:x) v=value(gen);
        streamcore::audio_fir<true>(high.data(),x.data(),up,n,channels,0,1);
        for (int i=0; i<2*size; ++i) {
            float s = std::sin(high[i]*a[i/(2*n)]);
            high[i] += (s*s)/d[i/(2*n)];
        }
        streamcore::audio_fir<false>(ref.data(),high.data(),down,2*n,channels,0,1);
        for (int workers : {1,2,5,17}) {
            std::fill(y.begin(),y.end(),-999.f);
            for (int w=workers-1; w>=0; --w)
                streamcore::snake_fir(y.data()+1,x.data(),up,down,a,d,n,channels,w,workers);
            assert(y.front()==-999.f && y.back()==-999.f);
            assert(std::memcmp(y.data()+1,ref.data(),size*sizeof(float))==0);
        }
    }
    std::cout<<"Tiled SnakeBeta exactly matched full buffers at all worker and signal edges\n";
}

// Independent reference: scatter into a padded signal before cropping, then
// correlate a replicated waveform. Asymmetric taps catch reversal errors.
int main(int argc, char** argv) {
    std::mt19937 gen(113);
    std::uniform_real_distribution<float> sample(-1.f,1.f);
    float taps[12];
    for (auto& t:taps) t=sample(gen)/4;
    if (argc>1) {
        std::ifstream in(argv[1],std::ios::binary);
        if (!in.read(reinterpret_cast<char*>(taps),sizeof(taps))) return 2;
    }
    float reversed[12];
    std::reverse_copy(taps,taps+12,reversed);
    check_snake(taps,reversed);
    double worst=0;
    for (int n:{1,2,3,5,7,11,129,5060,324000}) {
        const int channels=3;
        std::vector<float> x(n*channels), up(2*n*channels), down(n*channels);
        for (auto& v:x) v=sample(gen);
        for (int threads:{1,7,13}) {
            std::fill(up.begin(),up.end(),NAN);
            std::fill(down.begin(),down.end(),NAN);
            for (int w=threads-1;w>=0;--w)
                streamcore::audio_fir<true>(up.data(),x.data(),taps,n,channels,w,threads);
            for (int w=0;w<threads;++w)
                streamcore::audio_fir<false>(down.data(),up.data(),taps,2*n,channels,w,threads);
            for (int c=0;c<channels;c++) {
                std::vector<double> padded(2*n+30);
                for (int i=0;i<n+10;++i)
                    for (int k=0;k<12;++k)
                        padded[2*i+k]+=2.0*x[c*n+std::clamp(i-5,0,n-1)]*taps[k];
                for (int i=0;i<2*n;++i) {
                    double err=std::abs(padded[i+15]-up[2*c*n+i]);
                    assert(err<2e-6);
                    worst=std::max(worst,err);
                }
                for (int i=0;i<n;++i) {
                    double y=0;
                    for (int k=0;k<12;++k)
                        y+=padded[15+std::clamp(2*i+k-5,0,2*n-1)]*taps[k];
                    double err=std::abs(y-down[c*n+i]);
                    assert(err<2e-6);
                    worst=std::max(worst,err);
                }
            }
        }
    }
    std::cout<<"H3 audio FIR maximum absolute error "<<worst<<"\n";
}
