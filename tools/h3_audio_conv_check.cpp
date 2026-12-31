// Independent time-first convolution reference. C++17, assertions on.
#include "shared/h3_audio_conv.hpp"
#include <cassert>
#include <cstring>
#include <iostream>
#include <random>
#include <vector>
#ifdef NDEBUG
#error "Build with assertions enabled"
#endif
int main() {
    using namespace streamcore;
    std::mt19937 rng(31);
    std::uniform_real_distribution<float> dist(-1,1);
    int cases=0;
    for (int n : {1,2,3,7,25,57,127,128,129,253,256,259,512,1027,4097})
    for (int out : {1,8})
    for (int k : {3,7,11})
    for (int d : {1,3,5}) {
        int pad = (k-1)*d/2;
        bool valid = out==8 || (k==7 && d==1);
        assert(audio_conv_shape(n,8,out,k,1,pad,d)==valid);
        if (!valid) continue;
        std::vector<float> x(n*8), w(out*8*k), ref(n*out);
        for (float& f:x) f=dist(rng);
        for (float& f:w) f=dist(rng);
        for (int t=0;t<n;t++) for (int o=0;o<out;o++) {
            float sum=0;
            for (int c=0;c<8;c++) for (int j=0;j<k;j++) {
                int i=t+j*d-pad;
                if (0<=i && i<n) sum+=w.at((o*8+c)*k+j)*x.at(c*n+i);
            }
            ref[o*n+t]=sum;
        }
        for (int workers:{1,2,3,7,16}) {
            std::vector<float> actual(n*out+2,-222.f);
            for (int id=workers-1;id>=0;id--)
                audio_conv_eight(actual.data()+1,x.data(),w.data(),n,out,k,d,id,workers);
            assert(actual.front()==-222.f && actual.back()==-222.f);
            assert(!std::memcmp(ref.data(),actual.data()+1,ref.size()*sizeof(float)));
            ++cases;
        }
    }
    assert(!audio_conv_shape(0,8,1,7,1,3,1));
    assert(!audio_conv_shape(320000,16,8,7,1,3,1));
    assert(!audio_conv_shape(320000,8,7,7,1,3,1));
    assert(!audio_conv_shape(320000,8,8,5,1,2,1));
    assert(!audio_conv_shape(320000,8,8,3,2,1,1));
    assert(!audio_conv_shape(320000,8,8,7,1,2,1));
    assert(!audio_conv_shape(320000,8,8,7,1,6,2));
    assert(audio_conv_shape(320000,8,1,7,1,3,1));
    std::cout<<cases<<" BigVGAN convolution comparisons matched including edges, guards and worker splits\n";
}
