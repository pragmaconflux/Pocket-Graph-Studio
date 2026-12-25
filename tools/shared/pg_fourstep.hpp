#pragma once
#include <cstring>
#include <vector>

// Per-request only. Other workflows sharing this engine retain the normal scheduler.
namespace pg_fourstep {
inline bool matches(const char* path) {
    if (!path) return false;
    const char *slash = std::strrchr(path, '/');
    return std::strcmp(slash ? slash + 1 : path, "moss_sft_4step_rank_64_lora.safetensors") == 0;
}
inline constexpr float kLevels[] = {1.0f, 0.91f, 0.717f, 0.024f, 0.0f};

inline bool active(const float* sigmas, size_t count) {
    if (!sigmas || count != 5) return false;
    for (size_t i = 0; i < 5; ++i) if (sigmas[i] != kLevels[i]) return false;
    return true;
}

// Counting whole steps gives denoise only four strengths here: 0.25 to 0.49 all
// start at 71.7% noise. Start on the model's shift-5 curve instead, the meaning
// denoise has with the normal scheduler, then finish on the trained levels.
inline std::vector<float> partial(float denoise) {
    if (!(denoise < 1.0f)) return {kLevels, kLevels + 5};
    const float d     = denoise > 0.01f ? denoise : 0.01f;
    const float start = 5.0f * d / (1.0f + 4.0f * d);
    std::vector<float> out{start};
    // Skip a level that sits so close to the start that the step would be wasted.
    if (start >= 0.97f) out.push_back(kLevels[1]);
    if (start >= 0.817f) out.push_back(kLevels[2]);
    if (start >= 0.124f) out.push_back(kLevels[3]);
    out.push_back(0.0f);
    return out;
}

template<class Sample>
inline bool configure(Sample& s, bool euler, bool has_schedule) {
    if (s.sample_steps != 4 || !euler || has_schedule) return false;
    static float levels[] = {kLevels[0], kLevels[1], kLevels[2], kLevels[3], kLevels[4]};
    s.custom_sigmas = levels;
    s.custom_sigmas_count = 5;
    return true;
}
}
