#pragma once

#include "core/NodeSafetyValidator.hpp"
#include <cstdint>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace gamebooster::native {

struct GpuFrequencyReading {
    std::string devicePath;
    std::uint64_t currentHz{};
    std::uint64_t minimumHz{};
    std::uint64_t maximumHz{};
    bool currentAvailable{};
    bool minimumAvailable{};
    bool maximumAvailable{};
};

class SurfaceControlDriver final {
public:
    explicit SurfaceControlDriver(
        gb::core::NodeSafetyValidator* validator = nullptr) noexcept;
    ~SurfaceControlDriver();
    SurfaceControlDriver(const SurfaceControlDriver&) = delete;
    SurfaceControlDriver& operator=(const SurfaceControlDriver&) = delete;

    [[nodiscard]] std::vector<GpuFrequencyReading> discoverGpuFrequencies() const;

    [[nodiscard]] bool registerOwnedWindow(void* nativeWindow);
    [[nodiscard]] bool requestFrameRate(
        void* nativeSurface, float framesPerSecond) const;
    void releaseOwnedWindow() noexcept;

private:
    [[nodiscard]] bool readUnsigned(
        std::string_view path, std::uint64_t& value) const;
    [[nodiscard]] std::optional<GpuFrequencyReading> inspectGpu(
        std::string_view base,
        std::string_view current,
        std::string_view minimum,
        std::string_view maximum) const;

    gb::core::NodeSafetyValidator* validator_{};
    mutable std::mutex mutex_;
    void* nativeWindow_{};
    void* androidLibrary_{};
};

}
