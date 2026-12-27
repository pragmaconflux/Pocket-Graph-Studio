#include "conditioning/moss_weights.hpp"
#include "conditioning/nm_cond_cache.hpp"
#include "core/tensor.hpp"
#include <cassert>
#include <iostream>

using namespace pocket_moss;
int main() {
    std::string prefix = "<|im_start|>user\n", suffix = "<|im_end|>\n<|im_start|>assistant\n<think>\n";
    auto parse = [&](std::string s) {
        return split(prefix+s+suffix, prefix.size(), prefix.size()+s.size());
    };
    for (const char* p : {"","plain", "(label)", "[字]", "(1:1)", "(bad:.)", "(big:2.1)", "(x:0.09)",
                          "(x:0.001)", "(x:99999999999999999999)", "(a (b:1.2):1.5)", "(:1.2)", "(a:1.5"}) {
        assert(parse(p) == Spans({{prefix+p+suffix,1.f}}));
    }
    assert(parse("(樹木:1.0)") == parse("樹木"));
    assert(parse("red (樹木:1.20) (spring:0.8)") ==
           Spans({{prefix+"red ",1.f},{"樹木",1.2f},{" ",1.f},{"spring",0.8f},{suffix,1.f}}));
    assert(parse("(a:0.1)(b:2.0)") == Spans({{prefix,1.f},{"a",.1f},{"b",2.f},{suffix,1.f}}));
    assert(parse(std::string(100000, '(')).size() == 1);
    auto vals=sd::Tensor<float>({4,3,2});
    for (int i=0;i<vals.numel();++i) vals[i]=i-8;
    auto ref = sd::ops::slice(vals,1,0,3);
    const float* original = vals.data();
    auto moved = std::move(vals);
    assert(moved.data()==original);
    std::vector<float> weights={1.f,1.25f,.5f};
    scale(moved.data(),moved.numel(),4,weights);
    for(int i=0;i<moved.numel();++i) assert(moved[i]==ref[i]*weights[(i/4)%3]);
    std::cout<<"Span parsing, template isolation, in-place token scaling and tensor move passed\n";
    using C=nm::CondCache<std::string>;
    C cache;
    nm::CondCacheConfig cfg{true,10,2};
    int computed=0;
    C::Result r;
    auto get=[&](std::string name, size_t len=4, bool eligible=true){
        return cache.get_or_compute(cfg,name,eligible,[&]{++computed; return std::string(len,name[0]);},
                                    [](const std::string& s){return s.size();},&r);
    };
    get("A");get("B");assert(cache.entries()==2 && cache.bytes()==10);
    get("A");assert(computed==2 && r==C::Result::HIT);
    get("C");get("A");assert(r==C::Result::HIT);
    get("B");assert(r==C::Result::MISS && cache.bytes()==10);
    cfg.max_bytes=5;
    get("B");assert(r==C::Result::HIT && cache.bytes()==5 && cache.entries()==1);
    get("C",20);assert(cache.bytes()==5 && cache.entries()==1);
    cfg.max_entries=0;
    get("A");assert(cache.bytes()==0 && cache.entries()==0);
    cfg.max_entries=2;
    get("A");cfg.enabled=false;get("A");assert(cache.bytes()==0 && r==C::Result::BYPASS);
    assert(nm::cond_key(1,"(fox:1.2)",0,768,768,false,{})!=nm::cond_key(1,"(fox:0.8)",0,768,768,false,{}));
    std::cout<<"Cache hits, eviction, budget reduction, oversize, disable and weight-specific keys passed\n";
}
