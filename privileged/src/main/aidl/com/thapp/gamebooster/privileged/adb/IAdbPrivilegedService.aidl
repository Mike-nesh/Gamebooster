package com.thapp.gamebooster.privileged.adb;

/**
 * Strictly typed shell-UID bridge. Every implementation MUST authorize
 * Binder.getCallingUid() before any method, and journal reversible mutations.
 * AIDL defines the transport; it does not grant elevated privileges.
 */
interface IAdbPrivilegedService {
    int getProtocolVersion();
    int getServerUid();
    long getSessionGeneration();
    String[] getCapabilities();
    boolean isSupported(in String capability);
    String[] readHardwareSnapshot();
    String[] readCpuPolicy(String policyPath);
    String[] readGpuFrequencies();
    String[] readThermalSnapshot();
    String[] readBatterySnapshot();
    String[] readDisplayModes(int displayId);
    String[] readProcessState(String packageName);

    // Mutation methods are applied only if runtime authorization and OS support hold.
    boolean setGamePerformanceMode(String packageName, int mode);
    boolean setGameFpsOverride(String packageName, float fps);
    boolean setFixedPerformanceMode(boolean enabled);
    boolean setPreferredDisplayMode(int displayId, int modeId);
    boolean setAnimationScales(float window, float transition, float animator);
    boolean trimBackgroundProcesses(int pressureLevel);

    // A begin() creates a persisted journal before ANY reversible write.
    long beginOptimizationSession(String packageName, long expectedGeneration);
    boolean rollbackSession(long sessionId);
    boolean rollbackAll();
    String[] getRollbackStatus();
    boolean ping(long expectedGeneration);
    void closeSession(long sessionId);
    boolean shutdownServer(long expectedGeneration);
}
