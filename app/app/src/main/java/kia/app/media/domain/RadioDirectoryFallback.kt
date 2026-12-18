package kia.app.media.domain

/** Встроенная таблица одного города. Загруженный список целиком заменяет её, в том
 * числе когда из обновления исчезла закрытая станция. Профиль может смениться
 * во время загрузки, поэтому доступ к резерву проверяем и при чтении. */
internal class RadioDirectoryFallback(
    rows: Sequence<String>, city: String, private val enabled: () -> Boolean,
) {
    private val bundled = buildMap {
        val row = rows.firstOrNull { it.startsWith("$city\t") } ?: return@buildMap
        // Первые два столбца — город и ссылка на редакцию справочника.
        for (pair in row.splitToSequence('\t').drop(2)) {
            val frequency = pair.substringBefore('=')
            val name = pair.substringAfter('=', "")
            val mhz = frequency.toDoubleOrNull() ?: continue
            if (mhz in 87.0..108.5 && name.isNotBlank()) put(frequency, name)
        }
    }

    fun stations(downloaded: Map<String, String>): Map<String, String> =
        if (downloaded.isEmpty() && enabled()) bundled else downloaded
}
