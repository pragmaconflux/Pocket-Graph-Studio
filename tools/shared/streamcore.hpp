#pragma once
#include <algorithm>
#if defined(__aarch64__) && defined(__ARM_NEON)
#include <arm_neon.h>
#endif
#include <vector>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstdint>
#include <cstring>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

namespace streamcore {
// One lazy worker per streamed graph. The calling thread owns all residency changes.
class Worker {
    std::mutex mu;
    std::condition_variable cv;
    std::function<void()> job;
    bool closing = false;
    std::thread thread;
    void loop() {
        std::unique_lock<std::mutex> lock(mu);
        for (;;) {
            cv.wait(lock, [&]{ return closing || bool(job); });
            if (closing) return;
            lock.unlock();
            job();
            lock.lock();
            job = nullptr;
            cv.notify_all();
        }
    }
public:
    void start(std::function<void()> task) {
        std::unique_lock<std::mutex> lock(mu);
        cv.wait(lock, [&]{ return !job; });
        if (!thread.joinable()) thread = std::thread([this]{ loop(); });
        job = std::move(task);
        cv.notify_all();
    }
    void wait() {
        std::unique_lock<std::mutex> lock(mu);
        cv.wait(lock, [&]{ return !job; });
    }
    ~Worker() {
        if (!thread.joinable()) return;
        wait();
        { std::lock_guard<std::mutex> lock(mu); closing = true; }
        cv.notify_all();
        thread.join();
    }
};

// One exact text result per StreamCore backend. The owner is weak so a reload
// cannot pin the old model or hit an entry through a recycled address.
template<class Owner, class Value>
class PromptCache {
    std::weak_ptr<Owner> owner;
    std::string text;
    int skip = 0;
    Value saved{};
    std::mutex lock;
public:
    bool lookup(const std::shared_ptr<Owner>& model, const std::string& prompt, int clip, Value& result) {
        std::lock_guard<std::mutex> guard(lock);
        if (!model || owner.lock() != model || clip != skip || prompt != text) return false;
        result = saved;
        return true;
    }
    void store(const std::shared_ptr<Owner>& model, const std::string& prompt, int clip, const Value& value) {
        std::lock_guard<std::mutex> guard(lock);
        owner.reset();
        saved = value;
        text = prompt;
        skip = clip;
        owner = model;
    }
};

// Skip speculative accounting without changing any mandatory capacity checks.
template<class Build>
inline auto prefetch_requests(int depth, bool last, Build build) -> decltype(build()) {
    if (depth == 0 || last) return {};
    return build();
}

inline int depth() {
    const char* value = std::getenv("PG_STREAM_DEPTH");
    return !value ? -1 : !std::strcmp(value, "2") ? 2 : !std::strcmp(value, "1") ? 1 : 0;
}

// Project the 24 video channels without reading the packed audio tail.
inline std::vector<uint8_t> project(const float* values, size_t cells,
                                    const float matrix[24][3], const float bias[3]) {
    std::vector<uint8_t> pixels(cells * 3);
    size_t i = 0;
#if defined(__aarch64__) && defined(__ARM_NEON)
    // Sixteen independent cells per batch. Preserve channel order and output truncation.
    for (; i + 16 <= cells; i += 16) {
        float32x4_t sums[3][4];
        for (int c = 0; c < 3; ++c)
            for (auto& lane : sums[c]) lane = vdupq_n_f32(bias[c]);
        for (int j = 0; j < 24; ++j) {
            const auto inputs = vld1q_f32_x4(values + i + j * cells);
            for (int c = 0; c < 3; ++c)
                for (int k = 0; k < 4; ++k)
                    sums[c][k] = vfmaq_n_f32(sums[c][k], inputs.val[k], matrix[j][c]);
        }
        auto channel = [](float32x4_t x) {
            const auto unit = vfmaq_n_f32(vdupq_n_f32(.5f), x, .5f);
            const auto clipped = vminnmq_f32(vdupq_n_f32(1.f), vmaxnmq_f32(vdupq_n_f32(0.f), unit));
            return vmovn_u32(vcvtq_u32_f32(vmulq_n_f32(clipped, 255.f)));
        };
        uint8x16x3_t out;
        for (int c = 0; c < 3; ++c) {
            const auto lo = vcombine_u16(channel(sums[c][0]), channel(sums[c][1]));
            const auto hi = vcombine_u16(channel(sums[c][2]), channel(sums[c][3]));
            out.val[c] = vcombine_u8(vmovn_u16(lo), vmovn_u16(hi));
        }
        vst3q_u8(pixels.data() + 3 * i, out);
    }
#endif
    for (; i < cells; ++i) {
        float rgb[3] = {bias[0], bias[1], bias[2]};
        for (int j = 0; j < 24; ++j) {
            const float sample = values[i + j * cells];
            for (int c = 0; c < 3; ++c) rgb[c] += sample * matrix[j][c];
        }
        for (int c = 0; c < 3; ++c)
            pixels[i * 3 + c] = uint8_t(255 * std::min(1.f, std::max(0.f, rgb[c] * .5f + .5f)));
    }
    return pixels;
}

// Retain only the small interpolated grids until the backend requests delivery.
inline void draft_grid(const uint8_t* grid, int w, int h, int ticks, uint8_t* scratch,
                       int frames, int index) {
    const int span = std::max(frames - 1, 1);
    const int pos = index * (ticks - 1);
    const int left = pos / span, right = std::min(ticks - 1, left + 1), mix = pos % span;
    const int size = w * h * 3;
    for (int i = 0; i < size; ++i)
        scratch[i] = uint8_t((grid[left * size + i] * (span - mix) + grid[right * size + i] * mix) / span);
}

inline void expand_grid(const uint8_t* grid, int w, int h, uint8_t* rgb, int width, int height) {
    for (int y = 0; y < height; ++y) {
        auto row = rgb + y * width * 3;
        if (y && (y - 1) * h / height == y * h / height) {
            std::memcpy(row, row - width * 3, width * 3);
            continue;
        }
        const auto source = grid + 3 * (y * h / height) * w;
        if (width == 16 * w) {
            // Each latent cell covers sixteen output pixels on the normal H3 grid.
            for (int cell = 0; cell < w; ++cell) {
                auto block = row + 48 * cell;
                for (int i = 0; i < 16; ++i)
                    std::memcpy(block + 3 * i, source + 3 * cell, 3);
            }
        } else {
            for (int x = 0; x < width; ++x)
                std::memcpy(row + 3 * x, source + 3 * (x * w / width), 3);
        }
    }
}

// The frame callback consumes the buffer synchronously. Never retain its pointer.
template<class Sink>
inline bool deliver_grid(const uint8_t* grid, int w, int h, int width, int height,
                         std::vector<uint8_t>& rgb, Sink sink) {
    if (!grid || w <= 0 || h <= 0 || w > width || h > height ||
        width > 2048 || height > 2048) return false;
    rgb.resize(size_t(width) * height * 3);
    expand_grid(grid, w, h, rgb.data(), width, height);
    return sink(rgb.data(), width, height);
}

// Only the app supplies private cache paths. Never allocate from a disk-provided length.
struct Layout {
    uint64_t magic = 0x5047534341563031ULL;
    uint64_t count = 0, seed = 0, width = 0, height = 0, frames = 0, audio = 0;
    uint64_t shape[5] = {};
    bool valid() const { return count > 0 && count <= (64u << 20) / sizeof(float); }
};
inline bool load(const char* path, const Layout& expected, float* out) {
    if (!path || !expected.valid()) return false;
    FILE* f = std::fopen(path, "rb");
    if (!f) return false;
    Layout actual{};
    bool ok = std::fread(&actual, sizeof(actual), 1, f) == 1 &&
        std::memcmp(&actual, &expected, sizeof(actual)) == 0 &&
        std::fread(out, sizeof(float), expected.count, f) == expected.count &&
        std::fgetc(f) == EOF && !std::ferror(f);
    std::fclose(f);
    return ok;
}
inline bool save(const char* path, const Layout& layout, const float* data) {
    if (!path || !layout.valid()) return false;
    const std::string tmp = std::string(path) + ".part";
    FILE* f = std::fopen(tmp.c_str(), "wb");
    if (!f) return false;
    bool ok = std::fwrite(&layout, sizeof(layout), 1, f) == 1 &&
        std::fwrite(data, sizeof(float), layout.count, f) == layout.count;
    if (std::fclose(f) == 0 && ok && std::rename(tmp.c_str(), path) == 0) return true;
    std::remove(tmp.c_str());
    return false;
}
}
