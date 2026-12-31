// Android ProcessBuilder closes inherited descriptors. Receive exactly five
// read-only SAF handles from the parent before exec of the existing backend.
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
#include <stdint.h>
#include <dlfcn.h>

enum { N = 5 };
static const char *names[N]={"dit.gguf","llm.gguf","vae.safetensors","tokenizer.json","moss_sft_4step_rank_64_lora.safetensors"};
static int channel=-1;
static const char *part="bridge";
static int reject(const char *msg) {
    int reason=errno;
    char text[144];
    snprintf(text,sizeof(text),"E%s: %s (errno %d)\n",part,msg,reason);
    if(channel>=0) send(channel,text,strlen(text),MSG_NOSIGNAL);
    fprintf(stderr,"Shared MOSS: %s",text+1);
    return 125;
}
static int receive_files(int peer, int *fds) {
    union {struct cmsghdr align; char data[CMSG_SPACE(N*sizeof(int))+CMSG_SPACE(sizeof(struct ucred))];} control = {0};
    char b=0;
    struct iovec v={&b,1};
    struct msghdr m={0};
    m.msg_iov=&v; m.msg_iovlen=1;
    m.msg_control=control.data; m.msg_controllen=sizeof(control.data);
    ssize_t count;
    do { count=recvmsg(peer,&m,MSG_CMSG_CLOEXEC); } while(count<0 && errno==EINTR);
    if (count<0) return 0;
    errno=EPROTO;
    if (count!=1 || b!='M' || (m.msg_flags & (MSG_CTRUNC|MSG_TRUNC))) return 0;
    struct cmsghdr *h=CMSG_FIRSTHDR(&m);
    while(h && (h->cmsg_level!=SOL_SOCKET || h->cmsg_type!=SCM_RIGHTS)) h=CMSG_NXTHDR(&m,h);
    if(!h || h->cmsg_level!=SOL_SOCKET || h->cmsg_type!=SCM_RIGHTS ||
       h->cmsg_len!=CMSG_LEN(N*sizeof(int))) return 0;
    memcpy(fds,CMSG_DATA(h),N*sizeof(int));
    return 1;
}
// Different providers allow different operations on the same document grant.
// Validate the actual handle before deciding if normal path reads also work.
static int direct=0;
static int prepare(int fd,const char *dir,int i,const char *number) {
    char path[PATH_MAX];
    part=names[i];
    int n=snprintf(path,sizeof(path),"%s/%s",dir,part);
    if(n<=0 || n>=(int)sizeof(path)){errno=ENAMETOOLONG;return reject("link path");}
    int flags=fcntl(fd,F_GETFL);
    if(flags<0)return reject("get flags");
    if((flags&O_ACCMODE)!=O_RDONLY){errno=EACCES;return reject("expected read-only handle");}
    struct stat src,via;
    if(fstat(fd,&src))return reject("stat handle");
    if(!S_ISREG(src.st_mode)||src.st_size<1){errno=EINVAL;return reject("not a regular file");}
    if(stat(path,&via))return reject("stat link");
    if(via.st_dev!=src.st_dev || via.st_ino!=src.st_ino || via.st_size!=src.st_size){
        errno=ESTALE;return reject("link identity");
    }
    unsigned char byte;
    ssize_t got;
    do { got=pread(fd,&byte,1,src.st_size-1); } while(got<0 && errno==EINTR);
    if(got!=1){if(!got)errno=EIO;return reject("read last byte");}
    void *map=mmap(NULL,1,PROT_READ,MAP_PRIVATE,fd,0);
    if(map==MAP_FAILED)return reject("map model");
    volatile unsigned char probe=*(unsigned char*)map;
    (void)probe;
    munmap(map,1);

    char key[]="PG_MOSS_FD_0";
    key[sizeof(key)-2]+=(char)i;
    int f=open(path,O_RDONLY|O_CLOEXEC);
    if(f>=0) {
        if(fstat(f,&via))return reject("stat reopened file");
        if(via.st_dev!=src.st_dev || via.st_ino!=src.st_ino || via.st_size!=src.st_size){
            errno=ESTALE;return reject("reopened identity");
        }
        if(!strcmp(part,"tokenizer.json")){
            // The host reads this by name, before the engine's handle adapter runs.
            ssize_t got;
            do { got=pread(f,&byte,1,0); } while(got<0 && errno==EINTR);
            if(got!=1){if(!got)errno=EIO;return reject("read model-directory tokenizer");}
        }
        close(f);
        unsetenv(key);
    } else {
        if(!strcmp(part,"tokenizer.json"))return reject("open model-directory tokenizer");
        // No new permission or duplicate model. Use only this verified descriptor.
        if(setenv("PG_MOSS_FD_DIR",dir,1) || setenv(key,number,1))return reject("prepare file handle");
        direct=1;
    }
    return 0;
}
int main(int argc,char **argv) {
    if(argc>=5 && !strcmp(argv[1],"--studio-tool") && argv[2][0]=='/'){
        void *h=dlopen(argv[2],RTLD_NOW|RTLD_LOCAL);
        if(!h)return 101;
        int (*entry)(int,char**)=dlsym(h,"pg_studio_tool");
        return entry ? entry(argc,argv) : 102;
    }
    // bridge, socket, model directory, five destination fds, original absolute executable + args
    if(argc<9 || strncmp(argv[1],"pgl-moss-",9)!=0 || argv[2][0]!='/' ||
       (argv[8][0]!='/' && strcmp(argv[8],"--check")))return reject("bad arguments");
    if(getenv("PG_H3_SHARED")){
        names[2]="vae.gguf"; names[3]="audio_vae.safetensors"; names[4]="clipproj.safetensors";
    }
    alarm(15);
    int target[N],high=2;
    for(int i=0;i<N;i++){
        char *end;
        long x=strtol(argv[3+i],&end,10);
        if(*end || x<3 || x>1048575)return reject("invalid descriptor");
        for(int j=0;j<i;j++)if(target[j]==x)return reject("duplicate descriptor");
        if(fcntl((int)x,F_GETFD)>=0 || errno!=EBADF)return reject("descriptor occupied");
        target[i]=(int)x;
        if(x>high)high=(int)x;
    }
    struct sockaddr_un addr={0};
    addr.sun_family=AF_UNIX;
    size_t len=strlen(argv[1]);
    if(len>=sizeof(addr.sun_path))return reject("socket name");
    memcpy(addr.sun_path+1,argv[1],len);
    int listener=socket(AF_UNIX,SOCK_STREAM|SOCK_CLOEXEC,0);
    if(listener<0 || bind(listener,(struct sockaddr*)&addr,offsetof(struct sockaddr_un,sun_path)+1+len) ||
       listen(listener,1)) return reject("listen");
    int peer=accept4(listener,NULL,NULL,SOCK_CLOEXEC);
    close(listener);
    struct ucred cred;
    socklen_t size=sizeof(cred);
    if(peer<0 || getsockopt(peer,SOL_SOCKET,SO_PEERCRED,&cred,&size) ||
       cred.uid!=getuid() || cred.pid!=getppid()) return reject("unexpected peer");
    channel=peer;
    int fds[N], safe[N];
    if(!receive_files(peer,fds))return reject("invalid handles");
    // Stage outside the target range so even permuted low FD numbers work.
    int reply=fcntl(peer,F_DUPFD_CLOEXEC,high+1);
    if(reply<0)return reject("reply descriptor");
    channel=reply;
    close(peer);
    for(int i=0;i<N;i++){
        safe[i]=fcntl(fds[i],F_DUPFD_CLOEXEC,high+1);
        if(safe[i]<0)return reject("descriptor limit");
        close(fds[i]);
    }
    for(int i=0;i<N;i++){
        part=names[i];
        if(dup2(safe[i],target[i])<0)return reject("assign descriptor");
        close(safe[i]);
    }
    for(int i=0;i<N;i++) {
        int rc=prepare(target[i],argv[2],i,argv[3+i]);
        if(rc)return rc;
    }
    part="bridge";
    if(send(reply,direct?"D":"Y",1,MSG_NOSIGNAL)!=1)return reject("no acknowledgement");
    channel=-1;
    close(reply);
    alarm(0);
    if(!strcmp(argv[8],"--check"))return 0;
    execv(argv[8],argv+8);
    return reject("cannot start backend");
}
