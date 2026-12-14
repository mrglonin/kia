package kia.app.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

public final class SettingsTransferTest {
    private static final int CURRENT_SCHEMA = 57;

    @Test
    public void oldRctaStyleMapsToArrowsAndModernSelectionSurvivesImport() {
        for (int style : new int[]{0, 1, 2, 3, 99}) {
            Map<String, Object> app = new LinkedHashMap<>();
            app.put("schema", 55);
            app.put("rcta_style", style);
            SettingsTransfer.ValidatedImport result = SettingsTransfer.validatePreferenceMaps(files(app, null), CURRENT_SCHEMA);
            assertEquals(style == 3 ? 3 : 2, result.files.get("Kia").get("rcta_style"));
            assertEquals(style == 3 ? 3 : 2, kia.app.core.settings.AppSettings.normalizeRctaStyle(style));
        }
        assertInvalidAppValue("rcta_style", "1");
    }

    @Test
    public void speedLimitModeTransfersBothChoicesAndRequiresBoolean() {
        for (boolean routeOnly : new boolean[]{false, true}) {
            Map<String, Object> app = new LinkedHashMap<>();
            app.put("nav_speed_limit_route_only", routeOnly);
            SettingsTransfer.ValidatedImport result = SettingsTransfer.validatePreferenceMaps(
                    files(app, null), CURRENT_SCHEMA);
            assertEquals(app, result.files.get("Kia"));
        }
        assertInvalidAppValue("nav_speed_limit_route_only", "true");
        assertInvalidAppValue("nav_speed_limit_route_only", 1);
    }

    @Test
    public void speedLimitRepeatTransfersIndependentlyFromRouteModeAndRequiresBoolean() {
        for (boolean routeOnly : new boolean[]{false, true}) {
            for (boolean repeatEnabled : new boolean[]{false, true}) {
                Map<String, Object> app = new LinkedHashMap<>();
                app.put("nav_speed_limit_route_only", routeOnly);
                app.put("nav_speed_limit_repeat_enabled", repeatEnabled);
                SettingsTransfer.ValidatedImport result = SettingsTransfer.validatePreferenceMaps(
                        files(app, null), CURRENT_SCHEMA);
                assertEquals(app, result.files.get("Kia"));
            }
        }
        assertInvalidAppValue("nav_speed_limit_repeat_enabled", "true");
        assertInvalidAppValue("nav_speed_limit_repeat_enabled", 1);
    }

    @Test
    public void independentAlertLevelsTransferWithoutTurningAnythingOn() {
        Map<String, Object> prefs = new LinkedHashMap<>();
        prefs.put("rcta_volume_percent", 225);
        prefs.put("sunroof_volume_percent", 75);
        assertEquals(prefs, SettingsTransfer.validatePreferenceMaps(files(prefs, null), CURRENT_SCHEMA).files.get("Kia"));
        assertInvalidAppValue("rcta_volume_percent", "225");
        assertInvalidAppValue("rcta_volume_percent", 301);
        assertInvalidAppValue("sunroof_volume_percent", 24);
    }

    @Test
    public void sunroofPreferencesRoundTripWithIndependentSoundFlags() {
        Map<String, Object> app = new LinkedHashMap<>();
        app.put("sunroof_overlay", true);
        app.put("sunroof_parking_warning", true);
        app.put("sunroof_sound", false);
        app.put("sunroof_transition_sound", true);
        SettingsTransfer.ValidatedImport result = SettingsTransfer.validatePreferenceMaps(
                files(app, null), CURRENT_SCHEMA);
        assertEquals(app, result.files.get("Kia"));
        assertInvalidAppValue("sunroof_overlay", "true");
    }

    @Test
    public void oldBackupsCannotDisableStartup() {
        Map<String, Object> app = new LinkedHashMap<>();
        app.put("auto_start", false);
        app.put("media_tab_visible", false);
        app.put("expert_mode", true);
        SettingsTransfer.ValidatedImport result = SettingsTransfer.validatePreferenceMaps(files(app, null), CURRENT_SCHEMA);
        assertFalse(result.files.get("Kia").containsKey("auto_start"));
        assertFalse(result.files.get("Kia").containsKey("media_tab_visible"));
        assertEquals(Boolean.TRUE, result.files.get("Kia").get("expert_mode"));
        assertInvalidAppValue("auto_start", "false");
    }

    @Test
    public void validDocumentProducesTypedPlanAndSkipsRuntimeMarkers() {
        Map<String, Object> app = new LinkedHashMap<>();
        app.put("schema", CURRENT_SCHEMA);
        app.put("last_update_check_at", 1234L);
        app.put("expert_mode", true);
        app.put("nav_main_reveal_distance_meters", 300);
        app.put("media_preferred_session_package", "ru.yandex.music");
        app.put("media_blocked_session_packages",
                new LinkedHashSet<>(Arrays.asList("com.example.player", "ru.example.radio")));

        Map<String, Object> radio = new LinkedHashMap<>();
        radio.put("station_FM_101.7", "Наше радио");
        radio.put("origin_FM_101.7", "manual");

        SettingsTransfer.ValidatedImport result = SettingsTransfer.validatePreferenceMaps(
                files(app, radio), CURRENT_SCHEMA);

        assertEquals(6, result.entries);
        assertEquals(2, result.files.size());
        assertFalse(result.files.get("Kia").containsKey("schema"));
        assertFalse(result.files.get("Kia").containsKey("last_update_check_at"));
        assertEquals(Boolean.TRUE, result.files.get("Kia").get("expert_mode"));
        assertEquals(300, result.files.get("Kia").get("nav_main_reveal_distance_meters"));
        assertTrue(result.files.get("Kia").get("media_blocked_session_packages")
                instanceof java.util.Set);
    }

    @Test
    public void schemaMustBeIntegerAndNotNewerThanRunningApp() {
        Map<String, Object> wrongType = new LinkedHashMap<>();
        wrongType.put("schema", "51");
        wrongType.put("expert_mode", true);
        assertThrows(IllegalArgumentException.class,
                () -> SettingsTransfer.validatePreferenceMaps(
                        files(wrongType, null), CURRENT_SCHEMA));

        Map<String, Object> future = new LinkedHashMap<>();
        future.put("schema", CURRENT_SCHEMA + 1);
        future.put("expert_mode", true);
        assertThrows(IllegalArgumentException.class,
                () -> SettingsTransfer.validatePreferenceMaps(
                        files(future, null), CURRENT_SCHEMA));
    }

    @Test
    public void exactPreferenceTypesAreRequired() {
        assertInvalidAppValue("expert_mode", "true");
        assertInvalidAppValue("nav_main_reveal_distance_meters", "300");
        assertInvalidAppValue("nav_main_reveal_distance_meters", 300.0d);
        assertInvalidAppValue("media_preferred_session_package", 42);
        assertInvalidAppValue("media_blocked_session_packages",
                Arrays.asList("com.example.player", 42));
    }

    @Test
    public void unknownKeysAndPreferenceFilesAreRejectedBeforePlanCreation() {
        assertInvalidAppValue("unknown_setting", true);

        Map<String, Map<String, ?>> unknownFile = new LinkedHashMap<>();
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("enabled", true);
        unknownFile.put("unexpected", values);
        assertThrows(IllegalArgumentException.class,
                () -> SettingsTransfer.validatePreferenceMaps(
                        unknownFile, CURRENT_SCHEMA));
    }

    @Test
    public void radioKeysAndOriginValuesAreWhitelisted() {
        Map<String, Object> invalidKey = new LinkedHashMap<>();
        invalidKey.put("station_DAB_101.7", "Station");
        assertThrows(IllegalArgumentException.class,
                () -> SettingsTransfer.validatePreferenceMaps(
                        files(null, invalidKey), CURRENT_SCHEMA));

        Map<String, Object> invalidOrigin = new LinkedHashMap<>();
        invalidOrigin.put("origin_FM_101.7", "remote");
        assertThrows(IllegalArgumentException.class,
                () -> SettingsTransfer.validatePreferenceMaps(
                        files(null, invalidOrigin), CURRENT_SCHEMA));
    }

    @Test
    public void invalidLaterEntryCannotReturnPartiallyValidatedPlan() {
        Map<String, Object> app = new LinkedHashMap<>();
        app.put("expert_mode", true);
        app.put("nav_main_reveal_distance_meters", "broken");

        assertThrows(IllegalArgumentException.class,
                () -> SettingsTransfer.validatePreferenceMaps(
                        files(app, null), CURRENT_SCHEMA));
        assertEquals(Boolean.TRUE, app.get("expert_mode"));
        assertEquals("broken", app.get("nav_main_reveal_distance_meters"));
    }

    private static void assertInvalidAppValue(String key, Object value) {
        Map<String, Object> app = new LinkedHashMap<>();
        app.put(key, value);
        assertThrows(IllegalArgumentException.class,
                () -> SettingsTransfer.validatePreferenceMaps(
                        files(app, null), CURRENT_SCHEMA));
    }

    @Test
    public void tpmsMasterGovernsBothOutputsForEveryLegacyBackup() {
        for (boolean master : new boolean[]{false, true}) {
            for (boolean oldSound : new boolean[]{false, true}) {
                Map<String, Object> values = new LinkedHashMap<>();
                values.put("tpms_alerts", master);
                values.put("tpms_sound_alerts", oldSound);
                SettingsTransfer.ValidatedImport plan = SettingsTransfer.validatePreferenceMaps(files(values, null), CURRENT_SCHEMA);
                assertEquals(1, plan.entries);
                assertEquals(master, plan.files.get("Kia").get("tpms_alerts"));
                assertFalse(plan.files.get("Kia").containsKey("tpms_sound_alerts"));
            }
        }
        Map<String, Object> soundOnly = new LinkedHashMap<>();
        soundOnly.put("tpms_sound_alerts", false);
        assertEquals(0, SettingsTransfer.validatePreferenceMaps(files(soundOnly, null), CURRENT_SCHEMA).entries);
        soundOnly.put("tpms_sound_alerts", "false");
        assertThrows(IllegalArgumentException.class, () -> SettingsTransfer.validatePreferenceMaps(files(soundOnly, null), CURRENT_SCHEMA));
    }

    private static Map<String, Map<String, ?>> files(
            Map<String, Object> app, Map<String, Object> radio) {
        Map<String, Map<String, ?>> files = new LinkedHashMap<>();
        if (app != null) files.put("Kia", app);
        if (radio != null) files.put("kia_radio_stations", radio);
        return files;
    }
}
