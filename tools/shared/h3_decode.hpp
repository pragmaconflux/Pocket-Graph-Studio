#pragma once
#include "core/tensor.hpp"
#include <algorithm>
#include <array>
#include <limits>
#include <utility>

namespace streamcore {
// One key per runner, paired with its existing table. Never retain prompt
// contents, activations or a second table. Publish a key only after success.
template<size_t N>
struct PositionKey {
    std::array<int64_t, N> dimensions{};
    template<class Table, class Build>
    void ensure(Table& table, const std::array<int64_t, N>& requested, Build build) {
        if (!table.empty() && dimensions == requested) return;
        table = build();
        dimensions = requested;
    }
};

// WH T C B layout, with x fastest. The first tensor belongs to the previous
// tile. The second is an owned slice and can be updated without a second copy.
inline bool blend_h3(const sd::Tensor<float>& previous, sd::Tensor<float>& current, int64_t extent) {
    const auto& a = previous.shape();
    const auto& b = current.shape();
    if (a.size()!=5 || b.size()!=5 || previous.empty() || current.empty() ||
        a[0]!=b[0] || a[1]!=b[1] || a[3]!=b[3] || a[4]!=b[4] || extent<0) return false;
    extent = std::min({extent, a[2], b[2]});
    const int64_t plane = b[0]*b[1];
    for (int64_t k=0; k<b[3]*b[4]; ++k) {
        for (int64_t t=0; t<extent; ++t) {
            const float wb = static_cast<float>(t)/extent;
            const float wa = 1.f-wb;
            const auto* left = previous.data() + ((k+1)*a[2]-extent+t)*plane;
            auto* right = current.data() + (k*b[2]+t)*plane;
            for (int64_t i=0; i<plane; ++i)
                right[i] = left[i]*wa + right[i]*wb;
        }
    }
    return true;
}

// Standard H3 tiles contain 28 decoded frames. Keep 3..19, ignore
// the next three, then park frames 23..27 at the next tile's start.
// This removes two sliced tensors per tile and the final concatenation.
// A nonstandard tile switches back to the original crop/blend callback
// without rerunning the neural decoder or discarding an earlier overlap.
template<class Plan, class Decode, class Crop>
sd::Tensor<float> decode_h3(const sd::Tensor<float>& input, const Plan& plan,
                            int64_t block, int64_t pad, int64_t tail, Decode decode, Crop crop) {
    using Tensor = sd::Tensor<float>;
    constexpr int64_t limit = std::numeric_limits<int64_t>::max();
    if (plan.tiles.empty() || pad < 0 || block <= pad || tail <= 0 ||
        tail > block-pad || block > limit-pad-tail) return {};
    const int64_t stride = block-pad;
    if (plan.tiles.size() > size_t((limit-tail)/stride)) return {};
    const int64_t frames = stride*int64_t(plan.tiles.size()) + tail;
    int64_t used = 0;
    Tensor result, overlap;
    bool standard = true;
    for (const auto& tile : plan.tiles) {
        auto raw = decode(sd::ops::slice(input, 2, tile.start, tile.end));
        if (raw.empty()) return {};
        const auto& shape = raw.shape();
        if (standard && (shape.size()!=5 || shape[2]!=block+pad+tail ||
                         raw.numel()/shape[2] > limit/frames ||
                         tile.last != (used == frames-stride-tail))) {
            if (used) {
                overlap = sd::ops::slice(result, 2, used, used+tail);
                result = sd::ops::slice(result, 2, 0, used);
            }
            standard = false;
        }
        if (!standard) {
            auto part = crop(raw, tile, overlap);
            if (part.empty()) return {};
            result = result.empty() ? std::move(part) : sd::ops::concat(result,part,2);
            continue;
        }

        auto full = shape;
        full[2] = frames;
        if (result.empty()) result = Tensor(full);
        if (result.shape()!=full) return {};
        const int64_t plane = shape[0]*shape[1];
        const int64_t blend = used ? tail : 0;
        for (int64_t k=0; k<shape[3]*shape[4]; ++k) {
            const auto* first = raw.data() + (k*shape[2]+pad)*plane;
            auto* dest = result.data() + (k*frames+used)*plane;
            for (int64_t t=0; t<blend; ++t) {
                const float wb = static_cast<float>(t)/tail;
                const float wa = 1.f-wb;
                for (int64_t i=t*plane; i<(t+1)*plane; ++i)
                    dest[i] = dest[i]*wa + first[i]*wb;
            }
            std::copy_n(first+blend*plane, (stride-blend)*plane, dest+blend*plane);
            std::copy_n(first+block*plane, tail*plane, dest+stride*plane);
        }
        used += stride;
    }
    return result;
}
}
