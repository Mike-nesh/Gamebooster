#include "../ipc/PacketFraming.hpp"
#include <cerrno>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/types.h>
#include <sys/un.h>
#include <unistd.h>
#include <vector>

namespace {
bool request(std::uint32_t uid, std::uint8_t operation, const char* expected) {
    const int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return false;
    timeval timeout{3, 0};
    ::setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
    ::setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout));
    const auto name = "gamebooster_master_v1_" + std::to_string(uid);
    sockaddr_un address{};
    address.sun_family = AF_UNIX;
    std::memcpy(address.sun_path + 1, name.data(), name.size());
    const auto length = static_cast<socklen_t>(
        offsetof(sockaddr_un, sun_path) + 1 + name.size()
    );
    if (::connect(fd, reinterpret_cast<sockaddr*>(&address), length) != 0) {
        ::close(fd);
        return false;
    }
    ucred server{};
    socklen_t size = sizeof(server);
    if (::getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &server, &size) != 0 ||
        (server.uid != 0 && server.uid != 2000)) {
        ::close(fd);
        return false;
    }
    const std::vector<std::uint8_t> input{'G', 'B', 1, operation};
    std::vector<std::uint8_t> output;
    const bool received = gb::ipc::writeFrame(fd, input) && gb::ipc::readFrame(fd, output);
    ::close(fd);
    if (!received || output.size() < 5 || output[0] != 'G' || output[1] != 'B' ||
        output[2] != 1 || output[3] != operation || output[4] != 0) return false;
    const std::string response(output.begin() + 5, output.end());
    return response.find(expected) != std::string::npos;
}
}

int main(int argc, char** argv) {
    if (argc != 2 || ::geteuid() != 0) return 2;
    errno = 0;
    char* end = nullptr;
    const unsigned long value = std::strtoul(argv[1], &end, 10);
    if (errno != 0 || end == argv[1] || *end != '\0' || value < 10000 || value > 999999) return 3;
    const auto uid = static_cast<std::uint32_t>(value);
    if (::setgid(static_cast<gid_t>(uid)) != 0 || ::setuid(static_cast<uid_t>(uid)) != 0)
        return 4;
    if (::geteuid() != static_cast<uid_t>(uid)) return 5;
    if (!request(uid, 1, "pong")) return 6;
    if (!request(uid, 2, "ready uid=")) return 7;
    std::puts("Authorized UID accepted; PING and STATUS verified");
    return 0;
}
