package kia.app.mvite.service;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class ServiceStatusActivity extends Activity {
    private TextView partnerStatus;
    private TextView kiaStatus;

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        if (getIntent().getBooleanExtra("kia.app.mvite.service.ACTIVATE", false)) {
            finish();
            return;
        }
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padding, padding, padding, padding);
        TextView intro = new TextView(this);
        intro.setText(R.string.description);
        intro.setTextSize(18);
        content.addView(intro);
        partnerStatus = new TextView(this);
        partnerStatus.setPadding(0, padding, 0, 0);
        content.addView(partnerStatus);
        kiaStatus = new TextView(this);
        kiaStatus.setPadding(0, padding / 2, 0, 0);
        content.addView(kiaStatus);
        scroll.addView(content);
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        if (partnerStatus == null) return;
        boolean partnerReady = false;
        boolean kiaReady = false;
        PackageManager pm = getPackageManager();
        try {
            partnerReady = PartnerEventReceiver.readyPartner(pm);
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            // The author package may be absent or in the middle of an update.
        }
        try {
            kiaReady = PartnerEventReceiver.readyKia(pm);
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            // Kia can be installed before or after the service.
        }
        partnerStatus.setText(partnerReady ? R.string.partner_ready : R.string.partner_missing);
        kiaStatus.setText(kiaReady ? R.string.kia_ready : R.string.kia_missing);
    }
}
