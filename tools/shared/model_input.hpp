#pragma once
#include <algorithm>
#include <array>
#include <cerrno>
#include <fstream>
#include <limits>
#include <string>
#ifndef PG_STREAM_HOST_TEST
#include <sys/stat.h>
#include <unistd.h>
#endif

extern "C" int pg_verified_model_fd(const char* path);

// libc++ filebuf can open its own path outside the engine's fopen adapter.
// Keep a separate seekable cursor for each parser on the granted descriptor.
namespace pg {
class GrantBuffer final : public std::streambuf {
    int fd_ = -1;
    std::streamoff next_ = 0, length_ = 0;
    std::array<char, 16384> data_;
public:
    bool bind(int fd) {
        struct stat st;
        if (fstat(fd,&st) || st.st_size<1) return false;
        fd_=fd;
        length_=st.st_size;
        setg(data_.data(), data_.data(), data_.data());
        return true;
    }
protected:
    int_type underflow() override {
        if (gptr()<egptr()) return traits_type::to_int_type(*gptr());
        if (next_>=length_) return traits_type::eof();
        const auto want=std::min<std::streamoff>(length_-next_, data_.size());
        for (;;) {
            const auto n=pread(fd_,data_.data(),static_cast<size_t>(want),next_);
            if (n<0 && errno==EINTR) continue;
            if (n<=0) return traits_type::eof();
            next_+=n;
            setg(data_.data(),data_.data(),data_.data()+n);
            return traits_type::to_int_type(*gptr());
        }
    }
    pos_type seekoff(off_type delta,std::ios::seekdir dir,std::ios::openmode) override {
        const off_type base=dir==std::ios::cur ? next_-(egptr()-gptr()) :
                            dir==std::ios::end ? length_ : 0;
        if (delta < -base || delta > length_-base) return pos_type(-1);
        if (delta==0 && dir==std::ios::cur) return pos_type(base);
        next_=base+delta;
        setg(data_.data(),data_.data(),data_.data());
        return pos_type(next_);
    }
    pos_type seekpos(pos_type pos,std::ios::openmode mode) override {
        return seekoff(off_type(pos),std::ios::beg,mode);
    }
};

class Input final : public std::istream {
    std::filebuf local_;
    GrantBuffer granted_;
public:
    Input(const std::string& path, std::ios::openmode mode) : std::istream(nullptr) {
        int fd=pg_verified_model_fd(path.c_str());
        if (fd>=0) {
            if (granted_.bind(fd)) rdbuf(&granted_);
        } else if (local_.open(path,mode|std::ios::in)) {
            rdbuf(&local_);
        }
    }
    bool is_open() const {return rdbuf()!=nullptr;}
    void close() {
        if (local_.is_open()) local_.close();
        rdbuf(nullptr);
    }
};
}
