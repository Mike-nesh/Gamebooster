#include "ipc/PacketFraming.hpp"
#include "ipc/CommandDispatcher.hpp"
#include "ipc/SubsystemCommandPolicy.hpp"
#include <arpa/inet.h>
#include <array>
#include <cstddef>
#include <cstdint>
#include <exception>
#include <iostream>
#include <span>
#include <stdexcept>
#include <string>
#include <string_view>
#include <sys/socket.h>
#include <unistd.h>
#include <vector>

namespace {

void require(bool condition, std::string_view failure) {
    if (!condition)
        throw std::runtime_error(std::string(failure));
}

class SocketPair final {
public:
    SocketPair() {
        if (::socketpair(AF_UNIX, SOCK_STREAM, 0, descriptor_) != 0)
            throw std::runtime_error("socketpair failed");
    }

    ~SocketPair() {
        ::close(descriptor_[0]);
        ::close(descriptor_[1]);
    }

    SocketPair(const SocketPair&) = delete;
    SocketPair& operator=(const SocketPair&) = delete;

    [[nodiscard]] int first() const noexcept {
        return descriptor_[0];
    }

    [[nodiscard]] int second() const noexcept {
        return descriptor_[1];
    }

private:
    int descriptor_[2]{-1, -1};
};

constexpr std::uint32_t kAuthorizedAppUid = 10472;

gb::ipc::DispatchResult dispatchAuthorized(
    const std::vector<std::uint8_t>& packet,
    std::uint64_t uptimeSeconds,
    bool allowShutdown = true) {
    gb::ipc::CommandDispatcher dispatcher;
    return dispatcher.dispatchPacket(
        packet, uptimeSeconds,
        gb::ipc::PeerCredentials{1234, kAuthorizedAppUid, kAuthorizedAppUid},
        kAuthorizedAppUid, allowShutdown);
}

void testVersionOnePeerAuthorization() {
    gb::ipc::CommandDispatcher dispatcher;
    const std::vector<std::uint8_t> shutdown{'G', 'B', 1, 3};
    const auto shell = dispatcher.dispatchPacket(
        shutdown, 1, gb::ipc::PeerCredentials{321, 2000, 2000},
        kAuthorizedAppUid);
    require(shell.reply.empty() && !shell.shutdown,
            "shell UID is not an authorized IPC client");

    const auto foreignApp = dispatcher.dispatchPacket(
        shutdown, 1, gb::ipc::PeerCredentials{321, 10473, 10473},
        kAuthorizedAppUid);
    require(foreignApp.reply.empty() && !foreignApp.shutdown,
            "different application UID rejected");

    const auto zeroPid = dispatcher.dispatchPacket(
        shutdown, 1, gb::ipc::PeerCredentials{0, kAuthorizedAppUid, kAuthorizedAppUid},
        kAuthorizedAppUid);
    require(zeroPid.reply.empty() && !zeroPid.shutdown,
            "invalid peer PID rejected");

    const auto authorized = dispatchAuthorized(shutdown, 1);
    require(authorized.shutdown && !authorized.reply.empty(),
            "application UID authorized");

    const auto root = dispatcher.dispatchPacket(
        {'G', 'B', 1, 1}, 1, gb::ipc::PeerCredentials{1, 0, 0},
        kAuthorizedAppUid);
    require(!root.shutdown && root.reply.size() >= 5 && root.reply[4] == 0,
            "root UID authorized");
}

void testSubsystemAuthorizationMatrix() {
    using gb::ipc::NativePrivilege;
    using gb::ipc::SubsystemCommandContext;
    using gb::ipc::SubsystemCommandPolicy;
    using gb::ipc::SubsystemCommandStatus;

    require(SubsystemCommandPolicy::fromEffectiveUid(0) ==
                NativePrivilege::Root,
            "real root UID maps to ROOT");
    require(SubsystemCommandPolicy::fromEffectiveUid(2000) ==
                NativePrivilege::AdbShell,
            "real shell UID maps to ADB");
    require(SubsystemCommandPolicy::fromEffectiveUid(10472) ==
                NativePrivilege::Unprivileged,
            "app UID never maps to shell or root");

    SubsystemCommandContext context;
    context.daemonPrivilege = NativePrivilege::Root;
    context.opcode = 1;
    context.registered = true;
    context.initialized = true;
    context.supported = true;
    for (std::uint16_t id = 1; id <= 17; ++id) {
        context.subsystemId = id;
        require(SubsystemCommandPolicy::evaluate(context) ==
                    SubsystemCommandStatus::Ok,
                "root can inspect a verified, registered subsystem");
    }

    context.daemonPrivilege = NativePrivilege::AdbShell;
    for (std::uint16_t id = 1; id <= 17; ++id) {
        context.subsystemId = id;
        const bool privilegedOnly =
            id == 2 || id == 6 || id == 13 || id == 16 || id == 17;
        require(SubsystemCommandPolicy::evaluate(context) ==
                    (privilegedOnly
                        ? SubsystemCommandStatus::InsufficientPrivilege
                        : SubsystemCommandStatus::Ok),
                "shell diagnostic permission list is explicit");
    }

    context.daemonPrivilege = NativePrivilege::Unprivileged;
    context.subsystemId = 11;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::InsufficientPrivilege,
            "normal apps never use the native daemon");

    context.daemonPrivilege = static_cast<NativePrivilege>(255);
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::InsufficientPrivilege,
            "unknown privilege level fails closed");

    context.daemonPrivilege = NativePrivilege::Root;
    context.subsystemId = 18;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::UnknownSubsystem,
            "unregistered subsystem ID rejected");
    context.subsystemId = 0;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::UnknownSubsystem,
            "reserved subsystem ID rejected");

    context.subsystemId = 11;
    context.opcode = 2;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::UnknownOperation,
            "undefined operation rejected even with root");
    context.opcode = 0x8000;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::UnknownOperation,
            "high-bit mutation opcode not implicitly allowed");

    context.opcode = 1;
    context.payloadBytes = 1;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::InvalidRequest,
            "diagnostics may not contain payload");
    context.payloadBytes = 0;
    context.flags = 0x80;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::InvalidRequest,
            "response flag cannot be replayed as a command");
    context.flags = 0;
    context.initialized = false;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::CapabilityUnavailable,
            "uninitialized module rejected");
    context.initialized = true;
    context.supported = false;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::CapabilityUnavailable,
            "unsupported hardware rejected");
    context.supported = true;
    context.registered = false;
    require(SubsystemCommandPolicy::evaluate(context) ==
                SubsystemCommandStatus::CapabilityUnavailable,
            "subsystem must be registered");
}

void testSubsystemDispatcherKeepsV2OptIn() {
    gb::ipc::CommandDispatcher dispatcher;
    gb::ipc::V2Packet request;
    request.subsystemId = 11;
    request.opcode = 1;
    request.sequence = 0x12345678U;

    const auto denied = dispatcher.dispatchV2Packet(
        request, gb::ipc::PeerCredentials{17, 2000, 2000},
        kAuthorizedAppUid);
    require(!denied.has_value(), "unauthorized v2 peer gets no reply");

    const auto response = dispatcher.dispatchV2Packet(
        request,
        gb::ipc::PeerCredentials{17, kAuthorizedAppUid, kAuthorizedAppUid},
        kAuthorizedAppUid);
    require(response.has_value() &&
            response->flags == 0x80 &&
            response->sequence == request.sequence &&
            response->opcode == request.opcode &&
            response->subsystemId == request.subsystemId &&
            response->payload.size() == 1 &&
            response->payload[0] != 0,
            "no registered daemon subsystem is never marked usable");

    const auto serialized = gb::ipc::PacketFramer::encode(*response);
    gb::ipc::PacketFramer framer;
    gb::ipc::V2Packet decoded;
    require(framer.appendBytes(serialized) &&
            framer.extract(decoded) == gb::ipc::FrameDecodeStatus::Complete &&
            decoded.payload == response->payload,
            "v2 denial is still a bounded, CRC-validated packet");
}

void testVersionOnePingRoundTrip() {
    SocketPair pair;
    const std::vector<std::uint8_t> ping{'G', 'B', 1, 1};
    require(gb::ipc::writeFrame(pair.first(), ping),
            "v1 request write");
    std::vector<std::uint8_t> received;
    require(gb::ipc::readFrame(pair.second(), received),
            "v1 request read");
    require(received == ping, "v1 request unchanged");
    const auto result = dispatchAuthorized(received, 42);
    const std::vector<std::uint8_t> expected{
        'G', 'B', 1, 1, 0, 'p', 'o', 'n', 'g'};
    require(result.reply == expected, "v1 ping response");
    require(!result.shutdown, "ping cannot shutdown");

    require(gb::ipc::writeFrame(pair.second(), result.reply),
            "v1 response write");
    received.clear();
    require(gb::ipc::readFrame(pair.first(), received),
            "v1 response read");
    require(received == expected, "v1 response unchanged");
}

void testVersionOneStatusAndAuthorization() {
    const auto status =
        dispatchAuthorized({'G', 'B', 1, 2}, 123);
    require(status.reply.size() >= 5,
            "v1 status response length");
    require(status.reply[3] == 2 && status.reply[4] == 0,
            "v1 status response header");
    const std::string response(
        status.reply.begin() + 5, status.reply.end());
    require(response.find("ready uid=") == 0,
            "v1 status UID preserved");
    require(response.find(" pid=") != std::string::npos,
            "v1 status process ID preserved");
    require(response.find(" uptime=123") != std::string::npos,
            "v1 status uptime preserved");

    const auto forbidden =
        dispatchAuthorized({'G', 'B', 1, 255}, 1);
    require(!forbidden.shutdown &&
            forbidden.reply.size() >= 5 &&
            forbidden.reply[4] == 2,
            "v1 unknown operation rejected");

    const auto shutdown =
        dispatchAuthorized({'G', 'B', 1, 3}, 1);
    require(shutdown.shutdown && shutdown.reply[4] == 0,
            "v1 shutdown must be explicit");

    const auto denied =
        dispatchAuthorized({'G', 'B', 1, 3}, 1, false);
    require(!denied.shutdown &&
            denied.reply.size() >= 5 &&
            denied.reply[4] == 2,
            "v1 dispatcher can deny shutdown");
}

void testVersionOneMalformedMessages() {
    const std::array<std::vector<std::uint8_t>, 5> invalid{{
        {},
        {'G', 'B', 1},
        {'X', 'B', 1, 1},
        {'G', 'B', 2, 1},
        {'G', 'B', 1, 1, 0}
    }};
    for (const auto& message : invalid) {
        const auto result = dispatchAuthorized(message, 0);
        require(!result.shutdown && result.reply.size() >= 5 &&
                result.reply[4] == 1,
                "v1 malformed command must be denied");
    }

    require(!gb::ipc::writeFrame(
                -1, {'G', 'B', 1, 1}),
            "invalid descriptor must fail");
    require(!gb::ipc::writeFrame(
                -1, {'G', 'B', 1}),
            "short body must fail");
    require(!gb::ipc::writeFrame(
                -1, std::vector<std::uint8_t>(
                    gb::ipc::kMaxFrameBytes + 1, 0)),
            "oversized body must fail");
}

void testVersionOneLengthBoundaries() {
    for (const std::uint32_t invalid : {
             std::uint32_t{0}, std::uint32_t{3},
             gb::ipc::kMaxFrameBytes + 1}) {
        SocketPair pair;
        const std::uint32_t length = htonl(invalid);
        const ssize_t sent = ::send(
            pair.first(), &length, sizeof(length), 0);
        require(sent == static_cast<ssize_t>(sizeof(length)),
                "v1 length prefix sent");
        std::vector<std::uint8_t> decoded;
        require(!gb::ipc::readFrame(pair.second(), decoded),
                "v1 invalid length rejected");
    }

    SocketPair pair;
    const std::vector<std::uint8_t> maximum(
        gb::ipc::kMaxFrameBytes, 0x42);
    require(gb::ipc::writeFrame(pair.first(), maximum),
            "v1 maximum length write");
    std::vector<std::uint8_t> decoded;
    require(gb::ipc::readFrame(pair.second(), decoded),
            "v1 maximum length read");
    require(decoded == maximum,
            "v1 maximum length exact bytes");
}

void testCrc32KnownVector() {
    const std::array<std::uint8_t, 9> known{
        '1', '2', '3', '4', '5',
        '6', '7', '8', '9'};
    require(gb::ipc::PacketFramer::crc32(known) ==
            0xCBF43926U, "IEEE CRC32 reference");
    require(gb::ipc::PacketFramer::crc32(
                std::span<const std::uint8_t>{}) ==
            0U, "IEEE CRC32 empty input");
}

void testVersionTwoRoundTrip() {
    gb::ipc::V2Packet original;
    original.flags = 0xA5;
    original.subsystemId = 17;
    original.opcode = 257;
    original.sequence = 0x12345678U;
    original.payload = {0, 1, 2, 3, 0xFE, 0xFF};
    const auto bytes = gb::ipc::PacketFramer::encode(original);
    require(bytes.size() == gb::ipc::kV2HeaderBytes +
            original.payload.size() +
            gb::ipc::kV2TrailerBytes,
            "v2 encoded size");
    require(bytes[0] == 'G' && bytes[1] == 'B' &&
            bytes[2] == 'M' && bytes[3] == 'D' &&
            bytes[4] == 2,
            "v2 encoded magic and version");

    gb::ipc::PacketFramer decoder;
    require(decoder.appendBytes(bytes),
            "v2 complete packet appended");
    gb::ipc::V2Packet recovered;
    require(decoder.extract(recovered) ==
            gb::ipc::FrameDecodeStatus::Complete,
            "v2 packet decoded");
    require(recovered.flags == original.flags &&
            recovered.subsystemId == original.subsystemId &&
            recovered.opcode == original.opcode &&
            recovered.sequence == original.sequence &&
            recovered.payload == original.payload,
            "v2 fields and payload preserved");
    require(decoder.extract(recovered) ==
            gb::ipc::FrameDecodeStatus::Waiting,
            "v2 queue empty after decode");
}

void testVersionTwoFragmentation() {
    gb::ipc::V2Packet original;
    original.subsystemId = 11;
    original.opcode = 5;
    original.sequence = 99;
    original.payload = std::vector<std::uint8_t>(257, 0xA7);
    const auto encoded = gb::ipc::PacketFramer::encode(original);
    gb::ipc::PacketFramer decoder;
    gb::ipc::V2Packet recovered;
    for (std::size_t offset = 0; offset < encoded.size(); ++offset) {
        require(decoder.appendBytes(
                    std::span<const std::uint8_t>(
                        encoded.data() + offset, 1)),
                "v2 fragmented append");
        const auto status = decoder.extract(recovered);
        require(status ==
                (offset + 1 == encoded.size()
                    ? gb::ipc::FrameDecodeStatus::Complete
                    : gb::ipc::FrameDecodeStatus::Waiting),
                "v2 fragment decode boundary");
    }
    require(recovered.payload == original.payload &&
            recovered.sequence == original.sequence,
            "v2 fragmented data preserved");
}

void testVersionTwoMultiplePackets() {
    gb::ipc::V2Packet first;
    first.sequence = 1;
    first.opcode = 1;
    gb::ipc::V2Packet second;
    second.sequence = 2;
    second.opcode = 2;
    second.payload = {9, 8, 7};
    auto combined = gb::ipc::PacketFramer::encode(first);
    const auto secondBytes = gb::ipc::PacketFramer::encode(second);
    combined.insert(combined.end(),
                    secondBytes.begin(), secondBytes.end());

    gb::ipc::PacketFramer decoder;
    require(decoder.appendBytes(combined),
            "v2 multiple frames appended");
    gb::ipc::V2Packet recovered;
    require(decoder.extract(recovered) ==
            gb::ipc::FrameDecodeStatus::Complete &&
            recovered.sequence == 1 &&
            recovered.payload.empty(),
            "v2 first packet");
    require(decoder.extract(recovered) ==
            gb::ipc::FrameDecodeStatus::Complete &&
            recovered.sequence == 2 &&
            recovered.payload == second.payload,
            "v2 second packet");
}

void testVersionTwoCorruptedFrames() {
    gb::ipc::V2Packet packet;
    packet.payload = {1, 2, 3, 4};
    const auto correct = gb::ipc::PacketFramer::encode(packet);

    auto corrupted = correct;
    corrupted[gb::ipc::kV2HeaderBytes] ^= 0x80;
    gb::ipc::PacketFramer integrity;
    require(integrity.appendBytes(corrupted),
            "v2 corrupted frame buffered");
    gb::ipc::V2Packet recovered;
    require(integrity.extract(recovered) ==
            gb::ipc::FrameDecodeStatus::IntegrityFailure,
            "v2 CRC corruption detected");
    require(integrity.appendBytes(correct) &&
            integrity.extract(recovered) ==
                gb::ipc::FrameDecodeStatus::Complete,
            "v2 recovery after corruption");

    auto reserved = correct;
    reserved[10] = 1;
    gb::ipc::PacketFramer invalidReserved;
    require(invalidReserved.appendBytes(reserved) &&
            invalidReserved.extract(recovered) ==
                gb::ipc::FrameDecodeStatus::Invalid,
            "v2 reserved bytes rejected");

    auto version = correct;
    version[4] = 3;
    gb::ipc::PacketFramer invalidVersion;
    require(invalidVersion.appendBytes(version) &&
            invalidVersion.extract(recovered) ==
                gb::ipc::FrameDecodeStatus::Invalid,
            "v2 wrong version rejected");

    auto magic = correct;
    magic[0] = 'X';
    gb::ipc::PacketFramer invalidMagic;
    require(invalidMagic.appendBytes(magic) &&
            invalidMagic.extract(recovered) ==
                gb::ipc::FrameDecodeStatus::Invalid,
            "v2 wrong magic rejected");
}

void testVersionTwoSizeLimits() {
    gb::ipc::V2Packet tooLarge;
    tooLarge.payload = std::vector<std::uint8_t>(
        gb::ipc::kV2MaxPayloadBytes + 1, 0);
    require(gb::ipc::PacketFramer::encode(tooLarge).empty(),
            "v2 oversized encode rejected");

    gb::ipc::V2Packet maximum;
    maximum.sequence = 3;
    maximum.payload = std::vector<std::uint8_t>(
        gb::ipc::kV2MaxPayloadBytes, 0x11);
    const auto bytes = gb::ipc::PacketFramer::encode(maximum);
    require(bytes.size() ==
            gb::ipc::kV2HeaderBytes +
            gb::ipc::kV2MaxPayloadBytes +
            gb::ipc::kV2TrailerBytes,
            "v2 exact maximum encoding");
    gb::ipc::PacketFramer maximumDecoder;
    gb::ipc::V2Packet recovered;
    require(maximumDecoder.appendBytes(bytes) &&
            maximumDecoder.extract(recovered) ==
                gb::ipc::FrameDecodeStatus::Complete &&
            recovered.payload == maximum.payload,
            "v2 exact maximum decoding");

    auto oversizedHeader = gb::ipc::PacketFramer::encode(
        gb::ipc::V2Packet{});
    const std::uint32_t length =
        static_cast<std::uint32_t>(
            gb::ipc::kV2MaxPayloadBytes + 1);
    for (int shift = 0; shift < 4; ++shift)
        oversizedHeader[16 + shift] =
            static_cast<std::uint8_t>(
                length >> (8 * shift));

    gb::ipc::PacketFramer oversized;
    require(oversized.appendBytes(oversizedHeader) &&
            oversized.extract(recovered) ==
                gb::ipc::FrameDecodeStatus::Oversized,
            "v2 oversized declared length rejected");

    gb::ipc::PacketFramer bounded;
    const std::vector<std::uint8_t> excessive(
        gb::ipc::kV2HeaderBytes +
        gb::ipc::kV2MaxPayloadBytes +
        gb::ipc::kV2TrailerBytes + 1, 0);
    require(!bounded.appendBytes(excessive),
            "v2 oversized buffer rejected");
    require(bounded.appendBytes(
                gb::ipc::PacketFramer::encode(
                    gb::ipc::V2Packet{})) &&
            bounded.extract(recovered) ==
                gb::ipc::FrameDecodeStatus::Complete,
            "v2 buffer resets after overflow");
}

template <typename Test>
void run(std::string_view name, Test test) {
    test();
    std::cout << "PASS " << name << '\n';
}

}

int main() {
    try {
        run("subsystem_policy_matrix", testSubsystemAuthorizationMatrix);
        run("subsystem_v2_opt_in", testSubsystemDispatcherKeepsV2OptIn);
        run("version_one_peer_gate", testVersionOnePeerAuthorization);
        run("version_one_ping", testVersionOnePingRoundTrip);
        run("version_one_status", testVersionOneStatusAndAuthorization);
        run("version_one_malformed", testVersionOneMalformedMessages);
        run("version_one_lengths", testVersionOneLengthBoundaries);
        run("crc32_reference", testCrc32KnownVector);
        run("version_two_roundtrip", testVersionTwoRoundTrip);
        run("version_two_fragments", testVersionTwoFragmentation);
        run("version_two_sequence", testVersionTwoMultiplePackets);
        run("version_two_corruption", testVersionTwoCorruptedFrames);
        run("version_two_boundaries", testVersionTwoSizeLimits);
        return 0;
    } catch (const std::exception& failure) {
        std::cerr << "FAIL " << failure.what() << '\n';
        return 1;
    }
}
