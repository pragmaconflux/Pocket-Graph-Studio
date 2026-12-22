#pragma once
#include <cmath>
#include <cstddef>
#include <vector>

// MOSS c_crossattn is [features, tokens, 1] with contiguous features.
// Pool only the negative user text. Do not align unrelated token positions.
// Preserve each positive row's norm and leave the chat wrapper untouched.
inline bool pg_subtract(float* pos, const float* neg, size_t width, size_t np, size_t nn,
                        size_t head, size_t tail, double strength) {
    if (!pos || !neg || !width || np <= head+tail || nn <= head+tail ||
        !std::isfinite(strength) || strength < 0 || strength > 1) return false;
    if (!strength) return true;
    std::vector<double> direction(width);
    for (size_t i=head; i<nn-tail; i++)
        for (size_t j=0;j<width;j++) direction[j]+=neg[i*width+j];
    double sum=0;
    for (double& v:direction) {
        v/=double(nn-head-tail);
        sum+=v*v;
    }
    if (!std::isfinite(sum) || sum<1e-20) return false;
    for (size_t i=head;i<np-tail;i++) {
        auto* row=pos+i*width;
        double before=0, after=0;
        for(size_t j=0;j<width;j++){
            const double x=row[j], y=x-strength*direction[j];
            before+=x*x;
            after+=y*y;
        }
        if(!std::isfinite(before+after) || after<1e-20) return false;
        const double scale=std::sqrt(before/after);
        for(size_t j=0;j<width;j++) row[j]=float((row[j]-strength*direction[j])*scale);
    }
    return true;
}
