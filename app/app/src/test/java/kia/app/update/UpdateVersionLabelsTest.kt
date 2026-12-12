package kia.app.update

import org.junit.Assert.*
import org.junit.Test

class UpdateVersionLabelsTest {
    @Test fun ynkIsRecognisedBySignerAndVersionRange() {
        assertTrue(UpdateVersionLabels.isYnk(UpdateVersionLabels.YNK_SIGNER, 800_010_300L))
        assertFalse(UpdateVersionLabels.isYnk(UpdateVersionLabels.YNK_SIGNER, 71_011_062L))
        assertFalse(UpdateVersionLabels.isYnk("00", 800_010_300L))
        assertFalse(UpdateVersionLabels.isYnk(null, 800_010_300L))
    }
}
