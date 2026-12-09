package kia.app.update;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class MviteLicensePresentationTest {
    @Test
    public void disconnectedAdapterIgnoresPreviousStatus() {
        for (Boolean previous : new Boolean[] {null, true, false}) {
            assertEquals("MVite доступен без адаптера",
                    MviteLicensePresentation.title(false, previous));
        }
    }

    @Test
    public void connectedAdapterShowsItsCurrentStatus() {
        assertEquals("Лицензия MVite не подтверждена", MviteLicensePresentation.title(true, null));
        assertEquals("Лицензия MVite есть", MviteLicensePresentation.title(true, true));
        assertEquals("Лицензии MVite нет", MviteLicensePresentation.title(true, false));
    }
}
