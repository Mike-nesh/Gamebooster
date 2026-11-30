#include "subsystems/13_stealth_daemon/drivers/ProcessCloaker.hpp"
#include <array>
#include <cstdint>
#include <string>
#include <sys/prctl.h>
#include <unistd.h>

namespace gamebooster::native {

ProcessCloaker::~ProcessCloaker() {
    static_cast<void>(restoreLocalProtection());
}

std::optional<ProcessProtectionState>
ProcessCloaker::inspectSelf() const {
    const int dumpable = ::prctl(PR_GET_DUMPABLE, 0, 0, 0, 0);
    if (dumpable < 0) return std::nullopt;
    std::array<char, 16> name{};
    if (::prctl(PR_GET_NAME,
                reinterpret_cast<unsigned long>(name.data()),
                0, 0, 0) != 0) return std::nullopt;
    ProcessProtectionState result;
    result.processId = ::getpid();
    result.realUid = ::getuid();
    result.effectiveUid = ::geteuid();
    result.dumpable = dumpable;
    result.threadName = std::string(name.data());
    {
        std::lock_guard guard(mutex_);
        result.protectionActive = active_ &&
            ownerProcessId_ == result.processId;
    }
    return result;
}

bool ProcessCloaker::beginLocalProtection() {
    std::lock_guard guard(mutex_);
    if (active_) return false;
    const int original = ::prctl(PR_GET_DUMPABLE, 0, 0, 0, 0);
    if (original < 0 || original > 1) return false;
    if (::prctl(PR_SET_DUMPABLE, 0, 0, 0, 0) != 0)
        return false;
    if (::prctl(PR_GET_DUMPABLE, 0, 0, 0, 0) != 0) {
        static_cast<void>(
            ::prctl(PR_SET_DUMPABLE, original, 0, 0, 0));
        return false;
    }
    previousDumpable_ = original;
    ownerProcessId_ = ::getpid();
    active_ = true;
    return true;
}

bool ProcessCloaker::restoreLocalProtection() noexcept {
    std::lock_guard guard(mutex_);
    if (!active_) return true;
    if (ownerProcessId_ != ::getpid() ||
        previousDumpable_ < 0 || previousDumpable_ > 1)
        return false;
    if (::prctl(PR_SET_DUMPABLE,
                previousDumpable_, 0, 0, 0) != 0)
        return false;
    if (::prctl(PR_GET_DUMPABLE, 0, 0, 0, 0) != previousDumpable_)
        return false;
    active_ = false;
    previousDumpable_ = -1;
    ownerProcessId_ = -1;
    return true;
}

bool ProcessCloaker::protectionActive() const noexcept {
    std::lock_guard guard(mutex_);
    return active_ && ownerProcessId_ == ::getpid();
}

}
