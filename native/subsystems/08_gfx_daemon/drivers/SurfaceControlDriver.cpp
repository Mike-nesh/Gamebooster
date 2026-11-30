#include "subsystems/08_gfx_daemon/drivers/SurfaceControlDriver.hpp"
#include "core/SafeStringOps.hpp"
#include "subsystems/08_gfx_daemon/domain/FramePacingMath.hpp"
#include <algorithm>
#include <array>
#include <cerrno>
#include <cmath>
#include <cstdint>
#include <dirent.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <initializer_list>
#include <string>
#include <string_view>
#include <sys/stat.h>
#include <unistd.h>
#include <utility>
#ifdef __ANDROID__
#include <sys/system_properties.h>
#endif

namespace gamebooster::native {
namespace {

std::optional<std::string> readNode(std::string_view path) {
    if (path.empty() || path.size() > 240 ||
        !path.starts_with("/sys/") ||
        path.find("..") != std::string_view::npos ||
        path.find("//") != std::string_view::npos) return std::nullopt;
    const int fd = ::open(std::string(path).c_str(),
                          O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
    if (fd < 0) return std::nullopt;
    struct stat info {};
    if (::fstat(fd, &info) != 0 || !S_ISREG(info.st_mode)) {
        ::close(fd);
        return std::nullopt;
    }
    std::array<char, 128> data{};
    const auto length = ::read(fd, data.data(), data.size());
    ::close(fd);
    if (length <= 0 || length == static_cast<ssize_t>(data.size()))
        return std::nullopt;
    return std::string(gb::core::SafeStringOps::trim(
        std::string_view(data.data(), static_cast<std::size_t>(length))));
}

bool gpuCandidate(std::string_view name) {
    if (name.empty() || name.size() > 120 ||
        name.find("..") != std::string_view::npos ||
        name.find('/') != std::string_view::npos) return false;
    std::string lowercase(name);
    std::transform(lowercase.begin(), lowercase.end(),
                   lowercase.begin(), [](unsigned char character) {
                       return static_cast<char>(
                           character >= 'A' && character <= 'Z'
                               ? character + 32 : character);
                   });
    return lowercase.find("gpu") != std::string::npos ||
           lowercase.find("kgsl") != std::string::npos ||
           lowercase.find("mali") != std::string::npos ||
           lowercase.find("3d") != std::string::npos ||
           lowercase.find("pvr") != std::string::npos;
}

std::uint32_t androidApi() {
#ifdef __ANDROID__
    std::array<char, PROP_VALUE_MAX> sdk{};
    if (__system_property_get("ro.build.version.sdk", sdk.data()) <= 0)
        return 0;
    std::uint64_t parsed{};
    if (!gb::core::SafeStringOps::parseUnsigned(sdk.data(), parsed) ||
        parsed > 1000) return 0;
    return static_cast<std::uint32_t>(parsed);
#else
    return 0;
#endif
}

using WindowRef = void (*)(void*);
using FrameRateSetter = int (*)(void*, float, std::int8_t);

}

SurfaceControlDriver::SurfaceControlDriver(
    gb::core::NodeSafetyValidator* validator) noexcept
    : validator_(validator) {}

SurfaceControlDriver::~SurfaceControlDriver() {
    releaseOwnedWindow();
}

bool SurfaceControlDriver::readUnsigned(
    std::string_view path, std::uint64_t& value) const {
    std::string result;
    if (validator_ != nullptr) {
        if (!validator_->readNodeString(path, result)) return false;
    } else {
        const auto text = readNode(path);
        if (!text) return false;
        result = *text;
    }
    return gb::core::SafeStringOps::parseUnsigned(result, value);
}

std::optional<GpuFrequencyReading> SurfaceControlDriver::inspectGpu(
    std::string_view base, std::string_view current,
    std::string_view minimum, std::string_view maximum) const {
    GpuFrequencyReading result;
    result.devicePath = std::string(base);
    result.currentAvailable = readUnsigned(
        gb::core::SafeStringOps::joinPath(base, current), result.currentHz);
    result.minimumAvailable = readUnsigned(
        gb::core::SafeStringOps::joinPath(base, minimum), result.minimumHz);
    result.maximumAvailable = readUnsigned(
        gb::core::SafeStringOps::joinPath(base, maximum), result.maximumHz);
    if (!result.currentAvailable && !result.minimumAvailable &&
        !result.maximumAvailable) return std::nullopt;
    if (result.minimumAvailable && result.maximumAvailable &&
        result.minimumHz > result.maximumHz) return std::nullopt;
    return result;
}

std::vector<GpuFrequencyReading>
SurfaceControlDriver::discoverGpuFrequencies() const {
    std::vector<GpuFrequencyReading> frequencies;
    for (const auto base : {
        std::string_view{"/sys/class/kgsl/kgsl-3d0/devfreq"},
        std::string_view{"/sys/class/kgsl/kgsl-3d0"},
        std::string_view{"/sys/kernel/gpu"}}) {
        auto reading = inspectGpu(base, "cur_freq",
                                  "min_freq", "max_freq");
        if (!reading && base == "/sys/class/kgsl/kgsl-3d0") {
            reading = inspectGpu(base, "gpuclk",
                                 "min_gpuclk", "max_gpuclk");
        }
        if (reading) frequencies.push_back(std::move(*reading));
    }

    DIR* directory = ::opendir("/sys/class/devfreq");
    if (directory == nullptr) return frequencies;
    std::size_t scanned = 0;
    while (auto* entry = ::readdir(directory)) {
        if (++scanned > 256) break;
        const std::string_view name(entry->d_name);
        if (!gpuCandidate(name)) continue;
        const std::string base = gb::core::SafeStringOps::joinPath(
            "/sys/class/devfreq", name);
        auto reading = inspectGpu(base, "cur_freq",
                                  "min_freq", "max_freq");
        if (!reading) continue;
        const bool duplicate = std::any_of(
            frequencies.begin(), frequencies.end(),
            [&](const GpuFrequencyReading& value) {
                return value.devicePath == base;
            });
        if (!duplicate) frequencies.push_back(std::move(*reading));
    }
    ::closedir(directory);
    return frequencies;
}

bool SurfaceControlDriver::registerOwnedWindow(void* nativeWindow) {
    if (nativeWindow == nullptr || androidApi() < 30 ||
        ::geteuid() == 0 || ::geteuid() == 2000) return false;
    std::lock_guard guard(mutex_);
    if (nativeWindow_ != nullptr) return false;
    void* library = ::dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    if (library == nullptr) return false;
    const auto acquire = reinterpret_cast<WindowRef>(
        ::dlsym(library, "ANativeWindow_acquire"));
    const auto release = reinterpret_cast<WindowRef>(
        ::dlsym(library, "ANativeWindow_release"));
    const auto setRate = reinterpret_cast<FrameRateSetter>(
        ::dlsym(library, "ANativeWindow_setFrameRate"));
    if (acquire == nullptr || release == nullptr || setRate == nullptr) {
        ::dlclose(library);
        return false;
    }
    acquire(nativeWindow);
    nativeWindow_ = nativeWindow;
    androidLibrary_ = library;
    return true;
}

bool SurfaceControlDriver::requestFrameRate(
    void* nativeSurface, float framesPerSecond) const {
    if (nativeSurface == nullptr ||
        !FramePacingMath::validRefreshRate(framesPerSecond))
        return false;
    std::lock_guard guard(mutex_);
    if (nativeWindow_ == nullptr || nativeSurface != nativeWindow_ ||
        androidLibrary_ == nullptr) return false;
    const auto setRate = reinterpret_cast<FrameRateSetter>(
        ::dlsym(androidLibrary_, "ANativeWindow_setFrameRate"));
    return setRate != nullptr && setRate(nativeWindow_, framesPerSecond, 0) == 0;
}

void SurfaceControlDriver::releaseOwnedWindow() noexcept {
    std::lock_guard guard(mutex_);
    if (nativeWindow_ != nullptr && androidLibrary_ != nullptr) {
        const auto release = reinterpret_cast<WindowRef>(
            ::dlsym(androidLibrary_, "ANativeWindow_release"));
        if (release != nullptr) release(nativeWindow_);
    }
    nativeWindow_ = nullptr;
    if (androidLibrary_ != nullptr) ::dlclose(androidLibrary_);
    androidLibrary_ = nullptr;
}

}
