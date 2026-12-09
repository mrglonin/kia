package kia.app.update

import kia.app.core.model.UpdateState
import org.junit.Assert.*
import org.junit.Test

class UpdateOffersTest {
    private fun state(app: Int, nav: String, fingerprint: String) = UpdateState.empty()
        .withApp("", "kia_${app}_sunroof.apk", "", fingerprint, 0, 1, true, false, false, false)
        .withNavigator("", nav, "ru.yandex.yandexnavi", "", fingerprint, 0, 1, true, false, false, false, false)
    @Test fun decisionsBelongToOneVersionOfOneComponent() {
        val v = state(395, "7.12", "digest")
        val repack = state(395, "7.12", "replacement")
        assertEquals(UpdateOffers.versionKey(v, true), UpdateOffers.versionKey(repack, true))
        assertEquals(UpdateOffers.versionKey(v, false), UpdateOffers.versionKey(repack, false))
        assertNotEquals(UpdateOffers.versionKey(v,true), UpdateOffers.versionKey(state(396, "7.12", "digest"),true))
        assertNotEquals(UpdateOffers.versionKey(v,false), UpdateOffers.versionKey(state(395, "7.13", "digest"),false))
        assertNotEquals(UpdateOffers.versionKey(v,true), UpdateOffers.versionKey(v,false))
        assertEquals("", UpdateOffers.versionKey(UpdateState.empty(),true))
        assertEquals("", UpdateOffers.versionKey(UpdateState.empty(),false))
    }
    @Test fun optionalGitNotesProduceAtMostThreeShortPlainTextLines() {
        assertEquals("", UpdateOffers.shortNotes(null))
        assertEquals("Новые окна\nСвежая сборка\nУстранён сбой", UpdateOffers.shortNotes(
            "# Релиз\n\n- **Новые окна**\n\n~~~sh\nне отображать\n~~~\n* [Свежая сборка](https://example.com/)\n• Устранён сбой\nЧетвёртая строка"))
        assertEquals(360, UpdateOffers.shortNotes("а".repeat(500)).length)
        assertFalse(UpdateOffers.shortNotes("Текст\u202e https://example.com/path").contains('\u202e'))
    }
}
