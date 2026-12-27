#include "pg_subtract.hpp"
#include <cassert>
#include <limits>
#include <cstdio>

int main() {
    float a[] = {9,8, 3,4, 7,6};
    const float b[] = {100,100, 0,1, 0,3, 100,100};
    assert(pg_subtract(a,b,2,3,4,1,1,0));
    assert(a[2]==3 && a[3]==4);
    assert(pg_subtract(a,b,2,3,4,1,1,.5));
    assert(std::abs(a[2]-a[3])<1e-6 && std::abs(std::hypot(a[2],a[3])-5)<1e-5);
    assert(a[0]==9 && a[1]==8 && a[4]==7 && a[5]==6);
    assert(!pg_subtract(a,b,2,3,2,1,1,.1));
    assert(!pg_subtract(a,b,2,3,4,1,1,std::numeric_limits<double>::quiet_NaN()));
    assert(!pg_subtract(a,b,2,3,4,1,1,1.1));
    assert(!pg_subtract(a,a,2,3,3,1,1,1));
    float rows[] = {1,0, 2,0};
    assert(pg_subtract(rows,b+2,2,2,1,0,0,.15));
    assert(rows[1]<0 && rows[3]<0);
    std::puts("Passed native subtraction math, bypass, shape, norm and invalid-input tests.");
}
