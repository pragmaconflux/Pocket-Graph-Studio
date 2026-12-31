#pragma once
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <functional>
#include <string>
#include <string_view>
#include <vector>

// Short, stock MOSS positive and negative conditions can outlive the backend
// process for adjacent seeds. Studio chooses an unguessable name only after
// comparing the full plans in memory. Never write prompt text or weights.
namespace streamcore::moss_queue {
constexpr size_t limit = 2 * 1024 * 1024; // per slot
struct Header {
    uint64_t magic, key, rank, dim, tokens, checksum;
};
inline bool valid(const Header& h, size_t cap) {
    return h.magic == 0x50474d4f535301 && h.rank >= 2 && h.rank <= 4 &&
           h.dim == 4096 && h.tokens && h.tokens <= limit / (4096 * sizeof(float)) &&
           h.tokens * h.dim * sizeof(float) <= cap;
}
inline uint64_t fingerprint(const float* data, size_t n) {
    return std::hash<std::string_view>{}({reinterpret_cast<const char*>(data), n * sizeof(float)});
}
inline std::string slot(const std::string& plan) {
    if (plan.empty()) return {};
    auto f = std::fopen(plan.c_str(), "rb");
    if (!f) return {};
    char line[128] = {}, name[33] = {};
    while (std::fgets(line, sizeof(line), f)) {
        if (std::sscanf(line, "queue-text %32[0-9a-f]", name) == 1) break;
    }
    std::fclose(f);
    if (std::string_view(name).size() != 32) return {};
    return plan + ".moss-" + name;
}
inline bool save(const std::string& path, uint64_t key, const std::vector<int64_t>& shape,
                 const float* data, size_t bytes, size_t cap) {
    if (path.empty() || shape.size() < 2 || !data) return false;
    Header h{0x50474d4f535301, key, shape.size(), static_cast<uint64_t>(shape[0]),
             static_cast<uint64_t>(shape[1]), 0};
    if (!valid(h, cap) || h.dim * h.tokens * sizeof(float) != bytes) return false;
    for (size_t i = 2; i < shape.size(); ++i) if (shape[i] != 1) return false;
    h.checksum = fingerprint(data, h.dim * h.tokens) ^ h.rank;
    const auto tmp = path + ".tmp";
    auto f = std::fopen(tmp.c_str(), "wb");
    if (!f) return false;
    bool ok = std::fwrite(&h, sizeof(h), 1, f) == 1 && std::fwrite(data, bytes, 1, f) == 1;
    if (std::fclose(f) == 0 && ok && std::rename(tmp.c_str(), path.c_str()) == 0) return true;
    std::remove(tmp.c_str());
    return false;
}
template<class Allocate>
inline bool load(const std::string& path, uint64_t key, size_t cap, Allocate allocate) {
    if (path.empty()) return false;
    auto f = std::fopen(path.c_str(), "rb");
    if (!f) return false;
    Header h{};
    bool ok = std::fread(&h, sizeof(h), 1, f) == 1 && valid(h, cap) && h.key == key;
    if (ok) {
        std::vector<int64_t> shape(h.rank, 1);
        shape[0] = h.dim;
        shape[1] = h.tokens;
        auto data = allocate(shape);
        size_t n = h.dim * h.tokens;
        ok = data && std::fread(data, sizeof(float), n, f) == n && std::fgetc(f) == EOF &&
             !std::ferror(f) && (fingerprint(data, n) ^ h.rank) == h.checksum;
        for (size_t i = 0; ok && i < n; ++i) ok = std::isfinite(data[i]);
    }
    std::fclose(f);
    return ok;
}
} // namespace streamcore::moss_queue
