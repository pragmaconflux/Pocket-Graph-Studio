#include <android/bitmap.h>
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <memory>
#include "resize.hpp"

// NCHW float32 <-> software RGBA. Row stride can exceed width*4.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_abrah_nightmare_StudioPixels_copy(JNIEnv* e,jobject,jobject bitmap,jobject buffer,jboolean output){
    AndroidBitmapInfo info{};
    if(AndroidBitmap_getInfo(e,bitmap,&info)!=0 || info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888
       || info.width>1024 || info.height>1024 || info.stride<info.width*4)return false;
    const size_t n=info.width*info.height;
    auto *f=static_cast<float*>(e->GetDirectBufferAddress(buffer));
    if(!f || e->GetDirectBufferCapacity(buffer)<static_cast<jlong>(3*n))return false;
    void *memory=nullptr;
    if(AndroidBitmap_lockPixels(e,bitmap,&memory)!=0)return false;
    for(unsigned y=0;y<info.height;++y){
        auto *rgba=static_cast<uint8_t*>(memory)+y*info.stride;
        for(unsigned x=0;x<info.width;++x,rgba+=4){
            size_t i=y*info.width+x;
            if(output){
                for(int ch=0;ch<3;++ch){
                    float v=f[i+ch*n];
                    rgba[ch]=v>0 ? static_cast<uint8_t>(std::min(255.f,255.f*v+.5f)) : 0;
                }
                rgba[3]=255;
            }else for(int ch=0;ch<3;++ch)f[i+ch*n]=rgba[ch]/255.f;
        }
    }
    return AndroidBitmap_unlockPixels(e,bitmap)==0;
}


extern "C" JNIEXPORT jboolean JNICALL
Java_com_abrah_nightmare_StudioPixels_resizeRgb(JNIEnv* e, jobject, jobject bitmap, jbyteArray rgb,
                                               jint sw, jint sh, jintArray x, jintArray y) {
    AndroidBitmapInfo info{};
    if (!bitmap || !rgb || !x || !y || sw < 1 || sh < 1 ||
        AndroidBitmap_getInfo(e, bitmap, &info) != 0 ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        info.width > pocket_resize::max_edge || info.height > pocket_resize::max_edge ||
        info.width < static_cast<unsigned>(sw) || info.height < static_cast<unsigned>(sh) ||
        e->GetArrayLength(rgb) != sw*sh*3) return false;
    const int nx = static_cast<int>(info.width)*8, ny = static_cast<int>(info.height)*8;
    if (e->GetArrayLength(x) != nx || e->GetArrayLength(y) != ny) return false;
    // Own the tables while checking and using indices. Avoid pinning the
    // managed heap in a critical section during a whole frame conversion.
    std::unique_ptr<jint, decltype(&std::free)> taps(
        static_cast<jint*>(std::malloc((nx+ny)*sizeof(jint))), &std::free);
    if (!taps) return false;
    e->GetIntArrayRegion(x, 0, nx, taps.get());
    if (e->ExceptionCheck()) return false;
    e->GetIntArrayRegion(y, 0, ny, taps.get()+nx);
    if (e->ExceptionCheck()) return false;
    auto* bytes = e->GetByteArrayElements(rgb, nullptr);
    if (!bytes) return false;
    void* pixels = nullptr;
    bool ok = false;
    if (AndroidBitmap_lockPixels(e, bitmap, &pixels) == 0) {
        ok = pocket_resize::scale(reinterpret_cast<const uint8_t*>(bytes), sw, sh,
            static_cast<uint8_t*>(pixels), info.stride, info.width, info.height, taps.get(), taps.get()+nx);
        if (AndroidBitmap_unlockPixels(e, bitmap) != 0) ok = false;
    }
    e->ReleaseByteArrayElements(rgb, bytes, JNI_ABORT);
    return ok;
}
