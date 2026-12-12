package kia.app.core.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Collections;
import java.util.Map;
import kia.app.diagnostics.SettingsTransfer;
import kia.app.navigation.domain.NavigationOutputMode;
import org.json.JSONObject;
import org.junit.Test;

public final class AppSettingsNavigationValuesTest {
    @Test
    public void mviteHidesFinishModesAndKeepsOutputChoiceForOtherSources() {
        Context context = new AppSettingsMediaSessionPreferencesTest.TestContext();
        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_YANDEX);
        AppSettings.setNavOutputMode(context, NavigationOutputMode.FINISH_DIRECTION);
        AppSettings.setNavFinishCompassAuto(context, true);

        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_MVITE);
        assertFalse(AppSettings.navFinishDirectionAvailable(context));
        assertEquals(NavigationOutputMode.NORMAL, AppSettings.navOutputMode(context));
        assertFalse(AppSettings.navFinishCompassAuto(context));

        AppSettings.setNavOutputMode(context, NavigationOutputMode.TBT);
        AppSettings.setNavOutputMode(context, NavigationOutputMode.FINISH_DIRECTION);
        AppSettings.setNavFinishCompassAuto(context, false);
        assertEquals(NavigationOutputMode.TBT, AppSettings.navOutputMode(context));

        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_YANDEX);
        assertTrue(AppSettings.navFinishDirectionAvailable(context));
        assertEquals(NavigationOutputMode.FINISH_DIRECTION, AppSettings.navOutputMode(context));
        assertTrue(AppSettings.navFinishCompassAuto(context));

        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_MVITE);
        assertEquals(NavigationOutputMode.TBT, AppSettings.navOutputMode(context));
    }

    @Test
    public void retiredYandexSourceBecomesYnkAndFinishArrowKeepsItsDistance() {
        Context context = new AppSettingsMediaSessionPreferencesTest.TestContext();
        assertTrue("новая установка", AppSettings.ynkProfile(context));
        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_YANDEX);
        assertEquals(AppSettings.NAV_SOURCE_MVITE, AppSettings.navSourceMode(context));
        assertTrue(AppSettings.ynkProfile(context));
        assertFalse(AppSettings.mviteProfile(context));
        assertEquals("YNK", AppSettings.navSourceLabel(context));

        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_MVITE);
        assertTrue(AppSettings.mviteProfile(context));
        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_2GIS);
        assertFalse(AppSettings.ynkProfile(context));

        assertEquals(300, AppSettings.navFinishCompassMeters(context));
        AppSettings.setNavFinishCompassMeters(context, 2000);
        AppSettings.setNavFinishCompassMeters(context, 777);
        assertEquals(2000, AppSettings.navFinishCompassMeters(context));
    }

    @Test
    public void importingMviteWithSavedFinishModesKeepsTheirPreferenceButDisablesTheirEffect() {
        Context context = new AppSettingsMediaSessionPreferencesTest.TestContext();
        Map<String, ?> saved = Map.of(
                "nav_source_mode", AppSettings.NAV_SOURCE_MVITE,
                "nav_output_mode", NavigationOutputMode.FINISH_DIRECTION,
                "nav_mvite_output_mode", NavigationOutputMode.FINISH_DIRECTION,
                "nav_finish_compass_auto", true);
        SettingsTransfer.applyValidated(context, SettingsTransfer.validatePreferenceMaps(
                Collections.singletonMap("Kia", saved), 55));
        assertEquals(NavigationOutputMode.NORMAL, AppSettings.navOutputMode(context));
        assertFalse(AppSettings.navFinishCompassAuto(context));

        AppSettings.setNavSourceMode(context, AppSettings.NAV_SOURCE_2GIS);
        assertEquals(NavigationOutputMode.FINISH_DIRECTION, AppSettings.navOutputMode(context));
        assertTrue(AppSettings.navFinishCompassAuto(context));
    }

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
