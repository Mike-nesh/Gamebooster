package com.thapp.gamebooster.engines.vpn;

import android.app.Activity;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.content.Intent;
import android.net.http.HttpEngine;
import android.net.http.HttpException;
import android.net.http.UrlRequest;
import android.net.http.UrlResponseInfo;
import android.os.Bundle;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.HttpsURLConnection;

/**
 * AndroidTest-only disposable application (separate Linux UID).
 *
 * Java-only by design: a standalone androidTest APK has no Kotlin stdlib
 * in its OWN process (instrumented tests load dependencies from the
 * target application, this launcher does not). Sends no requests until
 * its Run button is tapped. Never accesses the user's private data.
 */
public final class VpnProbeActivity extends Activity {
    private TextView status;
    private Button run;
    private Button advanced;
    private Button dnsOnly;
    private Button http3;
    private Button storm;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(44, 44, 44, 44);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("Gamebooster VPN laboratory probe");
        title.setTextSize(20);

        TextView info = new TextView(this);
        info.setText("TEST APP (separate UID). No traffic until Run is tapped. "
            + "TCP/80 and HTTPS use public test endpoints; UDP/53 uses "
            + "Android's current DNS resolver. Compare before/after VPN. "
            + "No private app data is read or transmitted.");
        info.setTextSize(15);

        run = new Button(this);
        run.setText("Run TCP / UDP DNS / HTTPS probes");
        run.setOnClickListener(v -> runProbes());

        advanced = new Button(this);
        advanced.setText("Run HTTPS 1 MiB DOWN / UP + DNS AAAA");
        advanced.setOnClickListener(v -> runExtendedProbes());

        dnsOnly = new Button(this);
        dnsOnly.setText("Check example.com DNS A RCODE only");
        dnsOnly.setOnClickListener(v -> runDnsOnly());

        http3 = new Button(this);
        http3.setText("Check negotiated HTTP/3 (Android 14+)");
        http3.setOnClickListener(v -> runHttp3Probe());

        storm = new Button(this);
        storm.setText("STRESS: 8 parallel HTTPS downloads (2 MiB total)");
        storm.setOnClickListener(v -> runConcurrentStress());

        status = new TextView(this);
        status.setText("No probe run yet.");
        status.setTextSize(16);

        root.addView(title, fullWidth());
        root.addView(info, fullWidth());
        root.addView(run, fullWidth());
        root.addView(advanced, fullWidth());
        root.addView(dnsOnly, fullWidth());
        root.addView(http3, fullWidth());
        root.addView(storm, fullWidth());
        root.addView(status, fullWidth());
        setContentView(root);
        handleAutoIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutoIntent(intent);
    }

    private void handleAutoIntent(Intent intent) {
        if (intent == null) return;
        String mode = intent.getStringExtra("gamebooster_vpn_auto_mode");
        if ("advanced".equals(mode)) runExtendedProbes();
        else if ("http3".equals(mode)) runHttp3Probe();
        else if ("stress".equals(mode)) runConcurrentStress();
        else if ("stress2".equals(mode)) runConcurrentStress(2, 128 * 1024, "stress2");
        else if ("stress4".equals(mode)) runConcurrentStress(4, 128 * 1024, "stress4");
        else if ("stress8small".equals(mode)) runConcurrentStress(8, 64 * 1024, "stress8small");
        else if ("udp_echo".equals(mode)) runControlledUdpEcho();
        else if (intent.getBooleanExtra("gamebooster_vpn_autorun", false))
            runProbes();
    }

    private void persistResult(String key, String result) {
        getSharedPreferences("gb_vpn_probe_results", MODE_PRIVATE).edit()
            .putString(key, result).putLong(key + "_completedElapsedMs",
                SystemClock.elapsedRealtime()).commit();
    }

    private LinearLayout.LayoutParams fullWidth() {
        return new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @FunctionalInterface private interface Probe {
        int run() throws Exception;
    }

    private void runProbes() {
        final String tcpHost = getIntent().getStringExtra("gamebooster_vpn_tcp_host");
        run.setEnabled(false);
        status.setText("Probing... (max about 15 seconds)");
        Thread worker = new Thread(() -> {
            long start = SystemClock.elapsedRealtime();
            boolean viaVpn = false;
            try {
                ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
                Network net = cm.getActiveNetwork();
                NetworkCapabilities caps = net == null ? null :
                    cm.getNetworkCapabilities(net);
                viaVpn = caps != null &&
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            } catch (RuntimeException ignored) { }
            String tcp = result("TCP80", () -> tcpProbe(tcpHost));
            String udp = result("UDP_DNS53", this::udpDnsProbe);
            String tls = result("HTTPS443", this::httpsProbe);
            String summary = "VPN_NETWORK=" + viaVpn + "; " + tcp +
                "; " + udp + "; " + tls +
                  "; TCP_HOST=" + (tcpHost == null ? "1.1.1.1" : tcpHost) +
                  "; elapsedMs=" + (SystemClock.elapsedRealtime() - start);
            getSharedPreferences("gb_vpn_probe_results", MODE_PRIVATE).edit()
                .putString("result", summary)
                .putLong("startedElapsedMs", start)
                .putLong("finishedElapsedMs", SystemClock.elapsedRealtime())
                .commit();
            Log.i("GbVpnProbe", summary);
            runOnUiThread(() -> {
                status.setText(summary);
                run.setEnabled(true);
            });
        }, "gb-vpn-test-probe");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * Emulator-only UDP echo of an exact nonce to the host loopback alias.
     * Unlike DNS/53 this proves a general UDP datagram on an unrelated port.
     * Called only by a test Intent; rejects arbitrary hosts and ports.
     */
    private void runControlledUdpEcho() {
        final Intent command = getIntent();
        final String host = command.getStringExtra("gb_udp_echo_host");
        final int port = command.getIntExtra("gb_udp_echo_port", -1);
        // Disposable lab: only numeric RFC1918 IPv4 hosts and one fixed UDP port.
        // No DNS names, public destinations, private app traffic or telemetry.
        if (host == null || !host.matches("[0-9.]{7,15}") || port != 40455) {
            persistResult("udp_echo", "UDP_ECHO=NOT_COMPATIBLE(lab endpoint)");
            return;
        }
        status.setText("Testing controlled UDP echo...");
        Thread worker = new Thread(() -> {
            final long started = SystemClock.elapsedRealtime();
            boolean viaVpn = false;
            try {
                ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active == null ? null :
                    cm.getNetworkCapabilities(active);
                viaVpn = caps != null &&
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            } catch (RuntimeException ignored) { }
            String result;
            try (DatagramSocket socket = new DatagramSocket()) {
                socket.setSoTimeout(5000);
                InetAddress address = InetAddress.getByName(host);
                if (!(address instanceof java.net.Inet4Address) ||
                    !address.isSiteLocalAddress()) {
                    throw new IllegalArgumentException("Only private IPv4 lab endpoint allowed");
                }
                byte[] sent = ("GBUDP-ECHO-" + started)
                    .getBytes(StandardCharsets.US_ASCII);
                socket.connect(new InetSocketAddress(address, port));
                socket.send(new DatagramPacket(sent, sent.length));
                byte[] recv = new byte[128];
                DatagramPacket reply = new DatagramPacket(recv, recv.length);
                socket.receive(reply);
                byte[] actual = java.util.Arrays.copyOf(reply.getData(), reply.getLength());
                if (!address.equals(reply.getAddress()) ||
                    reply.getPort() != port ||
                    !java.util.Arrays.equals(sent, actual)) {
                    throw new IllegalStateException("UDP echo mismatch");
                }
                result = "UDP_ECHO=PASS(bytes=" + sent.length + ")";
            } catch (Exception failure) {
                Log.w("GbVpnUdpEcho", "UDP echo failed", failure);
                result = "UDP_ECHO=FAIL(" +
                    failure.getClass().getSimpleName() + ")";
            }
            String report = "VPN_NETWORK=" + viaVpn + "; " + result +
                "; elapsedMs=" + (SystemClock.elapsedRealtime() - started);
            persistResult("udp_echo", report);
            Log.i("GbVpnUdpEcho", report);
            runOnUiThread(() -> status.setText(report));
        }, "gb-vpn-controlled-udp-echo");
        worker.setDaemon(true);
        worker.start();
    }

    /** Uses the platform HTTP engine and reports the protocol actually used.
     * h2/http1 results are NOT counted as QUIC success.
     * The app is disposable; this method never changes the phone VPN policy.
     */
    private void runHttp3Probe() {
        http3.setEnabled(false);
        status.setText("Negotiating HTTP/3 on public test server...");
        Thread thread = new Thread(() -> {
            long started = SystemClock.elapsedRealtime();
            String outcome;
            try {
                outcome = negotiateHttp3();
            } catch (Throwable error) {
                outcome = "ERROR(" + error.getClass().getSimpleName() + ")";
            }
            String report = "HTTP3=" + outcome + "; elapsedMs=" +
                (SystemClock.elapsedRealtime() - started);
            persistResult("http3", report);
            Log.i("GbVpnHttp3", report);
            runOnUiThread(() -> {
                status.setText(report);
                http3.setEnabled(true);
            });
        }, "gb-vpn-http3-probe");
        thread.setDaemon(true);
        thread.start();
    }

    private String negotiateHttp3() throws Exception {
        if (Build.VERSION.SDK_INT < 34) return "UNAVAILABLE_PLATFORM";
        final CountDownLatch completed = new CountDownLatch(1);
        final AtomicReference<String> result = new AtomicReference<>("NO_CALLBACK");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        HttpEngine engine = null;
        UrlRequest request = null;
        try {
            engine = new HttpEngine.Builder(this)
                .setEnableQuic(true)
                .setEnableHttp2(true)
                .addQuicHint("www.cloudflare.com", 443, 443)
                .build();
            UrlRequest.Callback callback = new UrlRequest.Callback() {
                @Override public void onRedirectReceived(UrlRequest r,
                        UrlResponseInfo info, String location) {
                    r.followRedirect();
                }
                @Override public void onResponseStarted(UrlRequest r,
                        UrlResponseInfo info) {
                    r.read(ByteBuffer.allocateDirect(8192));
                }
                @Override public void onReadCompleted(UrlRequest r,
                        UrlResponseInfo info, ByteBuffer data) {
                    data.clear();
                    r.read(data);
                }
                @Override public void onSucceeded(UrlRequest r,
                        UrlResponseInfo info) {
                    String protocol = info.getNegotiatedProtocol();
                    result.set("PROTOCOL(" + protocol + ")_HTTP_" +
                        info.getHttpStatusCode());
                    completed.countDown();
                }
                @Override public void onFailed(UrlRequest r,
                        UrlResponseInfo info, HttpException error) {
                    result.set("NETWORK_ERROR(" +
                        error.getClass().getSimpleName() + ")");
                    completed.countDown();
                }
                @Override public void onCanceled(UrlRequest r,
                        UrlResponseInfo info) {
                    result.set("CANCELED");
                    completed.countDown();
                }
            };
            request = engine.newUrlRequestBuilder(
                "https://www.cloudflare.com/cdn-cgi/trace",
                executor, callback).build();
            request.start();
            if (!completed.await(25, TimeUnit.SECONDS)) {
                request.cancel();
                return "TIMEOUT_25S";
            }
            return result.get();
        } finally {
            if (request != null && !request.isDone()) request.cancel();
            // The engine owns native resources; after callbacks finish,
            // shutdown is best-effort to avoid disrupting the phone.
            if (engine != null) {
                try { engine.shutdown(); } catch (Exception ignored) {}
            }
            executor.shutdownNow();
        }
    }

    /** Eight concurrent HTTPS/TCP flows, total 2 MiB, no user data. */
    private void runConcurrentStress() {
        runConcurrentStress(8, 256 * 1024, "stress");
    }

    private void runConcurrentStress(final int flows, final int perFlow,
                                      final String reportKey) {
        storm.setEnabled(false);
        status.setText("Testing " + flows + " HTTPS flows, " +
            (perFlow / 1024) + " KiB each...");
        Thread supervisor = new Thread(() -> {
            final CountDownLatch finished = new CountDownLatch(flows);
            final AtomicInteger passed = new AtomicInteger(0);
            final AtomicInteger received = new AtomicInteger(0);
            final AtomicInteger errors = new AtomicInteger(0);
            final ConcurrentHashMap<String, AtomicInteger> failureKinds =
                new ConcurrentHashMap<>();
            final ExecutorService pool = Executors.newFixedThreadPool(flows);
            final long start = SystemClock.elapsedRealtime();
            try {
                for (int i = 0; i < flows; i++) {
                    pool.execute(() -> {
                        try {
                            int amount = bulkHttpsProbe(perFlow);
                            if (amount == perFlow) {
                                received.addAndGet(amount);
                                passed.incrementAndGet();
                            } else {
                                errors.incrementAndGet();
                            }
                        } catch (Exception e) {
                            errors.incrementAndGet();
                            String kind = e.getClass().getSimpleName();
                            String detail = e.getMessage();
                            if (detail != null && detail.startsWith("PartialBytes_"))
                                kind += ":" + detail.substring(0, Math.min(48, detail.length()));
                            failureKinds.computeIfAbsent(kind,
                                k -> new AtomicInteger()).incrementAndGet();
                            Log.w("GbVpnStress", "Flow failed: " + kind);
                        } finally {
                            finished.countDown();
                        }
                    });
                }
                boolean allCompleted = finished.await(45, TimeUnit.SECONDS);
                String dns = result("DNS_AAAA", this::udpDnsAaaaProbe);
                String summary = "completed=" + allCompleted +
                    "; passed=" + passed.get() + "/" + flows +
                    "; bytes=" + received.get() +
                    "; failures=" + errors.get() +
                    "; errorKinds=" + failureKinds.toString() +
                    "; " + dns +
                    "; elapsedMs=" + (SystemClock.elapsedRealtime() - start);
                persistResult(reportKey, summary);
                Log.i("GbVpnStress", summary);
                runOnUiThread(() -> {
                    status.setText(summary);
                    storm.setEnabled(true);
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Log.w("GbVpnStress", "Interrupted", e);
                runOnUiThread(() -> {
                    status.setText("Stress INTERRUPTED");
                    storm.setEnabled(true);
                });
            } finally {
                pool.shutdownNow();
            }
        }, "gb-vpn-stress-supervisor");
        supervisor.setDaemon(true);
        supervisor.start();
    }

    /** Fast DNS-only live test; useful for policy changes before lease expiry. */
    private void runDnsOnly() {
        dnsOnly.setEnabled(false);
        Thread worker = new Thread(() -> {
            String result;
            try {
                result = "DNS_EXAMPLE_A_RCODE=" + dnsExampleRcode();
            } catch (Exception error) {
                result = "DNS_EXAMPLE_A_RCODE=FAIL(" +
                    error.getClass().getSimpleName() + ")";
            }
            final String summary = result;
            Log.i("GbVpnDnsLive", summary);
            runOnUiThread(() -> {
                status.setText(summary);
                dnsOnly.setEnabled(true);
            });
        }, "gb-vpn-dns-only-probe");
        worker.setDaemon(true);
        worker.start();
    }

    /** Separate, bounded real-traffic checks. Never runs without an explicit tap. */
    private void runExtendedProbes() {
        advanced.setEnabled(false);
        run.setEnabled(false);
        status.setText("Testing 1 MiB HTTPS DOWN / UP and DNS AAAA...");
        Thread worker = new Thread(() -> {
            long start = SystemClock.elapsedRealtime();
            String resolveSpeed = lookupDiagnostic("speed.cloudflare.com");
            String resolveWeb = lookupDiagnostic("www.cloudflare.com");
            String bulk = result("HTTPS_1MiB", this::bulkHttpsProbe);
            String upload = result("HTTPS_UPLOAD_1MiB", this::uploadHttpsProbe);
            String aaaa = result("DNS_AAAA", this::udpDnsAaaaProbe);
            String aRecordCode;
            try {
                aRecordCode = "DNS_EXAMPLE_A_RCODE=" + dnsExampleRcode();
            } catch (Exception e) {
                aRecordCode = "DNS_EXAMPLE_A_RCODE=FAIL(" +
                    e.getClass().getSimpleName() + ")";
            }
            String summary = resolveSpeed + "; " + resolveWeb + "; " +
                bulk + "; " + upload + "; " + aaaa +
                "; " + aRecordCode + "; elapsedMs=" +
                (SystemClock.elapsedRealtime() - start);
            persistResult("advanced", summary);
            Log.i("GbVpnAdvanced", summary);
            runOnUiThread(() -> {
                status.setText(summary);
                advanced.setEnabled(true);
                run.setEnabled(true);
            });
        }, "gb-vpn-advanced-probe");
        worker.setDaemon(true);
        worker.start();
    }

    private static String lookupDiagnostic(String host) {
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            return "LOOKUP_" + host + "=PASS(" + addresses.length + ")";
        } catch (Exception error) {
            return "LOOKUP_" + host + "=FAIL(" +
                error.getClass().getSimpleName() + ")";
        }
    }

    /** A real streaming TLS download, not merely a successful handshake. */
    private int bulkHttpsProbe() throws Exception {
        return bulkHttpsProbe(1024 * 1024);
    }

    private int bulkHttpsProbe(int expected) throws Exception {
        if (expected <= 0 || expected > 1024 * 1024)
            throw new IllegalArgumentException("Invalid probe size");
        HttpsURLConnection connection = (HttpsURLConnection)
            new URL("https://speed.cloudflare.com/__down?bytes=" + expected)
                .openConnection();
        try {
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            int received = 0;
            try (InputStream input = connection.getInputStream()) {
                byte[] chunk = new byte[8192];
                int n;
                while (received < expected) {
                    try {
                        n = input.read(chunk, 0,
                            Math.min(chunk.length, expected - received));
                    } catch (java.io.IOException error) {
                        throw new java.io.IOException("PartialBytes_" + received +
                            "_of_" + expected, error);
                    }
                    if (n == -1) break;
                    received += n;
                }
            }
            if (received != expected)
                throw new IllegalStateException("PartialDownload_" + received);
            return received;
        } finally {
            connection.disconnect();
        }
    }

    /** Exactly 1 MiB of POST body; fixed length forces streaming TCP writes. */
    private int uploadHttpsProbe() throws Exception {
        final int total = 1024 * 1024;
        HttpsURLConnection connection = (HttpsURLConnection)
            new URL("https://speed.cloudflare.com/__up").openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(20000);
            connection.setFixedLengthStreamingMode(total);
            connection.setRequestProperty("Content-Type", "application/octet-stream");
            byte[] chunk = new byte[8192];
            int written = 0;
            try (OutputStream stream = connection.getOutputStream()) {
                while (written < total) {
                    int count = Math.min(chunk.length, total - written);
                    stream.write(chunk, 0, count);
                    written += count;
                }
                stream.flush();
            }
            if (connection.getResponseCode() != 200)
                throw new IllegalStateException("HTTP_" +
                    connection.getResponseCode());
            return written;
        } finally {
            connection.disconnect();
        }
    }

    /** DNS status of example.com/A: 0=NOERROR, 3=NXDOMAIN. */
    private int dnsExampleRcode() throws Exception {
        ConnectivityManager cm = (ConnectivityManager)
            getSystemService(Context.CONNECTIVITY_SERVICE);
        Network network = cm.getActiveNetwork();
        if (network == null) throw new IllegalStateException("No network");
        LinkProperties links = cm.getLinkProperties(network);
        if (links == null || links.getDnsServers().isEmpty())
            throw new IllegalStateException("No DNS");
        byte[] query = dnsQuery();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(5000);
            socket.connect(new InetSocketAddress(links.getDnsServers().get(0), 53));
            socket.send(new DatagramPacket(query, query.length));
            byte[] data = new byte[1232];
            DatagramPacket response = new DatagramPacket(data, data.length);
            socket.receive(response);
            if (response.getLength() < 12 ||
                data[0] != query[0] || data[1] != query[1] ||
                (data[2] & 0x80) == 0)
                throw new IllegalStateException("DNS reply mismatch");
            return data[3] & 0x0F;
        }
    }

    private int udpDnsAaaaProbe() throws Exception {
        ConnectivityManager cm = (ConnectivityManager)
            getSystemService(Context.CONNECTIVITY_SERVICE);
        Network active = cm.getActiveNetwork();
        if (active == null) throw new IllegalStateException("No network");
        LinkProperties links = cm.getLinkProperties(active);
        if (links == null || links.getDnsServers().isEmpty())
            throw new IllegalStateException("No DNS");
        byte[] query = dnsQuery();
        // RFC 1035 type 28 (AAAA) instead of type 1 (A).
        query[query.length - 4] = 0;
        query[query.length - 3] = 28;
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(5000);
            socket.connect(new InetSocketAddress(links.getDnsServers().get(0), 53));
            socket.send(new DatagramPacket(query, query.length));
            byte[] answerBytes = new byte[1232];
            DatagramPacket answer = new DatagramPacket(
                answerBytes, answerBytes.length);
            socket.receive(answer);
            if (answer.getLength() < 12 || answerBytes[0] != query[0] ||
                answerBytes[1] != query[1] || (answerBytes[2] & 0x80) == 0)
                throw new IllegalStateException("AAAA transaction mismatch");
            return answer.getLength();
        }
    }

    private static String result(String tag, Probe probe) {
        try {
            int bytes = probe.run();
            return tag + (bytes > 0 ? "=PASS(bytes=" + bytes + ")"
                : "=FAIL(no response)");
        } catch (Exception failure) {
            // Disposable diagnostic app: preserve the concrete socket cause
            // without including user data or transmitting any diagnostics.
            Log.w("GbVpnProbeFault", tag + " failed", failure);
            String detail = failure.getMessage();
            if (detail == null) detail = "unknown";
            detail = detail.replace('\n', ' ').replace('\r', ' ');
            if (detail.length() > 100) detail = detail.substring(0, 100);
            return tag + "=FAIL(" + failure.getClass().getSimpleName() +
                ":" + detail + ")";
        }
    }

    private int tcpProbe(String controlledHost) throws Exception {
        String host = controlledHost == null ? "1.1.1.1" : controlledHost;
        // Test app only: numeric addresses avoid conflating DNS with TCP failures.
        if (!host.matches("[0-9a-fA-F:.]{3,45}"))
            throw new IllegalArgumentException("A numeric test endpoint is required");
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, 80), 5000);
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(
                "GET / HTTP/1.1\r\nHost: one.one.one.one\r\nConnection: close\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            return Math.max(0, socket.getInputStream().read(new byte[256]));
        }
    }

    private int udpDnsProbe() throws Exception {
        ConnectivityManager cm = (ConnectivityManager)
            getSystemService(Context.CONNECTIVITY_SERVICE);
        Network active = cm.getActiveNetwork();
        if (active == null) throw new IllegalStateException("No network");
        LinkProperties links = cm.getLinkProperties(active);
        if (links == null || links.getDnsServers().isEmpty())
            throw new IllegalStateException("No DNS");
        InetAddress resolver = links.getDnsServers().get(0);
        byte[] query = dnsQuery();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(5000);
            socket.connect(new InetSocketAddress(resolver, 53));
            socket.send(new DatagramPacket(query, query.length));
            byte[] bytes = new byte[512];
            DatagramPacket answer = new DatagramPacket(bytes, bytes.length);
            socket.receive(answer);
            if (answer.getLength() < 12 || bytes[0] != query[0]
                || bytes[1] != query[1] || (bytes[2] & 0x80) == 0)
                throw new IllegalStateException("DNS transaction mismatch");
            return answer.getLength();
        }
    }

    private static byte[] dnsQuery() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(new byte[]{0x47, 0x42, 0x01, 0, 0, 1, 0, 0, 0, 0, 0, 0});
        for (String label : new String[]{"example", "com"}) {
            byte[] ascii = label.getBytes(StandardCharsets.US_ASCII);
            bytes.write(ascii.length);
            bytes.write(ascii);
        }
        bytes.write(new byte[]{0, 0, 1, 0, 1});
        return bytes.toByteArray();
    }

    private int httpsProbe() throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection)
            new URL("https://www.example.com/").openConnection();
        try {
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setInstanceFollowRedirects(false);
            try (InputStream input = connection.getInputStream()) {
                return Math.max(0, input.read(new byte[256]));
            }
        } finally {
            connection.disconnect();
        }
    }
}
