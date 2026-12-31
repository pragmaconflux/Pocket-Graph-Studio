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

// H3 produces 17 frames per tile and five extra on the last tile. The
// decoder callback still owns the original overlap blend and padding.
// Only the join changes: copy each channel/batch plane to its final offset.
template<class Plan, class Decode>
sd::Tensor<float> join_h3(const sd::Tensor<float>& input, const Plan& plan,
                          int64_t stride, int64_t tail, Decode decode) {
    using Tensor = sd::Tensor<float>;
    if (plan.tiles.empty() || stride <= 0 || tail < 0 ||
        plan.tiles.size() > size_t((std::numeric_limits<int64_t>::max() - tail) / stride)) return {};
    const auto frames = stride * int64_t(plan.tiles.size()) + tail;
    Tensor result;
    int64_t used = 0;
    bool fast = plan.tiles.size() > 1;
    for (const auto& tile : plan.tiles) {
        auto part = decode(sd::ops::slice(input, 2, tile.start, tile.end), tile);
        if (part.empty()) return {};
        const auto& shape = part.shape();
        if (fast && (shape.size() != 5 || shape[2] != stride + (tile.last ? tail : 0) ||
                     shape[2] > frames - used ||
                     part.numel()/shape[2] > std::numeric_limits<int64_t>::max()/frames)) {
            // An unusual frame layout keeps the upstream concatenation semantics.
            if (used) result = sd::ops::slice(result, 2, 0, used);
            fast = false;
        }
        if (!fast) {
            result = result.empty() ? std::move(part) : sd::ops::concat(result, part, 2);
            continue;
        }
        auto full = shape;
        full[2] = frames;
        if (result.empty()) result = Tensor(full);
        if (result.shape() != full) return {};
        const auto plane = shape[0] * shape[1];
        const auto count = plane * shape[2];
        for (int64_t k=0; k<shape[3]*shape[4]; ++k)
            std::copy_n(part.data() + k*count, count, result.data() + (k*frames + used)*plane);
        used += shape[2];
    }
    if (fast && used != frames) return {};
    return result;
}
}
