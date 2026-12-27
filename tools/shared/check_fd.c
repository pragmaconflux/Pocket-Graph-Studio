// ARM64 unit harness. Model handles, file permissions and syscalls are simulated.
// Exercise the production bridge validation and stream adapter without Android.
#define _GNU_SOURCE
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <sys/mman.h>
#include <sys/types.h>
#include <fcntl.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <signal.h>
#include <errno.h>
#include <limits.h>
#include <linux/limits.h>
#include <stdint.h>

static const off_t length=5379417312LL;
static int mismatch, denied, writable, map_fail, truncated, fail_code;
static char key0[32],key1[32];
static int strcompare(const char *a,const char *b,size_t n){
    for(size_t i=0;i<n;++i){if(a[i]!=b[i])return 1;if(!a[i])break;}return 0;
}
static size_t strsize(const char *a){size_t n=0;while(a[n])n++;return n;}
static int store(const char *key,const char *v,int unused) {
    char *p=!strcompare(key,"PG_MOSS_FD_DIR",32)?key0:key1;
    int i=0;do{p[i]=v[i];}while(v[i++]);return 0;
}
static const char *lookup(const char *key){
    if(!strcompare(key,"PG_MOSS_FD_DIR",32))return key0;
    if(!strcompare(key,"PG_MOSS_FD_1",32))return key1;
    return NULL;
}
static int info(int fd,struct stat *s){
    if(fd!=123 && fd!=345)return -1;
    s->st_mode=S_IFREG;s->st_dev=10;s->st_ino=42;s->st_size=length;return 0;
}
static int path_info(struct stat *s){info(123,s);if(mismatch)s->st_ino++;return 0;}
static int read_block(int fd,void *buf,size_t n,off_t pos){
    if((fd!=123 && fd!=345) || truncated || pos>=length)return 0;
    if(n>length-pos)n=length-pos;
    for(size_t i=0;i<n;i++)((char*)buf)[i]=(char)(pos+i);
    return (int)n;
}
static long tolong(const char *a,char **e){
    long n=0;while(*a>='0'&&*a<='9')n=n*10+*a++-'0';*e=(char*)a;return n;
}
static char arena[2048];
static int used;
static void *alloc(size_t n){used+=n;return &arena[used-n];}
#undef errno
#define errno fail_code
#define strncmp strcompare
#define strcmp(a,b) strcompare(a,b,SIZE_MAX)
#define strlen strsize
#define strtol(a,b,c) tolong(a,b)
#define fstat info
#define stat(a,b) path_info(b)
#define fcntl(a,b,...) ((b)==F_GETFL ? (writable?O_RDWR:O_RDONLY) : 908)
#define pread read_block
#define malloc alloc
#define free(p) ((void)0)
#define funopen(c,...) ((FILE*)(c))
#define getenv lookup
#define setenv store
#define unsetenv(key) (key1[0]=0)
#define mmap(...) (map_fail?MAP_FAILED:(void*)arena)
#define munmap(...) 0
#define close(...) 0
#define send(...) 0
#define snprintf(...) 1
#define fprintf(...) 0
#define main bridge_main
#define open(...) (denied?-1:345)
#include "moss_bridge.c"
#undef main
#undef open
#include "model_fd.c"
FILE *__real_fopen(const char *path,const char *mode){return NULL;}
int __real_open(const char *path,int flags,...){return -1;}
int __real___open_2(const char *path,int flags){return -1;}
#define REQUIRE(test) if(!(test))return __LINE__
int run(void){
    const char *path="/studio/llm.gguf";
    REQUIRE(!prepare(123,"/studio",1,"123") && !direct);
    REQUIRE(!prepare(123,"/studio",3,"123") && !direct);
    denied=1;
    REQUIRE(prepare(123,"/studio",3,"123")==125 && !direct);
    REQUIRE(!prepare(123,"/studio",1,"123") && direct);
    REQUIRE(__wrap_open(path,O_RDONLY)==908);
    REQUIRE(__wrap___open_2(path,O_RDONLY|O_CLOEXEC)==908);
    REQUIRE(__wrap_open(path,O_RDWR)==-1);
    REQUIRE(__wrap_fopen(path,"wb")==NULL);
    REQUIRE(__wrap_fopen(path,"r+")==NULL);
    REQUIRE(__wrap_fopen(path,"rbe+")==NULL);
    REQUIRE(__wrap_fopen(path,"rbe")!=NULL);
    REQUIRE(__wrap_fopen(path,"re")!=NULL);
    REQUIRE(__wrap_fopen(path,"reb")!=NULL);
    REQUIRE(__wrap_fopen("/else/llm.gguf","rb")==NULL);
    REQUIRE(__wrap_fopen("/studio/dit.gguf","rb")==NULL);
    struct cursor *a=(struct cursor*)__wrap_fopen(path,"rb");
    struct cursor *b=(struct cursor*)__wrap_fopen(path,"r");
    REQUIRE(a && b && a!=b);
    REQUIRE(seek_to(a,-1,SEEK_END)==length-1);
    struct cursor *cpp=(struct cursor*)__wrap_fopen(path,"rbe");
    REQUIRE(cpp && seek_to(cpp,0,SEEK_END)==length && seek_to(cpp,0,SEEK_SET)==0);
    char data[2];
    REQUIRE(read_at(a,data,2)==1 && (unsigned char)data[0]==(unsigned char)(length-1));
    REQUIRE(read_at(a,data,2)==0);
    REQUIRE(read_at(b,data,2)==2 && data[0]==0 && data[1]==1);
    REQUIRE(seek_to(b,-3,SEEK_CUR)==-1 && b->pos==2);
    REQUIRE(seek_to(a,INT64_MAX,SEEK_CUR)==-1 && a->pos==length);
    mismatch=1;
    REQUIRE(__wrap_fopen(path,"rb")==NULL);
    REQUIRE(__wrap_fopen(path,"rbe")==NULL);
    REQUIRE(prepare(123,"/studio",1,"123")==125);
    mismatch=0;writable=1;
    REQUIRE(prepare(123,"/studio",1,"123")==125);
    writable=0;truncated=1;
    REQUIRE(prepare(123,"/studio",1,"123")==125);
    truncated=0;map_fail=1;
    REQUIRE(prepare(123,"/studio",1,"123")==125);
    return 0;
}
