#include "../ipc/PacketFraming.hpp"
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <vector>

int main() {
    const char* name = "gamebooster_master_v1_10472";
    const int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return 2;
    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    addr.sun_path[0] = '\0';
    std::memcpy(addr.sun_path + 1, name, std::strlen(name));
    const auto length = static_cast<socklen_t>(
        offsetof(sockaddr_un, sun_path) + 1 + std::strlen(name)
    );
    const bool connected = connect(fd, reinterpret_cast<sockaddr*>(&addr), length) == 0;
    if (!connected) {
        std::puts("shell-client: rejected at connection");
        close(fd);
        return 0;
    }
    const bool sent = gb::ipc::writeFrame(fd, {'G', 'B', 1, 1});
    std::vector<std::uint8_t> reply;
    const bool received = sent && gb::ipc::readFrame(fd, reply);
    close(fd);
    if (received) {
        std::puts("shell-client: unexpected accepted reply");
        return 1;
    }
    std::puts("shell-client: rejected by peer UID gate");
    return 0;
}
