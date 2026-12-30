// Linked only into Studio's dit_engine. An Android document grant may allow
// reads on a handle without allowing a new open on the underlying filename.
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

int pg_verified_model_fd(const char *path) {
    const char *dir = getenv("PG_MOSS_FD_DIR");
    if (!dir || !*dir || !path) return -1;
    size_t n = strlen(dir);
    if (strncmp(path,dir,n) || path[n]!='/') return -1;
    static const char *moss[] = {"dit.gguf","llm.gguf","vae.safetensors","tokenizer.json","moss_sft_4step_rank_64_lora.safetensors"};
    static const char *h3[]={"dit.gguf","llm.gguf","vae.gguf","audio_vae.safetensors","clipproj.safetensors"};
    const char **names=getenv("PG_H3_SHARED") ? h3 : moss;
    for (int i=0; i<5; ++i) {
        if (strcmp(path+n+1,names[i])) continue;
        char key[]="PG_MOSS_FD_0";
        key[sizeof(key)-2]+=(char)i;
        const char *value=getenv(key);
        if (!value || !*value) return -1;
        char *end;
        long num=strtol(value,&end,10);
        if (*end || num<3 || num>INT_MAX) return -1;
        int fd=(int)num;
        struct stat source, link;
        if ((fcntl(fd,F_GETFL)&O_ACCMODE)!=O_RDONLY || fstat(fd,&source) ||
            !S_ISREG(source.st_mode) || stat(path,&link) ||
            source.st_dev!=link.st_dev || source.st_ino!=link.st_ino) return -1;
        return fd;
    }
    return -1;
}

// Raw model loading uses mmap or pread. Both preserve the shared file offset.
extern int __real_open(const char *,int,...);
extern int __real___open_2(const char *,int);
extern FILE *__real_fopen(const char *,const char *);
static int borrowed(const char *path,int flags) {
    if ((flags & ~O_CLOEXEC)!=O_RDONLY) return -1;
    int fd=pg_verified_model_fd(path);
    return fd<0 ? -1 : fcntl(fd,F_DUPFD_CLOEXEC,3);
}
int __wrap_open(const char *path,int flags,...) {
    if ((flags&O_CREAT) || (flags&O_TMPFILE)==O_TMPFILE) {
        va_list args;
        va_start(args,flags);
        mode_t mode=va_arg(args,mode_t);
        va_end(args);
        return __real_open(path,flags,mode);
    }
    int fd=borrowed(path,flags);
    return fd<0 ? __real_open(path,flags) : fd;
}
int __wrap___open_2(const char *path,int flags) {
    int fd=borrowed(path,flags);
    return fd<0 ? __real___open_2(path,flags) : fd;
}

// Header parsers and libc++ streams need independent 64-bit cursors.
struct cursor { int fd; off_t pos, size; };
static int read_at(void *p,char *buf,int count) {
    struct cursor *c=p;
    ssize_t n;
    do { n=pread(c->fd,buf,(size_t)count,c->pos); } while (n<0 && errno==EINTR);
    if (n>0) c->pos+=n;
    return (int)n;
}
static off_t seek_to(void *p,off_t offset,int origin) {
    struct cursor *c=p;
    off_t base,next;
    switch (origin) {
        case SEEK_SET: base=0; break;
        case SEEK_CUR: base=c->pos; break;
        case SEEK_END: base=c->size; break;
        default: errno=EINVAL; return -1;
    }
    if (__builtin_add_overflow(base,offset,&next) || next<0) { errno=EINVAL; return -1; }
    return c->pos=next;
}
static int release(void *p) { free(p); return 0; }
FILE *__wrap_fopen(const char *path,const char *mode) {
    // Bionic libc++ adds the close-on-exec suffix to ifstream modes.
    // funopen owns only its cursor. The borrowed grant stays in the renderer.
    if (strcmp(mode,"rb") && strcmp(mode,"r") && strcmp(mode,"re") &&
        strcmp(mode,"rbe") && strcmp(mode,"reb")) return __real_fopen(path,mode);
    int fd=pg_verified_model_fd(path);
    if (fd<0) return __real_fopen(path,mode);
    struct stat st;
    if (fstat(fd,&st)) return NULL;
    struct cursor *c=malloc(sizeof(*c));
    if (!c) return NULL;
    *c=(struct cursor){fd,0,st.st_size};
    FILE *stream=funopen(c,read_at,NULL,seek_to,release);
    if (!stream) free(c);
    return stream;
}
