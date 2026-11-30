#include "subsystems/09_net_daemon/drivers/EbpfTcLoader.hpp"
#include "core/SafeStringOps.hpp"
#include <array>
#include <cerrno>
#include <cstdint>
#include <fcntl.h>
#include <net/if.h>
#include <string>
#include <string_view>
#include <sys/stat.h>
#include <unistd.h>

namespace gamebooster::native {
namespace {

constexpr std::uint16_t kElfMachineBpf = 247;

std::optional<std::string> readText(
    std::string_view path) {
    const int fd = ::open(std::string(path).c_str(),
                          O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
    if (fd < 0) return std::nullopt;
    struct stat info {};
    if (::fstat(fd, &info) != 0 || !S_ISREG(info.st_mode)) {
        ::close(fd);
        return std::nullopt;
    }
    std::array<char, 256> buffer{};
    const auto count = ::read(fd, buffer.data(), buffer.size());
    ::close(fd);
    if (count <= 0 || count >= static_cast<ssize_t>(buffer.size()))
        return std::nullopt;
    return std::string(gb::core::SafeStringOps::trim(
        std::string_view(buffer.data(), static_cast<std::size_t>(count))));
}

bool bpfMounted() {
    struct stat info {};
    return ::stat("/sys/fs/bpf", &info) == 0 && S_ISDIR(info.st_mode);
}

}

bool EbpfTcLoader::validInterface(
    std::string_view name) noexcept {
    if (name.empty() || name.size() >= IFNAMSIZ ||
        name == "." || name == "..") return false;
    for (const unsigned char character : name) {
        if (!((character >= 'a' && character <= 'z') ||
              (character >= 'A' && character <= 'Z') ||
              (character >= '0' && character <= '9') ||
              character == '_' || character == '-' ||
              character == '.' || character == ':')) return false;
    }
    return true;
}

std::optional<TcInterfaceInfo> EbpfTcLoader::inspectInterface(
    std::string_view networkInterface) const {
    if (!validInterface(networkInterface)) return std::nullopt;
    const std::string name(networkInterface);
    const auto index = ::if_nametoindex(name.c_str());
    if (index == 0) return std::nullopt;
    TcInterfaceInfo result;
    result.name = name;
    result.interfaceIndex = index;
    result.bpfFilesystemAvailable = bpfMounted();

    const auto root = "/sys/class/net/" + name + "/";
    const auto mtu = readText(root + "mtu");
    if (mtu) {
        std::uint64_t value{};
        if (gb::core::SafeStringOps::parseUnsigned(*mtu, value) &&
            value >= 68 && value <= 65535)
            result.mtu = static_cast<std::uint32_t>(value);
    }
    const auto state = readText(root + "operstate");
    result.operational = state && (*state == "up" || *state == "unknown");
    return result;
}

std::optional<BpfObjectInfo> EbpfTcLoader::inspectObject(
    std::string_view objectFile) const {
    constexpr std::string_view prefix{
        "/data/local/tmp/gamebooster/bpf/"};
    if (!objectFile.starts_with(prefix) ||
        objectFile.size() > 220 ||
        objectFile.find("..") != std::string_view::npos ||
        objectFile.find("//") != std::string_view::npos ||
        !objectFile.ends_with(".o")) return std::nullopt;
    const int fd = ::open(std::string(objectFile).c_str(),
                          O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return std::nullopt;
    struct stat info {};
    if (::fstat(fd, &info) != 0 || !S_ISREG(info.st_mode) ||
        info.st_size < 64 || info.st_size > 1048576) {
        ::close(fd);
        return std::nullopt;
    }
    std::array<unsigned char, 64> magic{};
    const auto count = ::read(fd, magic.data(), magic.size());
    ::close(fd);
    if (count != static_cast<ssize_t>(magic.size()))
        return std::nullopt;
    BpfObjectInfo result;
    result.path = std::string(objectFile);
    result.sizeBytes = static_cast<std::uint64_t>(info.st_size);
    result.regularRootOwned = info.st_uid == 0 &&
        (info.st_mode & 0022) == 0;
    result.elfObject = magic[0] == 0x7F &&
        magic[1] == 'E' && magic[2] == 'L' &&
        magic[3] == 'F' && magic[4] == 2 &&
        magic[5] == 1;
    result.machine = static_cast<std::uint16_t>(
        static_cast<std::uint16_t>(magic[18]) |
        static_cast<std::uint16_t>(magic[19]) << 8);
    return result;
}

bool EbpfTcLoader::attach(
    std::string_view networkInterface,
    std::string_view objectFile) const {
    const auto network = inspectInterface(networkInterface);
    const auto object = inspectObject(objectFile);
    if (!network || !object || !network->bpfFilesystemAvailable ||
        !object->regularRootOwned || !object->elfObject ||
        object->machine != kElfMachineBpf) return false;
    return false;
}

bool EbpfTcLoader::detach(
    std::string_view networkInterface) const {
    if (!inspectInterface(networkInterface)) return false;
    return false;
}

}
