package kia.app.update

import org.junit.Assert.*
import org.junit.Test

class VersionNotificationTest {
    private val both = NotificationOffers("395", "7.11")
    private val kia = NotificationOffers("395", null)
    private val core = NotificationOffers(null, "7.11")

    @Test fun dismissingOneOfferOnlyChangesTheVisibleComposition() {
        assertEquals(NotificationOffers.Delivery.QUIET_REPLACE, core.delivery(both.token, false, false) { true })
        assertEquals(NotificationOffers.Delivery.QUIET_REPLACE, kia.delivery(both.token, false, false) { true })
        assertEquals(NotificationOffers.Delivery.CANCEL, NotificationOffers(null,null).delivery(kia.token, false, false) { true })
    }
    @Test fun closedTrayDoesNotReappearForRememberedVersion() {
        assertEquals(NotificationOffers.Delivery.KEEP, kia.delivery("", false, false) { false })
        assertEquals(NotificationOffers.Delivery.KEEP, kia.delivery(kia.token, false, false) { true })
        assertEquals(NotificationOffers.Delivery.ANNOUNCE, NotificationOffers("396",null).delivery(kia.token, false, true) { false })
    }
    @Test fun noDuplicateWhileSecondCatalogChecksAndNoTokenCollision() {
        assertEquals(NotificationOffers.Delivery.KEEP, core.delivery(both.token, true, true) { true })
        assertNotEquals(NotificationOffers("a/b","c").token,NotificationOffers("a","b/c").token)
        assertNotEquals(NotificationOffers(null,"2").token,NotificationOffers("2",null).token)
    }
}
