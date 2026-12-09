package kia.app.core.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.Map;
import kia.app.diagnostics.SettingsTransfer;
import org.json.JSONObject;
import org.junit.Test;

public final class AppSettingsNavigationValuesTest {
    @Test
    public void upgradingDiscardsOldCompassFormatAndKeepsFinishCompassChoice() throws Exception {
        Context context = new AppSettingsMediaSessionPreferencesTest.TestContext();
        String oldKey = "compass_kia_navi_format";
        SharedPreferences prefs = context.getSharedPreferences("Kia", Context.MODE_PRIVATE);
        prefs.edit().putInt("schema", 54).putBoolean(oldKey, false)
                .putBoolean("nav_finish_compass_auto", false).apply();

        AppSettings.applyDefaults(context);
        assertFalse(prefs.contains(oldKey));
        assertFalse(AppSettings.navFinishCompassAuto(context));
        JSONObject exported = new JSONObject(SettingsTransfer.exportJson(context))
                .getJSONObject("preferences").getJSONObject("Kia");
        assertFalse(exported.has(oldKey));
        assertFalse(exported.getBoolean("nav_finish_compass_auto"));
    }

    @Test
    public void oldBackupDropsOnlyTheRetiredCompassChoice() {
        Context target = new AppSettingsMediaSessionPreferencesTest.TestContext();
        String oldKey = "compass_kia_navi_format";
        Map<String, ?> oldValues = Map.of(oldKey, false, "nav_finish_compass_auto", true);
        SettingsTransfer.applyValidated(target, SettingsTransfer.validatePreferenceMaps(
                Collections.singletonMap("Kia", oldValues), 55));
        assertTrue(AppSettings.navFinishCompassAuto(target));
        assertFalse(target.getSharedPreferences("Kia", Context.MODE_PRIVATE).contains(oldKey));

        SettingsTransfer.ValidatedImport obsoleteOnly = SettingsTransfer.validatePreferenceMaps(
                Collections.singletonMap("Kia", Collections.singletonMap(oldKey, true)), 55);
        assertEquals(0, obsoleteOnly.entries);
        SettingsTransfer.applyValidated(target, obsoleteOnly);
        assertTrue(AppSettings.navFinishCompassAuto(target));
    }

    @Test
    public void microDistanceSupportsLegacyAndExpandedChoices() {
        int[] supported = {100, 150, 200, 250, 300, 400, 500};
        for (int value : supported) {
            assertEquals(value, AppSettings.normalizeNavMicroMaxDistanceMeters(value));
        }
    }

    @Test
    public void microDistanceClampsAndRoundsToSupportedChoice() {
        assertEquals(100, AppSettings.normalizeNavMicroMaxDistanceMeters(0));
        assertEquals(150, AppSettings.normalizeNavMicroMaxDistanceMeters(101));
        assertEquals(250, AppSettings.normalizeNavMicroMaxDistanceMeters(201));
        assertEquals(400, AppSettings.normalizeNavMicroMaxDistanceMeters(301));
        assertEquals(500, AppSettings.normalizeNavMicroMaxDistanceMeters(501));
    }

    @Test
    public void mainRevealDistanceUsesOneHundredMeterChoices() {
        int[] supported = {100, 200, 300, 400, 500};
        for (int value : supported) {
            assertEquals(value, AppSettings.normalizeNavMainRevealDistanceMeters(value));
        }
        assertEquals(100, AppSettings.normalizeNavMainRevealDistanceMeters(0));
        assertEquals(200, AppSettings.normalizeNavMainRevealDistanceMeters(101));
        assertEquals(500, AppSettings.normalizeNavMainRevealDistanceMeters(501));
    }
}
