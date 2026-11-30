#pragma once

#include "core/NodeSafetyValidator.hpp"
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace gamebooster::native {

struct KernelSchedulerSettings {
    std::string release;
    std::optional<std::int32_t> autogroupEnabled;
    std::optional<std::int32_t> childRunsFirst;
    std::optional<std::int32_t> modulesDisabled;
    bool moduleRegistryReadable{};
    bool moduleSysfsAvailable{};
};

struct KernelModuleReading {
    std::string name;
    std::optional<bool> listedAsLoaded;
    bool sysfsEntryExists{};
    bool builtInOrLoaded{};
};

class ModuleSyscallLoader final {
public:
    explicit ModuleSyscallLoader(
        gb::core::NodeSafetyValidator& validator) noexcept;

    [[nodiscard]] KernelSchedulerSettings inspectKernel() const;

    [[nodiscard]] std::optional<KernelModuleReading> inspectModule(
        std::string_view name) const;

    [[nodiscard]] std::vector<KernelModuleReading> inspectModules(
        const std::vector<std::string>& moduleNames) const;

    [[nodiscard]] bool setAutogroupEnabled(bool enabled) const;
    [[nodiscard]] bool setChildRunsFirst(bool enabled) const;

    [[nodiscard]] std::size_t restoreAllNodeBackups() noexcept;

    [[nodiscard]] static bool validModuleName(
        std::string_view name) noexcept;

private:
    [[nodiscard]] std::optional<std::int32_t> readFlag(
        std::string_view path) const;

    [[nodiscard]] bool writeFlag(
        std::string_view path, bool enabled) const;

    gb::core::NodeSafetyValidator& validator_;
};

}
