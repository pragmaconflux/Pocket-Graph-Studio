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

enum { N = 5 };
static const char *names[N]={"dit.gguf","llm.gguf","vae.safetensors","tokenizer.json","lora_latest.safetensors"};
static int reject(const char *msg) {
    fprintf(stderr,"Shared MOSS: %s (%d)\n",msg,errno);
    return 125;
}
static int receive_files(int peer, int *fds) {
    union {struct cmsghdr align; char data[CMSG_SPACE(N*sizeof(int))];} control = {0};
    char b=0;
    struct iovec v={&b,1};
    struct msghdr m={0};
    m.msg_iov=&v; m.msg_iovlen=1;
    m.msg_control=control.data; m.msg_controllen=sizeof(control.data);
    if (recvmsg(peer,&m,MSG_CMSG_CLOEXEC)!=1 || b!='M' || (m.msg_flags & (MSG_CTRUNC|MSG_TRUNC))) return 0;
    struct cmsghdr *h=CMSG_FIRSTHDR(&m);
    if(!h || h->cmsg_level!=SOL_SOCKET || h->cmsg_type!=SCM_RIGHTS ||
       h->cmsg_len!=CMSG_LEN(N*sizeof(int))) return 0;
    memcpy(fds,CMSG_DATA(h),N*sizeof(int));
    return 1;
}
static int readable(int fd,const char *dir,const char *name) {
    char path[PATH_MAX];
    int n=snprintf(path,sizeof(path),"%s/%s",dir,name);
    if(n<=0 || n>=(int)sizeof(path))return 0;
    int flags=fcntl(fd,F_GETFL);
    struct stat src, via;
    if(flags<0 || (flags&O_ACCMODE)!=O_RDONLY || fstat(fd,&src) || !S_ISREG(src.st_mode) || src.st_size<1)return 0;
    int f=open(path,O_RDONLY|O_CLOEXEC);
    if(f<0 || fstat(f,&via) || via.st_dev!=src.st_dev || via.st_ino!=src.st_ino || via.st_size!=src.st_size)return 0;
    unsigned char byte;
    if(pread(f,&byte,1,src.st_size-1)!=1)return 0;
    void *map=mmap(NULL,1,PROT_READ,MAP_PRIVATE,f,0);
    if(map==MAP_FAILED)return 0;
    volatile unsigned char probe=*(unsigned char*)map;
    (void)probe;
    munmap(map,1);
    close(f);
    return 1;
}
int main(int argc,char **argv) {
    // bridge, socket, model directory, five destination fds, original absolute executable + args
    if(argc<9 || strncmp(argv[1],"pgl-moss-",9)!=0 || argv[2][0]!='/' ||
       (argv[8][0]!='/' && strcmp(argv[8],"--check")))return reject("bad arguments");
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
    int fds[N], safe[N];
    if(!receive_files(peer,fds))return reject("invalid handles");
    // Stage outside the target range so even permuted low FD numbers work.
    int reply=fcntl(peer,F_DUPFD_CLOEXEC,high+1);
    close(peer);
    if(reply<0)return reject("reply descriptor");
    for(int i=0;i<N;i++){
        safe[i]=fcntl(fds[i],F_DUPFD_CLOEXEC,high+1);
        if(safe[i]<0)return reject("descriptor limit");
        close(fds[i]);
    }
    for(int i=0;i<N;i++){
        if(dup2(safe[i],target[i])<0 || !readable(target[i],argv[2],names[i]))return reject(names[i]);
        close(safe[i]);
    }
    if(send(reply,"Y",1,MSG_NOSIGNAL)!=1)return reject("no acknowledgement");
    close(reply);
    alarm(0);
    if(!strcmp(argv[8],"--check"))return 0;
    execv(argv[8],argv+8);
    return reject("cannot start backend");
}
