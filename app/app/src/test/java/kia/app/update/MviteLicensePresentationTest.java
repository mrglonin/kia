package kia.app.update;

import static org.junit.Assert.*;
import org.junit.Test;

public final class MviteLicensePresentationTest {
    @Test public void disconnectedAndChangingNeverShowStaleAdapterId() {
        for (String state : new String[]{"disconnected","changing","usb_unknown","waiting_usb","firmware_update","other"}) {
            String text = MviteLicensePresentation.INSTANCE.text(state,"a1b2");
            assertFalse(text.contains("a1b2"));
            assertFalse(text.startsWith("Лицензия подтверждена"));
        }
    }
    @Test public void onlyPositiveAnswerDisplaysGrant() {
        assertTrue(MviteLicensePresentation.INSTANCE.text("licensed", "123").contains("подтверждена адаптером"));
        assertTrue(MviteLicensePresentation.INSTANCE.text("unlicensed", "123").contains("нет лицензии"));
        assertTrue(MviteLicensePresentation.INSTANCE.text("checking", "123").contains("Проверяем"));
        assertTrue(MviteLicensePresentation.INSTANCE.text("licensed", "123").contains("123"));
        assertTrue(MviteLicensePresentation.INSTANCE.text("no_reply", null).contains("не ответил"));
        assertFalse(MviteLicensePresentation.INSTANCE.text("licensed", null).contains("ID"));
    }
}
