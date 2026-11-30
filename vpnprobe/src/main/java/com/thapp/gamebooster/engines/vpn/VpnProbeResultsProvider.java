package com.thapp.gamebooster.engines.vpn;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;
import java.util.Arrays;
import java.util.Set;

/**
 * Disposable lab only. Exposes whitelisted VPN test outcomes to the
 * same-signature Gamebooster app, never private user data or arbitrary files.
 * The framework also enforces a signature-only READ permission.
 */
public final class VpnProbeResultsProvider extends ContentProvider {
    private static final String APP = "com.thapp.gamebooster";
    private static final Set<String> KEYS = new java.util.HashSet<>(Arrays.asList(
        "result", "advanced", "http3", "stress",
        "stress2", "stress4", "stress8small", "udp_echo"
    ));

    @Override public boolean onCreate() { return true; }

    private Context context() {
        Context context = getContext();
        if (context == null) throw new SecurityException("No probe context");
        return context;
    }

    private void requireTrustedCaller() {
        final Context ctx = context();
        final int callingUid = Binder.getCallingUid();
        if (callingUid == Process.myUid()) {
            throw new SecurityException("Use cross-package lab reader");
        }
        final PackageManager pm = ctx.getPackageManager();
        final String[] packages = pm.getPackagesForUid(callingUid);
        if (packages == null || !Arrays.asList(packages).contains(APP) ||
            pm.checkSignatures(ctx.getPackageName(), APP) !=
                PackageManager.SIGNATURE_MATCH) {
            throw new SecurityException("VPN probe results are lab-private");
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        requireTrustedCaller();
        final String authority = context().getPackageName() + ".results";
        if (!authority.equals(uri.getAuthority()) ||
            uri.getPathSegments().size() != 1) {
            throw new SecurityException("Invalid probe URI");
        }
        final String key = uri.getLastPathSegment();
        if (!KEYS.contains(key)) throw new SecurityException("Unknown probe key");
        final SharedPreferences prefs = context().getSharedPreferences(
            "gb_vpn_probe_results", Context.MODE_PRIVATE);
        final String timestampKey = key.equals("result") ?
            "finishedElapsedMs" : key + "_completedElapsedMs";
        final MatrixCursor cursor = new MatrixCursor(
            new String[] {"value", "completedAt"});
        cursor.addRow(new Object[] {
            prefs.getString(key, null),
            prefs.contains(timestampKey) ? prefs.getLong(timestampKey, 0L) : null
        });
        return cursor;
    }

    @Override public String getType(Uri uri) {
        requireTrustedCaller();
        return "vnd.android.cursor.item/vnd.gamebooster.vpnprobe";
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new SecurityException("Read-only provider");
    }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new SecurityException("Read-only provider");
    }
    @Override public int update(Uri uri, ContentValues values, String selection,
                                String[] selectionArgs) {
        throw new SecurityException("Read-only provider");
    }
}
