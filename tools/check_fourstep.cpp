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
    Sample next;
    assert(!next.custom_sigmas && !next.custom_sigmas_count);
    std::puts("Native filename, exact noise levels, isolation and incompatible options passed.");
}
