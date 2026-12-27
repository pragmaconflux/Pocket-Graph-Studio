// ABGR order is immaterial for equal per-channel coverage. Android ARGB_8888
// getPixels supplies 0xAARRGGBB ints, opaque for all diffusion patches.
#include <jni.h>
#include <arm_neon.h>
static inline uint8x8_t div255(uint16x8_t x){
    uint16x8_t t=vaddq_u16(x,vdupq_n_u16(1));
    return vshrn_n_u16(vaddq_u16(t,vshrq_n_u16(x,8)),8);
}
__attribute__((visibility("default"))) void blendRows(uint32_t *dst,const uint32_t *src,const uint32_t *mask,const uint8_t *fx,const uint8_t *fy,int width,int height){
    for(int y=0;y<height;y++){
        int i=0;
        const uint8x8_t vy=vdup_n_u8(fy[y]);
        for(;i+8<=width;i+=8){
            const int j=y*width+i;
            uint8x8_t alpha=div255(vmull_u8(vld1_u8(fx+i),vy));
            if(mask)alpha=div255(vmull_u8(alpha,vld4_u8((const uint8_t*)(mask+j)).val[0]));
            uint8x8x4_t a=vld4_u8((const uint8_t*)(dst+j));
            uint8x8x4_t b=vld4_u8((const uint8_t*)(src+j));
            for(int k=0;k<3;k++){
                uint16x8_t sum=vmlal_u8(vmull_u8(a.val[k],vmvn_u8(alpha)),b.val[k],alpha);
                a.val[k]=div255(vaddq_u16(sum,vdupq_n_u16(127)));
            }
            a.val[3]=vbsl_u8(vceq_u8(alpha,vdup_n_u8(0)),a.val[3],vdup_n_u8(255));
            vst4_u8((uint8_t*)(dst+j),a);
        }
        for(;i<width;i++){
            int j=y*width+i,weight=fx[i]*fy[y]/255;
            if(mask)weight=weight*(mask[j]&255)/255;
            if(!weight)continue;
            uint32_t out=0xff000000;
            for(int s=0;s<24;s+=8)out|=((((dst[j]>>s)&255)*(255-weight)+((src[j]>>s)&255)*weight+127)/255)<<s;
            dst[j]=out;
        }
    }
}
JNIEXPORT jboolean JNICALL Java_com_abrah_nightmare_LabBlend_mergeBand(JNIEnv *env,jclass type,jintArray a,jintArray b,jintArray m,jbyteArray x,jbyteArray y,jint w,jint h){
    if(!a||!b||!x||!y||w<1||w>4096||h<1||h>64)return JNI_FALSE;
    #define LENGTH(t) (*env)->GetArrayLength(env,t)
    if(LENGTH(a)<w*h||LENGTH(b)<w*h||(m&&LENGTH(m)<w*h)||LENGTH(x)<w||LENGTH(y)<h)return JNI_FALSE;
    jbyte xx[4096],yy[64];
    (*env)->GetByteArrayRegion(env,x,0,w,xx);
    (*env)->GetByteArrayRegion(env,y,0,h,yy);
    jint *dst=(*env)->GetIntArrayElements(env,a,0);
    if(!dst)return JNI_FALSE;
    jint *src=(*env)->GetIntArrayElements(env,b,0);
    jint *mask=(m&&src)?(*env)->GetIntArrayElements(env,m,0):0;
    int ok=src&&(!m||mask);
    if(ok)blendRows((uint32_t*)dst,(uint32_t*)src,(uint32_t*)mask,(uint8_t*)xx,(uint8_t*)yy,w,h);
    if(mask)(*env)->ReleaseIntArrayElements(env,m,mask,JNI_ABORT);
    if(src)(*env)->ReleaseIntArrayElements(env,b,src,JNI_ABORT);
    (*env)->ReleaseIntArrayElements(env,a,dst,ok?0:JNI_ABORT);
    return ok;
}
