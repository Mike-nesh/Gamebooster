package com.thapp.gamebooster.engines.vpn;

import android.app.Activity;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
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

        status = new TextView(this);
        status.setText("No probe run yet.");
        status.setTextSize(16);

        root.addView(title, fullWidth());
        root.addView(info, fullWidth());
        root.addView(run, fullWidth());
        root.addView(status, fullWidth());
        setContentView(root);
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
        run.setEnabled(false);
        status.setText("Probing... (max about 15 seconds)");
        Thread worker = new Thread(() -> {
            long start = SystemClock.elapsedRealtime();
            String tcp = result("TCP80", this::tcpProbe);
            String udp = result("UDP_DNS53", this::udpDnsProbe);
            String tls = result("HTTPS443", this::httpsProbe);
            String summary = tcp + "; " + udp + "; " + tls
                + "; elapsedMs=" + (SystemClock.elapsedRealtime() - start);
            Log.i("GbVpnProbe", summary);
            runOnUiThread(() -> {
                status.setText(summary);
                run.setEnabled(true);
            });
        }, "gb-vpn-test-probe");
        worker.setDaemon(true);
        worker.start();
    }

    private static String result(String tag, Probe probe) {
        try {
            int bytes = probe.run();
            return tag + (bytes > 0 ? "=PASS(bytes=" + bytes + ")"
                : "=FAIL(no response)");
        } catch (Exception failure) {
            return tag + "=FAIL(" + failure.getClass().getSimpleName() + ")";
        }
    }

    private int tcpProbe() throws Exception {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("1.1.1.1", 80), 5000);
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
