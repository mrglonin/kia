package kia.app.media.domain

/** На диске остаётся только выбранная страница и её станции. Фикс нужен лишь для поиска города. */
internal class RadioCitySelection {
    enum class Source { NONE, YNK, ANDROID, CACHE }

    var source = Source.NONE
        private set
    var city: RadioCity? = null
        private set
    private var fixedAt = -1L

    fun accept(cities: List<RadioCity>, latitude: Double, longitude: Double, accuracy: Float,
               origin: Source, at: Long, now: Long): Boolean {
        if (!valid(latitude, longitude, accuracy) || now - at !in 0..FRESH_MS || at < fixedAt) return false
        // Новый GPS YNK полезнее, чем запомненная сеть Android с соседним городом.
        if (origin == Source.ANDROID && source == Source.YNK && now - fixedAt < YNK_PRIORITY_MS) return false
        city = RadioDirectoryParser.nearest(cities, latitude, longitude, city?.page)
        source = origin
        fixedAt = at
        return true
    }

    fun restore(cities: List<RadioCity>, page: String) {
        city = cities.firstOrNull { it.page == page }
        source = if (city == null) Source.NONE else Source.CACHE
    }

    companion object {
        private const val FRESH_MS = 5 * 60_000L
        private const val YNK_PRIORITY_MS = 90_000L

        // YNK может прислать позицию без поля accuracy. В таком случае декодер возвращает NaN.
        fun valid(lat: Double, lon: Double, accuracy: Float) =
            lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0) &&
                (accuracy.isNaN() || accuracy in 0f..25_000f)
    }
}
