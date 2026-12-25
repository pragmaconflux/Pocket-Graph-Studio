#pragma once
#include <cstring>

// Per-request only. Other workflows sharing this engine retain the normal scheduler.
namespace pg_fourstep {
inline bool matches(const char* path) {
    if (!path) return false;
    const char *slash = std::strrchr(path, '/');
    return std::strcmp(slash ? slash + 1 : path, "moss_sft_4step_rank_64_lora.safetensors") == 0;
}
template<class Sample>
inline bool configure(Sample& s, bool euler, bool has_schedule) {
    if (s.sample_steps != 4 || !euler || has_schedule) return false;
    static float levels[] = {1.0f, 0.91f, 0.717f, 0.024f, 0.0f};
    s.custom_sigmas = levels;
    s.custom_sigmas_count = 5;
    return true;
}
}
