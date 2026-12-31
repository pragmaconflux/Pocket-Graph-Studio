#pragma once
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <vector>

namespace streamcore {
// One exact prompt snapshot per runner. Even an in-place edit must miss.
// Never replace the key while the runner still owns the original output.
template<int64_t Channels, int64_t MaxTokens>
class ProjectionKey {
    static_assert(Channels > 0 && Channels <= 8192 && MaxTokens > 0 && MaxTokens <= 256);
    std::vector<float> embedding;
    std::vector<int64_t> shape;
    int64_t width = 0, height = 0;

public:
    bool accepts(const float* data, int64_t count, const std::vector<int64_t>& dims,
                 int64_t w, int64_t h) {
        // Fall back on longer prompts or batches. Check the shape before multiplication.
        if (!data || w < 1 || h < 1 || dims.size() < 2 || dims.size() > 4 ||
            dims[0] != Channels || dims[1] < 1 || dims[1] > MaxTokens ||
            count != Channels * dims[1]) return false;
        for (size_t i = 2; i < dims.size(); ++i)
            if (dims[i] != 1) return false;
        if (!embedding.empty())
            return w == width && h == height && dims == shape &&
                   std::memcmp(embedding.data(), data, embedding.size() * sizeof(float)) == 0;
        for (int64_t i = 0; i < count; ++i) if (!std::isfinite(data[i])) return false;
        width = w;
        height = h;
        shape = dims;
        embedding.assign(data, data + count);
        return true;
    }
};
// MOSS 4096 -> 3072 uses up to 2 MiB for the key and 1.5 MiB for the output.
// FastH3 5120 -> 5376 uses up to 5 MiB for the key and 5.25 MiB for the output.
using MossProjection = ProjectionKey<4096, 128>;
using H3Refiner = ProjectionKey<5120, 256>;

// Reuse only for the same runner and the same fixed adapter. The pinned
// runtime creates a new adapter after each change to the LoRA plan, even
// when it recycles the weights. Do not hold the adapter or its weights alive.
class MossPromptKeys {
    std::weak_ptr<const void> owner;
    bool bound = false;
    MossProjection positive, negative;

public:
    bool accepts(const std::shared_ptr<const void>& adapter, bool is_negative,
                 const float* data, int64_t count, const std::vector<int64_t>& dims,
                 int64_t w, int64_t h) {
        if (bound && (owner.owner_before(adapter) || adapter.owner_before(owner) ||
                      owner.lock().get() != adapter.get())) return false;
        auto& key = is_negative ? negative : positive;
        if (!key.accepts(data, count, dims, w, h)) return false;
        if (!bound) {
            owner = adapter;
            bound = true;
        }
        return true;
    }
};
} // namespace streamcore
