package kia.app.entry

import kia.app.maps.MapRegion

/** City names are local aliases for a package, not separate files. */
private val places = mapOf(
    "kz" to "Атырау, Алматы, Астана, Шымкент, Кульсары, Актау, Актобе, Караганда, Павлодар, Уральск, Тараз, Усть-Каменогорск, Семей, Костанай, Туркестан, Кызылорда, Жезказган, Кокшетау, Петропавловск, Талдыкорган, Конаев",
    "ru-central" to "Москва, Воронеж, Ярославль, Белгород, Брянск, Владимир, Иваново, Калуга, Кострома, Курск, Липецк, Орёл, Рязань, Смоленск, Тамбов, Тверь, Тула",
    "ru-south" to "Краснодар, Ростов-на-Дону, Волгоград, Астрахань, Сочи, Майкоп, Элиста",
    "ru-volga" to "Казань, Самара, Уфа, Нижний Новгород, Саратов, Пермь, Оренбург, Пенза, Ульяновск, Киров, Ижевск, Чебоксары, Йошкар-Ола, Саранск, Тольятти",
    "ru-ural" to "Екатеринбург, Тюмень, Челябинск, Курган, Ханты-Мансийск, Сургут, Салехард",
    "ru-siberia" to "Новосибирск, Омск, Красноярск, Барнаул, Иркутск, Томск, Кемерово, Новокузнецк, Горно-Алтайск, Абакан, Кызыл",
    "ru-northwest" to "Санкт-Петербург, Мурманск, Калининград, Вологда, Архангельск, Петрозаводск, Сыктывкар, Псков, Великий Новгород, Нарьян-Мар",
    "ru-caucasus" to "Ставрополь, Махачкала, Грозный, Владикавказ, Нальчик, Черкесск, Магас, Пятигорск",
    "ru-fareast" to "Владивосток, Хабаровск, Якутск, Чита, Улан-Удэ, Магадан, Анадырь, Благовещенск, Южно-Сахалинск, Петропавловск-Камчатский, Биробиджан",
).mapValues { it.value.split(", ") }

private fun String.key() = lowercase().replace('ё', 'е').replace('-', ' ')

internal fun MapRegion.matches(query: String): Boolean {
    if (query.isEmpty()) return true
    val key = query.key()
    val aliases = if (id == "kz") "казахстан, kz, рк, atyrau, almaty, astana, kazakhstan, атырауская область"
        else "россия, рф, ru, russia"
    return key in name.key() || key in aliases || places[id].orEmpty().any { key in it.key() }
}

internal fun MapRegion.cities(query: String): String {
    val all = places[id].orEmpty()
    val matches = if (query.isEmpty()) emptyList() else all.filter { query.key() in it.key() }
    return matches.ifEmpty { all }.take(3).joinToString(", ")
}
