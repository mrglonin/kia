package kia.app.mvite.service;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import kia.integration.mvite.MviteTransport;

/** A query reaches the service process even if it wasn't already running. */
public final class ServiceHealthProvider extends ContentProvider {
    private static final Uri HEALTH = Uri.parse("content://kia.app.mvite.service.status/health");
    private static final String LAST_FORWARD = "last_forward_ms";
    private static final String PREFS = "service_health";
    private static final String[] COLUMNS = {"healthy", LAST_FORWARD, "partner_ready"};

    @Override public boolean onCreate() { return true; }

    static void recordForward(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(LAST_FORWARD, System.currentTimeMillis()).apply();
    }

    private void checkCallerAndUri(Uri uri) {
        PackageManager pm = getContext().getPackageManager();
        try {
            if (!MviteTransport.KIA.equals(getCallingPackage())
                    || Binder.getCallingUid() != pm.getPackageUid(MviteTransport.KIA, 0)
                    || !MviteTransport.isSigned(pm, MviteTransport.KIA)
                    || !MviteTransport.belongsToPublisher(pm, MviteTransport.SERVICE_PERMISSION, MviteTransport.KIA)
                    || pm.checkPermission(MviteTransport.SERVICE_PERMISSION, MviteTransport.KIA)
                        != PackageManager.PERMISSION_GRANTED) {
                throw new SecurityException("Caller is not Kia");
            }
        } catch (PackageManager.NameNotFoundException unavailable) {
            throw new SecurityException("Kia identity unavailable");
        }
        if (!HEALTH.equals(uri)) throw new IllegalArgumentException("Unknown health URI");
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        checkCallerAndUri(uri);
        if (selection != null || selectionArgs != null || sortOrder != null) {
            throw new IllegalArgumentException("Health does not accept filters");
        }
        Context context = getContext();
        long lastForward = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(LAST_FORWARD, 0L);
        boolean partnerReady;
        try {
            partnerReady = PartnerEventReceiver.readyPartner(context.getPackageManager());
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            partnerReady = false;
        }
        String[] columns = projection == null ? COLUMNS : projection;
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            switch (columns[i]) {
                case "healthy": values[i] = 1; break;
                case LAST_FORWARD: values[i] = lastForward; break;
                case "partner_ready": values[i] = partnerReady ? 1 : 0; break;
                default: throw new IllegalArgumentException("Unknown health column");
            }
        }
        MatrixCursor result = new MatrixCursor(columns, 1);
        result.addRow(values);
        return result;
    }

    @Override public String getType(Uri uri) {
        checkCallerAndUri(uri);
        return "vnd.android.cursor.item/vnd.kia.app.mvite.health";
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only health");
    }
    @Override public int bulkInsert(Uri uri, ContentValues[] values) {
        throw new UnsupportedOperationException("Read-only health");
    }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException("Read-only health");
    }
    @Override public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException("Read-only health");
    }
}
