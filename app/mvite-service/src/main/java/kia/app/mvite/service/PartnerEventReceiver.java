package kia.app.mvite.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import kia.integration.mvite.MviteTransport;

public final class PartnerEventReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !MviteTransport.PARTNER_ACTION.equals(intent.getAction())
                || !MviteTransport.SERVICE_RECEIVER.equals(intent.getComponent())) return;

        PackageManager pm = context.getPackageManager();
        try {
            if (!readyPartner(pm) || !readyKia(pm)) return;
            if (Build.VERSION.SDK_INT >= 34
                    && (!MviteTransport.HOST.equals(getSentFromPackage())
                        || getSentFromUid() != pm.getPackageUid(MviteTransport.HOST, 0))) return;

            String payload = MviteTransport.navigationPayload(intent);
            if (payload != null) {
                MviteTransport.send(context, MviteTransport.KIA_RECEIVER, MviteTransport.SERVICE_ACTION, payload);
                ServiceHealthProvider.recordForward(context);
            }
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            // Package updates can race the system's delivery.
        }
    }

    static boolean readyPartner(PackageManager pm) throws PackageManager.NameNotFoundException {
        return MviteTransport.isSigned(pm, MviteTransport.HOST)
                && MviteTransport.declaresRelay(pm, MviteTransport.HOST, MviteTransport.HOST_METADATA)
                && MviteTransport.belongsToPublisher(pm, MviteTransport.HOST_PERMISSION, MviteTransport.HOST)
                && pm.checkPermission(MviteTransport.HOST_PERMISSION, MviteTransport.HOST)
                    == PackageManager.PERMISSION_GRANTED;
    }

    static boolean readyKia(PackageManager pm) throws PackageManager.NameNotFoundException {
        return MviteTransport.isSigned(pm, MviteTransport.SERVICE)
                && MviteTransport.isSigned(pm, MviteTransport.KIA)
                && MviteTransport.belongsToPublisher(pm, MviteTransport.SERVICE_PERMISSION, MviteTransport.KIA)
                && pm.checkPermission(MviteTransport.SERVICE_PERMISSION, MviteTransport.SERVICE)
                    == PackageManager.PERMISSION_GRANTED
                && MviteTransport.receiverReady(pm, MviteTransport.KIA_RECEIVER, MviteTransport.SERVICE_PERMISSION);
    }
}
