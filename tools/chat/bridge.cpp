#include "llama.h"
#include <jni.h>
#include <string>
#include <cstdlib>
#include <memory>
#include <mutex>
#include <algorithm>
#include <vector>
#include <atomic>

// The caller holds the descriptor and Studio's engine lease for this whole call.
// No model, prompt or KV state survives the call.
static std::atomic_bool stopped{false};
static bool abort_chat(void *) { return stopped.load(); }
extern "C" JNIEXPORT void JNICALL
Java_com_abrah_nightmare_PocketChatNative_stop(JNIEnv*, jobject) { stopped=true; }
extern "C" JNIEXPORT jint JNICALL
Java_com_abrah_nightmare_PocketChatNative_generate(JNIEnv *e, jobject sink, jint fd, jbyteArray text,
                                                  jint ctx, jint threads, jfloat temp) {
    try {
        static std::once_flag once;
        std::call_once(once, []{llama_backend_init();});
        stopped=false;
        auto cb=e->GetMethodID(e->GetObjectClass(sink),"receive","([B)Z");
        if(!cb || fd<0 || ctx<1024 || ctx>4096) return -1;
        auto mp=llama_model_default_params();
        mp.n_gpu_layers=0; mp.load_mode=LLAMA_LOAD_MODE_MMAP;
        // Keep pages file-backed on mobile. Repacking can create a second, private multi-GB copy.
        mp.use_extra_bufts=false;
        mp.progress_callback=[](float,void*){return !stopped.load();};
#ifdef _WIN32
        const char *test_file=std::getenv("STUDIO_CHAT_TEST_MODEL");
        if(!test_file) return -1;
        std::string path(test_file);
#else
        auto path="/proc/self/fd/"+std::to_string(fd);
#endif
        std::unique_ptr<llama_model,decltype(&llama_model_free)> model(
            llama_model_load_from_file(path.c_str(),mp),llama_model_free);
        if(!model) return -1;
        const auto *vocab=llama_model_get_vocab(model.get());
        int length=e->GetArrayLength(text);
        if(length<1 || length>262144) return -2;
        std::string prompt(length,' ');
        e->GetByteArrayRegion(text,0,length,reinterpret_cast<jbyte*>(prompt.data()));
        std::vector<llama_token> tokens(ctx);
        auto n=llama_tokenize(vocab,prompt.data(),length,tokens.data(),ctx,true,true);
        if(n<1 || n>ctx-128) return -2;
        auto cp=llama_context_default_params();
        cp.n_ctx=ctx; cp.n_batch=256; cp.n_ubatch=128; cp.n_threads=cp.n_threads_batch=std::clamp<int>(threads,1,6);
        cp.abort_callback=abort_chat;
        std::unique_ptr<llama_context,decltype(&llama_free)> state(
            llama_init_from_model(model.get(),cp), llama_free);
        if(!state) return -3;
        auto *c=state.get();
        for(int at=0;at<n;at+=256){
            if(stopped || llama_decode(c,llama_batch_get_one(tokens.data()+at,std::min(256,n-at)))) return -4;
        }
        std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)> sample(
            llama_sampler_chain_init(llama_sampler_chain_default_params()),llama_sampler_free);
        auto s=sample.get();
        if(temp<=0) llama_sampler_chain_add(s,llama_sampler_init_greedy());
        else {
            llama_sampler_chain_add(s,llama_sampler_init_top_k(40));
            llama_sampler_chain_add(s,llama_sampler_init_top_p(.9f,1));
            llama_sampler_chain_add(s,llama_sampler_init_temp(temp));
            llama_sampler_chain_add(s,llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }
        const int limit=std::min<int>(1024,ctx-n);
        for(int i=0;i<limit && !stopped;++i){
            llama_token t=llama_sampler_sample(s,c,-1);
            if(llama_vocab_is_eog(vocab,t)) return 0;
            char piece[4096];
            auto len=llama_token_to_piece(vocab,t,piece,sizeof(piece),0,true);
            if(len<0) return -4;
            auto bytes=e->NewByteArray(len);
            if(!bytes) return -3;
            e->SetByteArrayRegion(bytes,0,len,reinterpret_cast<jbyte*>(piece));
            auto more=e->CallBooleanMethod(sink,cb,bytes);
            e->DeleteLocalRef(bytes);
            if(e->ExceptionCheck() || !more || stopped) return -4;
            if(llama_decode(c,llama_batch_get_one(&t,1))) return -4;
        }
        return 1;
    } catch(...) {return -3;}
}

