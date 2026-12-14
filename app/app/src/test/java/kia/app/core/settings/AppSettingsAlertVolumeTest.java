package kia.app.core.settings;

import android.content.Context;
import android.content.SharedPreferences;
import org.junit.Test;

import static org.junit.Assert.*;

public class AppSettingsAlertVolumeTest {
    private final Context context = new AppSettingsMediaSessionPreferencesTest.TestContext();

    @Test public void originalsDefaultToUnityAndChangesDoNotToggleWarnings() {
        AppSettings.setRctaSoundEnabled(context, false);
        AppSettings.setSunroofSoundEnabled(context, false);
        AppSettings.setSunroofTransitionSoundEnabled(context, false);
        assertEquals(100, AppSettings.rctaVolumePercent(context));
        assertEquals(100, AppSettings.sunroofVolumePercent(context));
        AppSettings.setRctaVolumePercent(context, 70);
        assertEquals(100, AppSettings.sunroofVolumePercent(context));
        AppSettings.setSunroofVolumePercent(context, 220);
        assertEquals(70, AppSettings.rctaVolumePercent(context));
        assertEquals(220, AppSettings.sunroofVolumePercent(context));
        assertFalse(AppSettings.rctaSoundEnabled(context));
        assertFalse(AppSettings.sunroofSoundEnabled(context));
        assertFalse(AppSettings.sunroofTransitionSoundEnabled(context));
    }

    @Test public void writesAndOutOfRangePreferencesAreBoundedOnBothChannels() {
        SharedPreferences prefs = context.getSharedPreferences("Kia", Context.MODE_PRIVATE);
        AppSettings.setRctaVolumePercent(context, -1);
        AppSettings.setSunroofVolumePercent(context, Integer.MAX_VALUE);
        assertEquals(25, prefs.getInt("rcta_volume_percent", -1));
        assertEquals(300, prefs.getInt("sunroof_volume_percent", -1));
        prefs.edit().putInt("rcta_volume_percent", 301)
                .putInt("sunroof_volume_percent", 0).apply();
        assertEquals(300, AppSettings.rctaVolumePercent(context));
        assertEquals(25, AppSettings.sunroofVolumePercent(context));
    }
}
