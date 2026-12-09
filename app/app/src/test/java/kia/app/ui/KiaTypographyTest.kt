package kia.app.ui

import org.junit.Assert.*
import org.junit.Test

class KiaTypographyTest {
    @Test fun separatesRolesInBothLayouts() {
        for (compact in listOf(false, true)) {
            val roles = KiaTextRole.entries.associateWith { it.sp(compact) }
            assertTrue(roles.getValue(KiaTextRole.SECTION) >= roles.getValue(KiaTextRole.SUBSECTION) + 4)
            assertTrue(roles.getValue(KiaTextRole.SUBSECTION) >= roles.getValue(KiaTextRole.CARD) + 4)
            assertTrue(roles.getValue(KiaTextRole.CARD) >= roles.getValue(KiaTextRole.BODY) + 2)
            assertTrue(roles.getValue(KiaTextRole.CARD) >= roles.getValue(KiaTextRole.CAPTION) + 3)
            assertTrue(roles.getValue(KiaTextRole.CAPTION) >= 13)
        }
        assertTrue(KiaTextRole.SECTION.weight > KiaTextRole.SUBSECTION.weight)
        assertTrue(KiaTextRole.SUBSECTION.weight > KiaTextRole.CARD.weight)
        assertTrue(KiaTextRole.CARD.weight > KiaTextRole.BODY.weight)
    }
    @Test fun marksActualHeadingsForScreenReaders() {
        assertEquals(setOf(KiaTextRole.SECTION, KiaTextRole.SUBSECTION), KiaTextRole.entries.filter { it.heading }.toSet())
    }
}
