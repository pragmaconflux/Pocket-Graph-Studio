#include "shared/pg_fourstep.hpp"
#include <cassert>
#include <cstdio>
struct Sample {
    int sample_steps = 4;
    float *custom_sigmas = nullptr;
    int custom_sigmas_count = 0;
};
int main() {
    using namespace pg_fourstep;
    assert(!matches(nullptr));
    assert(!matches("lora_latest.safetensors"));
    assert(!matches("/storage/moss_sft_4step_rank_64_lora.safetensors.bak"));
    assert(matches("/storage/emulated/0/MOSS-S24/moss_sft_4step_rank_64_lora.safetensors"));
    assert(matches("moss_sft_4step_rank_64_lora.safetensors"));
    Sample a;
    assert(!configure(a, false, false));
    assert(!configure(a, true, true));
    a.sample_steps=24;
    assert(!configure(a, true, false));
    assert(!a.custom_sigmas && !a.custom_sigmas_count);
    Sample b;
    assert(configure(b,true,false));
    assert(b.custom_sigmas_count==5);
    const float expected[]={1.0f,0.91f,0.717f,0.024f,0.0f};
    for(int i=0;i<5;i++) assert(b.custom_sigmas[i]==expected[i]);
    assert(active(b.custom_sigmas,5) && !active(b.custom_sigmas,4) && !active(nullptr,5));
    const float other[]={1.0f,0.9f,0.717f,0.024f,0.0f};
    assert(!active(other,5));
    // Every slider position must start higher than the one before it, and fall to zero.
    float last=0;
    for(int i=1;i<100;i++){
        auto s=partial(i/100.0f);
        assert(s[0]>last && s[0]<1 && s.size()>=2 && s.size()<=5 && s.back()==0);
        for(size_t j=1;j<s.size();j++)assert(s[j]<s[j-1]);
        last=s[0];
    }
    auto steps=[](float d){return partial(d).size()-1;};
    assert(steps(1)==4 && active(partial(1).data(),5));
    assert(steps(.02f)==1 && steps(.15f)==2 && steps(.30f)==2 && steps(.45f)==2);
    assert(steps(.65f)==3 && steps(.85f)==3 && steps(.90f)==4);
    assert(partial(0)[0]>0 && partial(.30f)[0]>.68f && partial(.30f)[0]<.69f);
    Sample next;
    assert(!next.custom_sigmas && !next.custom_sigmas_count);
    std::puts("Native filename, exact noise levels, isolation, partial denoise and incompatible options passed.");
}
