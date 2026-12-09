package kia.integration.mvite;

import android.app.BroadcastOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.os.BadParcelableException;
import android.os.Build;
import android.util.JsonReader;
import android.util.JsonToken;

import java.io.IOException;
import java.io.StringReader;

/** Wire contract shared by the publisher's AAR and the standalone Kia service. */
public final class MviteTransport {
    public static final String HOST = "com.sorento.navi";
    public static final String KIA = "kia.app";
    public static final String SERVICE = "kia.app.mvite.service";
    public static final String HOST_PERMISSION = "com.sorento.navi.permission.SEND_MVITE_RELAY";
    public static final String SERVICE_PERMISSION = "kia.app.permission.RELAY_MVITE_TO_KIA";
    public static final String HOST_METADATA = "kia.app.integration.MVITE_RELAY_VERSION";
    public static final String SERVICE_METADATA = "kia.app.integration.MVITE_SERVICE_VERSION";
    public static final String PARTNER_ACTION = "kia.app.action.MVITE_PARTNER_EVENT";
    public static final String SERVICE_ACTION = "kia.app.action.MVITE_SERVICE_EVENT";
    public static final ComponentName SERVICE_RECEIVER =
            new ComponentName(SERVICE, "kia.app.mvite.service.PartnerEventReceiver");
    public static final ComponentName KIA_RECEIVER =
            new ComponentName(KIA, "kia.app.navigation.capture.MvitePartnerRelayReceiver");

    private static final byte[] HOST_CERT = sha256Bytes(
            "6c13e4b9cd1a857092d876a14b30d614a62e0e73ed51cc3d75afe8f3014233e5");
    private static final byte[] KIA_CERT = sha256Bytes(
            "72631978082200032bd33700f86195786e63a5ddb43166d186baa934c0942ca7");

    private MviteTransport() {}

    public static boolean isSigned(PackageManager pm, String name) {
        return (HOST.equals(name) || KIA.equals(name) || SERVICE.equals(name))
                && pm.hasSigningCertificate(name, HOST.equals(name) ? HOST_CERT : KIA_CERT,
                        PackageManager.CERT_INPUT_SHA256);
    }

    public static boolean belongsToPublisher(PackageManager pm, String permission, String owner)
            throws PackageManager.NameNotFoundException {
        PermissionInfo info = pm.getPermissionInfo(permission, 0);
        return owner.equals(info.packageName) && info.getProtection() == PermissionInfo.PROTECTION_SIGNATURE
                && info.getProtectionFlags() == 0;
    }

    public static boolean declaresRelay(PackageManager pm, String name, String marker)
            throws PackageManager.NameNotFoundException {
        ApplicationInfo info = pm.getApplicationInfo(name, PackageManager.GET_META_DATA);
        return info.enabled && info.metaData != null && info.metaData.getInt(marker, 0) >= 1;
    }

    public static boolean receiverReady(PackageManager pm, ComponentName target, String permission)
            throws PackageManager.NameNotFoundException {
        ActivityInfo info = pm.getReceiverInfo(target, 0);
        return info.exported && info.enabled && info.applicationInfo.enabled
                && (info.applicationInfo.flags & ApplicationInfo.FLAG_STOPPED) == 0
                && permission.equals(info.permission);
    }

    public static String navigationPayload(Intent intent) {
        try {
            String payload = intent.getStringExtra("payload");
            return payload != null && payload.length() <= 4096 && isNavigationEvent(payload)
                    ? payload : null;
        } catch (BadParcelableException ignored) {
            return null;
        }
    }

    public static void send(Context context, ComponentName target, String action, String payload) {
        Intent outgoing = new Intent(action).setComponent(target).putExtra("payload", payload);
        if (Build.VERSION.SDK_INT >= 34) {
            BroadcastOptions options = BroadcastOptions.makeBasic();
            options.setShareIdentityEnabled(true);
            context.sendBroadcast(outgoing, null, options.toBundle());
        } else {
            context.sendBroadcast(outgoing);
        }
    }

    private static boolean isNavigationEvent(String payload) {
        try (JsonReader reader = new JsonReader(new StringReader(payload))) {
            reader.beginObject();
            boolean found = false;
            while (reader.hasNext()) {
                if (!"event".equals(reader.nextName())) {
                    reader.skipValue();
                    continue;
                }
                if (found || reader.peek() != JsonToken.STRING || !supported(reader.nextString())) {
                    return false;
                }
                found = true;
            }
            reader.endObject();
            return found && reader.peek() == JsonToken.END_DOCUMENT;
        } catch (IOException | IllegalStateException ignored) {
            return false;
        }
    }

    private static boolean supported(String name) {
        switch (name) {
            case "RouteActive":
            case "Maneuver":
            case "Maneuver.ExitNumber":
            case "Eta.DistanceLeft":
            case "Eta.TimeLeft":
            case "Eta.ArrivalTime":
            case "SpeedLimit":
            case "SpeedLimit.Alarm":
            case "Camera":
                return true;
            default:
                return false;
        }
    }

    private static byte[] sha256Bytes(String hex) {
        byte[] result = new byte[32];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return result;
    }
}
