package kia.app.core.settings;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.Map;
import kia.app.diagnostics.SettingsTransfer;
import org.junit.Test;
import static org.junit.Assert.*;

public class AppSettingsAdasTest {
    private final Context context = new AppSettingsMediaSessionPreferencesTest.TestContext();
    private final SharedPreferences prefs = context.getSharedPreferences("Kia", Context.MODE_PRIVATE);

    @Test public void legacyBackgroundOptInDoesNotStartOrReviveWithoutAnExplicitChoice() {
        assertFalse(AppSettings.adasEnabled(context));
        AppSettings.setAdasEnabled(context, true);
        assertFalse(prefs.getBoolean("adas_enabled", false));
        prefs.edit().putBoolean("adas_enabled", true).apply();
        assertFalse(AppSettings.adasEnabled(context));
        AppSettings.setExpertMode(context, true);
        assertFalse(AppSettings.adasEnabled(context));
        AppSettings.setAdasEnabled(context, true);
        AppSettings.setExpertMode(context, true);
        assertTrue(AppSettings.adasEnabled(context));
        AppSettings.setExpertMode(context, false);
        assertFalse(prefs.getBoolean("adas_enabled", true));
        AppSettings.setExpertMode(context, true);
        assertFalse(AppSettings.adasEnabled(context));
    }

    @Test public void partialAndCompleteImportsRespectExpertChoice() {
        restore(Map.of("adas_enabled", true));
        assertFalse(prefs.getBoolean("adas_enabled", true));
        prefs.edit().putBoolean("adas_enabled", true).apply();
        restore(Map.of("expert_mode", true));
        assertFalse(AppSettings.adasEnabled(context));
        restore(Map.of("expert_mode", true, "adas_enabled", true));
        assertTrue(AppSettings.adasEnabled(context));
        restore(Map.of("expert_mode", false, "adas_enabled", true));
        assertFalse(prefs.getBoolean("adas_enabled", true));
        restore(Map.of("expert_mode", true));
        assertFalse(AppSettings.adasEnabled(context));
    }

    private void restore(Map<String, ?> values) {
        SettingsTransfer.applyValidated(context, SettingsTransfer.validatePreferenceMaps(
                Collections.singletonMap("Kia", values), 55));
    }
}
