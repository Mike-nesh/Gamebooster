#pragma once
#include <cstddef>
#include <cstdint>
#include <mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace gb::core {

struct NodeAccessStatus {
    bool exists{};
    bool readable{};
    bool writable{};
    bool regularFile{};
    bool characterDevice{};
};

class NodeSafetyValidator final {
public:
    NodeSafetyValidator() = default;
    ~NodeSafetyValidator();

    NodeSafetyValidator(const NodeSafetyValidator&) = delete;
    NodeSafetyValidator& operator=(const NodeSafetyValidator&) = delete;

    [[nodiscard]] NodeAccessStatus probeNode(std::string_view path) const noexcept;
    [[nodiscard]] bool canRead(std::string_view path) const noexcept;
    // True only for explicitly configured Root writes to a permitted node.
    [[nodiscard]] bool canWrite(std::string_view path) const noexcept;
    bool readNodeString(std::string_view path, std::string& value) const;
    bool readNodeInt64(std::string_view path, std::int64_t& value) const;

    // Must be called by the Root orchestrator with individually discovered,
    // policy-approved paths and a root-owned, durable journal directory.
    // Disabled by default; shell uid 2000 is never allowed to configure writes.
    [[nodiscard]] bool configureWrites(std::string journalFile,
                                       const std::vector<std::string>& allowlist);
    [[nodiscard]] bool writeNodeStringWithBackup(std::string_view path,
                                                 std::string_view value);
    [[nodiscard]] bool writeNodeInt64WithBackup(std::string_view path,
                                                std::int64_t value);
    [[nodiscard]] std::size_t restoreAllBackups() noexcept;
    [[nodiscard]] bool recoverPendingBackups() noexcept;

private:
    struct NodeBackup {
        std::string canonicalPath;
        std::string original;
        std::string applied;
    };

    [[nodiscard]] static bool validReadablePath(std::string_view path) noexcept;
    [[nodiscard]] static bool validWritablePath(std::string_view path) noexcept;
    [[nodiscard]] static bool validValue(std::string_view value) noexcept;
    [[nodiscard]] static bool directWrite(std::string_view canonicalPath,
                                          std::string_view value) noexcept;
    [[nodiscard]] bool loadJournalLocked();
    [[nodiscard]] bool persistJournalLocked() const;
    [[nodiscard]] std::size_t restoreLocked() noexcept;

    mutable std::mutex mutex_;
    bool writesEnabled_{false};
    std::string journalFile_;
    std::unordered_set<std::string> writablePaths_;
    std::unordered_map<std::string, std::string> canonicalPaths_;
    std::unordered_map<std::string, NodeBackup> originalValues_;
};

} // namespace gb::core
