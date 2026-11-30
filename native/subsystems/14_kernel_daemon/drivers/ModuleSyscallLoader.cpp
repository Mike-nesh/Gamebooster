#include "subsystems/14_kernel_daemon/drivers/ModuleSyscallLoader.hpp"
#include "core/SafeStringOps.hpp"
#include <algorithm>
#include <array>
#include <cerrno>
#include <cstdint>
#include <fcntl.h>
#include <string>
#include <string_view>
#include <sys/stat.h>
#include <sys/utsname.h>
#include <unistd.h>
#include <utility>

namespace gamebooster::native {
namespace {

constexpr std::string_view kAutogroup{
    "/proc/sys/kernel/sched_autogroup_enabled"};
constexpr std::string_view kChildRunsFirst{
    "/proc/sys/kernel/sched_child_runs_first"};
constexpr std::string_view kModulesDisabled{
    "/proc/sys/kernel/modules_disabled"};

bool moduleSysfsEntry(std::string_view name) {
    const std::string path = "/sys/module/" + std::string(name);
    struct stat info {};
    return ::lstat(path.c_str(), &info) == 0 &&
           S_ISDIR(info.st_mode);
}

bool moduleInProcList(std::string_view name,
                      std::string_view contents) {
    for (const auto line :
         gb::core::SafeStringOps::split(contents, '\n')) {
        const auto separator = line.find(' ');
        const auto listed = line.substr(0, separator);
        if (listed == name) return true;
    }
    return false;
}

bool moduleRegistryAvailable() {
    const int fd = ::open(
        "/proc/modules", O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return false;
    struct stat info {};
    const bool readable = ::fstat(fd, &info) == 0 &&
                          S_ISREG(info.st_mode);
    ::close(fd);
    return readable;
}

bool moduleSysfsAvailable() {
    struct stat info {};
    return ::lstat("/sys/module", &info) == 0 &&
           S_ISDIR(info.st_mode);
}

}

ModuleSyscallLoader::ModuleSyscallLoader(
    gb::core::NodeSafetyValidator& validator) noexcept
    : validator_(validator) {}

bool ModuleSyscallLoader::validModuleName(
    std::string_view name) noexcept {
    if (name.empty() || name.size() > 64) return false;
    return std::all_of(name.begin(), name.end(),
        [](unsigned char character) {
            return (character >= 'a' && character <= 'z') ||
                   (character >= 'A' && character <= 'Z') ||
                   (character >= '0' && character <= '9') ||
                   character == '_' || character == '-';
        });
}

std::optional<std::int32_t> ModuleSyscallLoader::readFlag(
    std::string_view path) const {
    std::int64_t value{};
    if (!validator_.readNodeInt64(path, value) ||
        (value != 0 && value != 1)) return std::nullopt;
    return static_cast<std::int32_t>(value);
}

KernelSchedulerSettings ModuleSyscallLoader::inspectKernel() const {
    KernelSchedulerSettings state;
    struct utsname kernel {};
    if (::uname(&kernel) == 0)
        state.release = kernel.release;
    state.autogroupEnabled = readFlag(kAutogroup);
    state.childRunsFirst = readFlag(kChildRunsFirst);
    state.modulesDisabled = readFlag(kModulesDisabled);
    state.moduleRegistryReadable = moduleRegistryAvailable();
    state.moduleSysfsAvailable = moduleSysfsAvailable();
    return state;
}

std::optional<KernelModuleReading>
ModuleSyscallLoader::inspectModule(std::string_view name) const {
    if (!validModuleName(name)) return std::nullopt;
    KernelModuleReading state;
    state.name = std::string(name);
    state.sysfsEntryExists = moduleSysfsEntry(name);
    std::string procList;
    if (validator_.readNodeString("/proc/modules", procList))
        state.listedAsLoaded = moduleInProcList(name, procList);
    state.builtInOrLoaded = state.sysfsEntryExists ||
        state.listedAsLoaded.value_or(false);
    return state;
}

std::vector<KernelModuleReading>
ModuleSyscallLoader::inspectModules(
    const std::vector<std::string>& moduleNames) const {
    std::vector<KernelModuleReading> results;
    results.reserve(std::min<std::size_t>(moduleNames.size(), 128));
    for (const auto& name : moduleNames) {
        if (results.size() >= 128) break;
        auto state = inspectModule(name);
        if (state) results.push_back(std::move(*state));
    }
    return results;
}

bool ModuleSyscallLoader::writeFlag(
    std::string_view path, bool enabled) const {
    if (path != kAutogroup && path != kChildRunsFirst)
        return false;
    const auto previous = readFlag(path);
    if (!previous) return false;
    const std::int64_t desired = enabled ? 1 : 0;
    if (*previous == desired) return true;
    return validator_.writeNodeInt64WithBackup(path, desired);
}

bool ModuleSyscallLoader::setAutogroupEnabled(
    bool enabled) const {
    return writeFlag(kAutogroup, enabled);
}

bool ModuleSyscallLoader::setChildRunsFirst(
    bool enabled) const {
    return writeFlag(kChildRunsFirst, enabled);
}

std::size_t ModuleSyscallLoader::restoreAllNodeBackups() noexcept {
    return validator_.restoreAllBackups();
}

}
