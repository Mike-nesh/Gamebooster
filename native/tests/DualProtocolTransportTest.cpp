#include "ipc/CommandDispatcher.hpp"
#include "ipc/PacketFraming.hpp"
#include <arpa/inet.h>
#include <array>
#include <cerrno>
#include <cstdint>
#include <exception>
#include <iostream>
#include <stdexcept>
#include <string_view>
#include <sys/socket.h>
#include <unistd.h>
#include <vector>

namespace {
constexpr std::uint32_t kAppUid = 10472;

void require(bool value, std::string_view message) {
    if (!value) throw std::runtime_error(std::string(message));
}

class PairedSockets {
public:
    PairedSockets() {
        if (::socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC,
                         0, handles_) != 0)
            throw std::runtime_error("socketpair unavailable");
    }
    ~PairedSockets() {
        for (auto& handle : handles_) if (handle >= 0) ::close(handle);
    }
    PairedSockets(const PairedSockets&) = delete;
    PairedSockets& operator=(const PairedSockets&) = delete;
    int client() const { return handles_[0]; }
    int server() const { return handles_[1]; }
private:
    int handles_[2]{-1, -1};
};

void sendExact(int fd, const std::vector<std::uint8_t>& bytes) {
    std::size_t offset = 0;
    while (offset < bytes.size()) {
        const ssize_t n = ::send(fd, bytes.data() + offset,
                                 bytes.size() - offset, MSG_NOSIGNAL);
        if (n < 0 && errno == EINTR) continue;
        require(n > 0, "socketpair data sent");
        offset += static_cast<std::size_t>(n);
    }
}

gb::ipc::V2Packet sampleRequest(std::uint16_t id, std::uint16_t opcode) {
    gb::ipc::V2Packet request;
    request.subsystemId = id;
    request.opcode = opcode;
    request.sequence = 0xA12753B4U;
    return request;
}

void testLegacyAndV2OnSameDecoder() {
    {
        PairedSockets paired;
        require(gb::ipc::writeFrame(paired.client(), {'G', 'B', 1, 1}),
                "legacy request emitted");
        gb::ipc::IncomingFrame incoming;
        require(gb::ipc::readTransportFrame(paired.server(), incoming) &&
                    incoming.format == gb::ipc::TransportFormat::LegacyV1 &&
                    incoming.legacy ==
                        std::vector<std::uint8_t>({'G', 'B', 1, 1}),
                "legacy framing unchanged");
        gb::ipc::CommandDispatcher dispatcher;
        const auto pong = dispatcher.dispatchPacket(incoming.legacy, 42,
            {123, kAppUid, kAppUid}, kAppUid);
        require(!pong.shutdown && pong.reply.size() >= 5 &&
                    pong.reply[4] == 0, "legacy ping remains available");
    }
    {
        PairedSockets paired;
        const auto request = sampleRequest(11, 1);
        sendExact(paired.client(), gb::ipc::PacketFramer::encode(request));
        gb::ipc::IncomingFrame incoming;
        require(gb::ipc::readTransportFrame(paired.server(), incoming) &&
                    incoming.format == gb::ipc::TransportFormat::GbmdV2 &&
                    incoming.v2.subsystemId == request.subsystemId &&
                    incoming.v2.opcode == request.opcode &&
                    incoming.v2.sequence == request.sequence,
                "v2 read exact 20-byte header, CRC and 0-length payload");
        gb::ipc::CommandDispatcher dispatcher;
        const auto response = dispatcher.dispatchV2Packet(
            incoming.v2, {321, kAppUid, kAppUid}, kAppUid);
        require(response && response->flags == 0x80 &&
                    response->sequence == request.sequence &&
                    response->payload.size() == 1 &&
                    response->payload[0] == 5,
                "unregistered telemetry is capability-unavailable");
        require(gb::ipc::writeV2Frame(paired.server(), *response),
                "GBMD response written without legacy length prefix");
        gb::ipc::IncomingFrame echoed;
        require(gb::ipc::readTransportFrame(paired.client(), echoed) &&
                    echoed.format == gb::ipc::TransportFormat::GbmdV2 &&
                    echoed.v2.payload == response->payload,
                "GBMD response can be decoded by shared framing");
    }
}

void testOversizeWithoutPayloadRead() {
    PairedSockets paired;
    auto request = sampleRequest(11, 1);
    auto bytes = gb::ipc::PacketFramer::encode(request);
    // 65537 as u32 little-endian, no payload is sent.
    bytes.resize(gb::ipc::kV2HeaderBytes);
    bytes[16] = 1;
    bytes[17] = 0;
    bytes[18] = 1;
    bytes[19] = 0;
    sendExact(paired.client(), bytes);
    gb::ipc::IncomingFrame ignored;
    require(!gb::ipc::readTransportFrame(paired.server(), ignored),
            "GBMD untrusted size rejected before read/alloc");
}

void testCorruptChecksumAndReserved() {
    PairedSockets paired;
    auto raw = gb::ipc::PacketFramer::encode(sampleRequest(11, 1));
    raw.back() ^= 1;
    sendExact(paired.client(), raw);
    gb::ipc::IncomingFrame packet;
    require(!gb::ipc::readTransportFrame(paired.server(), packet),
            "corrupted GBMD CRC rejected");
    {
        PairedSockets reserved;
        auto bytes = gb::ipc::PacketFramer::encode(sampleRequest(11, 1));
        bytes[10] = 1;
        bytes.resize(gb::ipc::kV2HeaderBytes);
        sendExact(reserved.client(), bytes);
        require(!gb::ipc::readTransportFrame(reserved.server(), packet),
                "GBMD reserved bits rejected before payload");
    }
}

void testLegacyOversizeAndForbiddenV2Operations() {
    {
        PairedSockets paired;
        const std::uint32_t length = htonl(4097);
        require(::send(paired.client(), &length, sizeof(length),
                       MSG_NOSIGNAL) == sizeof(length),
                "oversize legacy prefix written");
        gb::ipc::IncomingFrame incoming;
        require(!gb::ipc::readTransportFrame(paired.server(), incoming),
                "legacy size cannot exceed 4096");
    }
    gb::ipc::CommandDispatcher dispatcher;
    auto request = sampleRequest(11, 2); // Mutating opcode never defined.
    require(!dispatcher.dispatchV2Packet(
                request, {42, 2000, 2000}, kAppUid),
            "UID shell is not a valid client");
    const auto refused = dispatcher.dispatchV2Packet(
        request, {42, kAppUid, kAppUid}, kAppUid);
    require(refused && refused->payload.size() == 1 &&
                refused->payload[0] == 3,
            "unknown opcode rejected even before touching subsystem");
    request.opcode = 1;
    request.flags = 0x80;
    const auto replay = dispatcher.dispatchV2Packet(
        request, {42, kAppUid, kAppUid}, kAppUid);
    require(replay && replay->payload.size() == 1 &&
                replay->payload[0] == 1,
            "GBMD response flag cannot be replayed as a request");
}

} // namespace

int main() {
    try {
        testLegacyAndV2OnSameDecoder();
        testOversizeWithoutPayloadRead();
        testCorruptChecksumAndReserved();
        testLegacyOversizeAndForbiddenV2Operations();
        std::cout << "PASS dual protocol transport cases\n";
        return 0;
    } catch (const std::exception& e) {
        std::cerr << "FAIL " << e.what() << '\n';
        return 1;
    }
}
