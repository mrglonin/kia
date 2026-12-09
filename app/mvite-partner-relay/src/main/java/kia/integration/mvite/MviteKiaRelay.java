package kia.integration.mvite;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Process;

/** Called inside the publisher's existing receiver after it accepts a native navigation event. */
public final class MviteKiaRelay {
    private MviteKiaRelay() {}

    /** Returns true once the dispatch request has been submitted to Android. */
    public static boolean forward(Context context, Intent receivedIntent) {
        if (context == null || receivedIntent == null
                || !"ssa.labs.monjaro.YN_HOOK".equals(receivedIntent.getAction())) {
            return false;
        }
        if (!MviteTransport.HOST.equals(context.getPackageName())
                || context.getApplicationInfo().uid != Process.myUid()) return false;
        ComponentName endpoint = receivedIntent.getComponent();
        if (!MviteTransport.HOST.equals(receivedIntent.getPackage())
                && (endpoint == null || !MviteTransport.HOST.equals(endpoint.getPackageName()))) return false;

        PackageManager pm = context.getPackageManager();
        try {
            if (!MviteTransport.isSigned(pm, MviteTransport.HOST)
                    || !MviteTransport.isSigned(pm, MviteTransport.SERVICE)
                    || !MviteTransport.declaresRelay(pm, MviteTransport.SERVICE, MviteTransport.SERVICE_METADATA)
                    || !MviteTransport.receiverReady(pm, MviteTransport.SERVICE_RECEIVER, MviteTransport.HOST_PERMISSION)
                    || context.checkSelfPermission(MviteTransport.HOST_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            String payload = MviteTransport.navigationPayload(receivedIntent);
            if (payload == null) return false;
            MviteTransport.send(context, MviteTransport.SERVICE_RECEIVER, MviteTransport.PARTNER_ACTION, payload);
            return true;
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return false;
        }
    }
}
