#include "shared/streamcore.hpp"
#include <cassert>
#ifdef NDEBUG
#error "StreamCore correctness checks require assertions"
#endif
#include <cstddef>
#include <iostream>
#include <fstream>
#include <filesystem>

#include <chrono>
#include <random>

inline std::vector<uint8_t> reference_project(const float* values, size_t cells,
                                    const float matrix[24][3], const float bias[3]) {
    std::vector<uint8_t> pixels(cells * 3);
    for (size_t i = 0; i < cells; ++i) {
        for (int c = 0; c < 3; ++c) {
            float value = bias[c];
            for (int j = 0; j < 24; ++j) value += values[i + j * cells] * matrix[j][c];
            pixels[i * 3 + c] = uint8_t(255 * std::min(1.f, std::max(0.f, value * .5f + .5f)));
        }
    }
    return pixels;
}

static void reference_frame(const uint8_t* grid, int w, int h, int ticks, uint8_t* rgb,
                        int width, int height, int frames, int index, std::vector<uint8_t>& scratch) {
    const int span = std::max(frames - 1, 1);
    const int pos = index * (ticks - 1);
    const int left = pos / span, right = std::min(ticks - 1, left + 1), mix = pos % span;
    const int size = w * h * 3;
    scratch.resize(size);
    for (int i = 0; i < size; ++i)
        scratch[i] = uint8_t((grid[left * size + i] * (span - mix) + grid[right * size + i] * mix) / span);
    for (int y = 0; y < height; ++y) {
        auto row = rgb + y * width * 3;
        if (y && (y - 1) * h / height == y * h / height) {
            std::memcpy(row, row - width * 3, width * 3);
            continue;
        }
        for (int x = 0; x < width; ++x)
            std::memcpy(row + 3 * x, scratch.data() + 3 * ((y * h / height) * w + x * w / width), 3);
    }
}

static void check_frames(int w, int h, int ticks, int width, int height, int frames) {
    std::vector<uint8_t> grid(w*h*ticks*3), scratch, baseline;
    std::mt19937 rng(81);
    for (auto& x : grid) x = uint8_t(rng());
    std::vector<uint8_t> a(width*height*3), b(a.size());
    std::vector<long long> original, current;
    auto measure = [&](auto fn, int index, auto& pixels, auto& tmp, auto& times) {
        auto start = std::chrono::steady_clock::now();
        fn(grid.data(), w, h, ticks, pixels.data(), width, height, frames, index, tmp);
        auto elapsed = std::chrono::steady_clock::now() - start;
        times.push_back(std::chrono::duration_cast<std::chrono::nanoseconds>(elapsed).count());
    };
    auto compact = [](const uint8_t* grid, int w, int h, int ticks, uint8_t* rgb,
                       int width, int height, int frames, int index, std::vector<uint8_t>& tmp) {
        tmp.resize(w*h*3);
        streamcore::draft_grid(grid,w,h,ticks,tmp.data(),frames,index);
        streamcore::expand_grid(tmp.data(),w,h,rgb,width,height);
    };
    std::vector<uint8_t> delivery;
    const uint8_t* first = nullptr;
    for (int i = 0; i < std::max(31, frames); ++i) {
        if (i%2) measure(reference_frame, i%frames, a, baseline, original);
        measure(compact, i%frames, b, scratch, current);
        if (!(i%2)) measure(reference_frame, i%frames, a, baseline, original);
        assert(a == b);
        auto sink = [&](const uint8_t* rgb, int sw, int sh) {
            assert(sw == width && sh == height && std::equal(a.begin(), a.end(), rgb));
            if (!first) first = rgb;
            assert(first == rgb);
            return true;
        };
        assert(streamcore::deliver_grid(scratch.data(),w,h,width,height,delivery,sink));
        assert(!streamcore::deliver_grid(scratch.data(),w,h,2049,height,delivery,sink));
        assert(!streamcore::deliver_grid(scratch.data(),w,h,width,height,delivery,
            [](auto, int, int) { return false; }));
    }
    std::cout << "RGB payload bytes before " << a.size()*frames << " compact "
              << scratch.size()*frames + delivery.size() << std::endl;
    std::sort(original.begin(),original.end());
    std::sort(current.begin(),current.end());
    const auto mid = original.size()/2;
    std::cout << width << "x" << height << " frame median ns original " << original[mid]
              << " current " << current[mid] << std::endl;
}

static void check_projection() {
    std::mt19937 rng(426);
    auto sample = [&] { return (int(rng() % 20001) - 10000) * .0001f; };
    float weights[24][3], bias[3] = {-.12f, .35f, .1f};
    for (auto& row : weights) for (float& v : row) v = sample() * .3f;
    for (size_t cells : {1, 7, 8, 9, 15, 16, 17, 24*24*7, 72*40*12, 24*24*72}) {
        std::vector<float> input(cells * 24 + 127);
        for (float& v : input) v = sample();
        auto expected = reference_project(input.data(), cells, weights, bias);
        assert(streamcore::project(input.data(), cells, weights, bias) == expected);
        if (cells < 4000) continue;
        std::vector<long long> before, after;
        auto measure = [&](auto fn, std::vector<long long>& times) {
            auto start = std::chrono::steady_clock::now();
            auto result = fn(input.data(), cells, weights, bias);
            auto elapsed = std::chrono::steady_clock::now() - start;
            assert(expected == result);
            times.push_back(std::chrono::duration_cast<std::chrono::nanoseconds>(elapsed).count());
        };
        for (int run = 0; run < 31; ++run) {
            if (run % 2) measure(reference_project, before);
            measure(streamcore::project, after);
            if (!(run % 2)) measure(reference_project, before);
        }
        std::sort(before.begin(), before.end());
        std::sort(after.begin(), after.end());
        std::cout << cells << " cells, median ns original " << before[15]
                  << " current " << after[15] << std::endl;
    }
}

int main(int argc, char** argv) {
    streamcore::PromptCache<int, std::vector<int>> prompts;
    auto model = std::make_shared<int>(1);
    std::vector<int> result;
    assert(!prompts.lookup(model, "speech", 1, result));
    prompts.store(model, "speech", 1, {1, 2});
    assert(!prompts.lookup(model, "changed", 1, result));
    assert(!prompts.lookup(model, "speech", 2, result));
    assert(!prompts.lookup(std::make_shared<int>(1), "speech", 1, result));
    assert(prompts.lookup(model, "speech", 1, result));
    result[0] = 7;
    assert(prompts.lookup(model, "speech", 1, result) && result[0] == 1);
    std::weak_ptr<int> prior = model;
    model.reset();
    assert(prior.expired());
    assert(!prompts.lookup(model, "speech", 1, result));
    check_projection();
    check_frames(1,1,1,16,16,1);
    check_frames(9,5,7,143,77,22);
    check_frames(24,24,7,384,384,22);
    check_frames(72,40,12,1152,640,39);
    check_frames(24,24,36,384,384,124);
    using namespace streamcore;
    if (argc == 2 && std::string(argv[1]) == "--projection") {
        std::cout << "Projection and expansion matched byte for byte" << std::endl;
        return 0;
    }
    assert(argc == 2 && !std::filesystem::exists(argv[1]));
    for (int mode : {-1, 0, 1, 2}) {
        int plans = 0;
        for (int graph = 0; graph < 100; ++graph) {
            for (int part = 0; part < 40; ++part) {
                const auto request = prefetch_requests(mode, part == 39, [&] {
                    ++plans;
                    return std::vector<int>{graph, part};
                });
                if (mode == 0 || part == 39) assert(request.empty());
                else assert((request == std::vector<int>{graph, part}));
            }
        }
        assert(plans == (mode == 0 ? 0 : 3900));
        std::cout << "Depth " << mode << " built " << plans << " of 4000 speculative plans\n";
    }
    Worker worker;
    int count = 0;
    std::thread::id id;
    for (int i = 0; i < 4000; ++i) {
        worker.start([&] {
            if (!count) id = std::this_thread::get_id();
            assert(id == std::this_thread::get_id());
            ++count;
        });
        worker.wait();
        assert(count == i+1);
    }
    assert(id != std::this_thread::get_id());
    static_assert(sizeof(Layout) == 96 && sizeof(float) == 4, "Update StreamLatents header");
    static_assert(offsetof(Layout, magic) == 0 && offsetof(Layout, count) == 8 &&
                  offsetof(Layout, shape) == 56, "StreamLatents layout changed");
    Layout layout;
    assert(layout.magic == 0x5047534341563031ULL);
    layout.count = 50;
    layout.seed = 42;
    layout.shape[0] = 1;
    layout.shape[1] = 1;
    layout.shape[2] = 2;
    layout.shape[3] = 25;
    float input[50] = {}, restored[50] = {};
    input[0] = -1; input[1] = 1; input[48] = 504; input[49] = -201;
    assert(save(argv[1], layout, input));
    assert(load(argv[1], layout, restored));
    assert(std::memcmp(input, restored, sizeof(input)) == 0);
    Layout other = layout;
    other.seed = 123;
    assert(!load(argv[1], other, restored));
    other = layout;
    other.shape[1] = 20;
    assert(!load(argv[1], other, restored));
    other.count = 1ULL << 38;
    assert(!save(argv[1], other, input));
    std::ofstream(argv[1], std::ios::app | std::ios::binary).put('x');
    assert(!load(argv[1], layout, restored));
    std::filesystem::resize_file(argv[1], sizeof(Layout) + sizeof(float));
    assert(!load(argv[1], layout, restored));
    std::filesystem::remove(argv[1]);
    float matrix[24][3] = {}, bias[3] = {0, 0, 2};
    matrix[0][0] = 1;
    auto pixels = project(input, 2, matrix, bias);
    assert((pixels == std::vector<uint8_t>{0,127,255,255,127,255}));
    std::vector<uint8_t> scratch, frame(12);
    for (int i = 0; i < 3; ++i) {
        scratch.resize(3);
        draft_grid(pixels.data(),1,1,2,scratch.data(),3,i);
        expand_grid(scratch.data(),1,1,frame.data(),2,2);
        for (int j = 0; j < 12; j += 3) {
            assert(frame[j] == 255*i/2 && frame[j+1] == 127 && frame[j+2] == 255);
        }
    }
    std::cout << "Worker reuse, latent round trip, invalid cache rejection and projection passed\n";
}
