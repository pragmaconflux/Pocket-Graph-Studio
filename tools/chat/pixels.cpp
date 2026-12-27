#include <android/bitmap.h>
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>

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

