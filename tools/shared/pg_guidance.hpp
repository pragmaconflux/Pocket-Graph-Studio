#pragma once
#include <algorithm>
#include <cmath>
#include <cstdio>
namespace pg094 {
// Fade only the extra guidance, keeping the negative branch live for all steps.
inline float taper(float cfg, float sigma) {
    if (cfg <= 1.f || !std::isfinite(sigma)) return cfg;
    const float t = std::clamp(sigma, 0.f, 1.f);
    return 1.f + (cfg-1.f) * (0.5f + 0.5f*t*t*(3.f-2.f*t));
}
// Center before squaring to avoid cancellation with bright, low-contrast samples.
inline float gain(const float *p, const float *g, size_t n, float amount) {
    if(n<2 || !(amount>0)) return 1.f;
    double a=0,b=0;
    for(size_t i=0;i<n;i++){a+=p[i];b+=g[i];}
    a/=n;b/=n;
    double x=0,y=0;
    for(size_t i=0;i<n;i++){
        const double dx=p[i]-a,dy=g[i]-b;
        x+=dx*dx;y+=dy*dy;
    }
    if(!(x>0 && y>1e-12) || !std::isfinite(x+y)) return 1.f;
    return 1.f+std::min(1.f,amount)*(std::clamp(float(std::sqrt(x/y)),0.25f,1.f)-1.f);
}
}

