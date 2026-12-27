// MSVC host test for the android reader using the current five-file model pack.
#include <cassert>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <cstdint>
#include <cerrno>
#include <cstring>
namespace fs=std::filesystem;
static std::ifstream source;
static int64_t length;
static std::string key;
extern "C" int pg_verified_model_fd(const char* path){return key==path ? 101 : -1;}
struct FakeStat { int64_t st_size; };
static int info(int fd,FakeStat *p){assert(fd==101);p->st_size=length;return 0;}
static int read_at(int fd,char* data,size_t count,int64_t off){
    assert(fd==101);
    source.clear();
    source.seekg(off);
    source.read(data,count);
    return (int)source.gcount();
}
#define PG_STREAM_HOST_TEST
#define stat FakeStat
#define fstat info
#define pread read_at
#include "model_input.hpp"
#undef pread
#undef stat
#undef fstat
int main(int argc,char** argv){
    assert(argc==2);
    for(auto name:{"dit.gguf","llm.gguf","vae.safetensors","moss_sft_4step_rank_64_lora.safetensors","tokenizer.json"}){
        fs::path file=fs::path(argv[1])/name;
        length=fs::file_size(file);
        key=std::string("unopenable/")+name;
        source.open(file,std::ios::binary);
        assert(source.is_open());
        pg::Input a(key,std::ios::binary),b(key,std::ios::binary),local(file.string(),std::ios::binary);
        assert(a.is_open() && b.is_open() && local.is_open());
        a.seekg(0,a.end);
        assert(a.tellg()==length && b.tellg()==0);
        char x[65539],y[65539];
        for(int64_t pos : {int64_t(0),int64_t(16383),length/2,length-(int64_t)sizeof(x)}){
            a.seekg(pos,a.beg);
            local.seekg(pos,local.beg);
            a.read(x,sizeof(x)); local.read(y,sizeof(y));
            assert(a && local && !memcmp(x,y,sizeof(x)));
            assert(a.tellg()==pos+(int64_t)sizeof(x));
            a.seekg(-3,a.cur); a.read(x,3);
            assert(!memcmp(x,y+sizeof(x)-3,3));
        }
        assert(b.tellg()==0);
        b.read(x,4);
        if (file.extension()==".gguf")assert(!memcmp(x,"GGUF",4));
        a.read(x,1);assert(!a);
        a.clear();a.seekg(0);a.read(y,4);assert(!memcmp(y,x,4));
        a.close();assert(!a.is_open());source.close();
        std::cout<<name<<" "<<length<<" bytes: parser seek/read comparison passed\n";
    }
}
