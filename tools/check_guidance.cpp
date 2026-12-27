#include "shared/pg_guidance.hpp"
#include <cassert>
int main(){
    using namespace pg094;
    assert(taper(1.f,.1f)==1.f && taper(2.f,1.f)==2.f && taper(2.f,0.f)==1.5f);
    assert(taper(2.f,.8f)>taper(2.f,.3f) && taper(2.f,NAN)==2.f);
    float a[]={.2f,.4f,.6f},b[]={.4f,.8f,1.2f},flat[]={1,1,1};
    assert(std::abs(gain(a,b,3,.5f)-.75f)<1e-5);
    assert(gain(b,a,3,1)==1 && gain(a,flat,3,1)==1);
    puts("PASS guidance taper and stable rescale");
}

