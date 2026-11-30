#pragma once
#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace gb::core {

class SafeStringOps final {
public:
    SafeStringOps() = delete;
    [[nodiscard]] static std::string_view trim(std::string_view value) noexcept;
    [[nodiscard]] static bool startsWith(std::string_view value,
                                         std::string_view prefix) noexcept;
    [[nodiscard]] static std::vector<std::string_view> split(std::string_view value,
                                                              char delimiter);
    [[nodiscard]] static bool parseUnsigned(std::string_view value,
                                            std::uint64_t& result,
                                            int base = 10) noexcept;
    [[nodiscard]] static bool parseSigned(std::string_view value,
                                          std::int64_t& result,
                                          int base = 10) noexcept;
    [[nodiscard]] static std::string joinPath(std::string_view base,
                                              std::string_view child);
};

}
