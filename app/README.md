# Разработка Kia CANBUS

Приложение `kia.app` рассчитано на Android 10 и новее. В открытом репозитории эта папка называется `app/`, в объединённом рабочем проекте — `apk/app/`. Все команды ниже выполняются в каталоге с `gradlew`.

[Руководство](../docs/guide.md) · [YNK](../YNK_HOOK.md) · [mVite](../docs/mvite-direct.md) · [Отчёты](../docs/crash-reports.md) · [Выпуски](../CHANGELOG.md)

## Сборка и проверка

Нужны JDK 17, Android SDK Platform 36 и Build Tools 37.0.0. Задайте `ANDROID_HOME` либо `sdk.dir` в локальном `local.properties`. Зависимости описаны в [модуле приложения](app/build.gradle). Для повторной проверки с заполненным кэшем подходит флаг `--offline`.

```sh
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

Проверка конкретного участка, например выбора профиля и повторного подключения, занимает меньше времени.

```sh
./gradlew :app:testReleaseUnitTest \
  --tests 'kia.app.core.settings.AppSettingsNavigationValuesTest' \
  --tests 'kia.app.navigation.capture.DirectNavProfileTest' \
  --tests 'kia.app.navigation.domain.DirectReconnectRouteTest' \
  --tests 'kia.app.navigation.domain.DirectSupportTraceTest'
```

| Результат | Расположение |
| --- | --- |
| Отчёт тестов | `app/build/reports/tests/testReleaseUnitTest/index.html` |
| Отчёт Android Lint | `app/build/reports/lint-results-release.html` |
| Неподписанный APK и метаданные | `app/build/outputs/apk/release/` |

Для открытой сборки переменная `KIA_MVITE_PRIVATE_SRC` должна отсутствовать. Партнёрская сборка подключает отдельные `main/` и `test/` из указанной директории. Декодер YNK полностью находится на стороне открытой Kia. [Подпись релиза](../signing/README.md) выполняется отдельно. Официальное обновление нельзя заменить неподписанной локальной сборкой.

## Проверка музыки на эмуляторе

Соберите и установите отладочную Kia и тестовый APK по инструкции ниже. В отдельном сеансе одноразового эмулятора запустите сценарий для 428.

```sh
adb -s "$serial" shell am instrument -w -r -e media428 true kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Сценарий подставляет выбранные данные плеера и тестовый USB-порт. На Android 15 он останавливает фоновый опрос реальных сеансов на время проверки. В сборке 429 добавлены возврат с `com.nw.radio` на Яндекс Музыку и Яндекс Радио, повтор частоты, пропажа сеанса и возобновление той же песни. Он проверяет конкуренцию FM и музыки при запуске, задержку и отмену повторов, смену USB-сеанса, имя станции из ручного списка и содержимое отчёта без отправки на сервер. Доступ к медиасессиям конкретной магнитолы и изображение на приборке проверяются [в машине](../docs/guide.md#redpower-850).

В 431 штатный плеер RedPower определяется по пакету, классу службы и дескриптору `MusicFeature`. Перед подпиской Kia проверяет ответы `isPlaying` и `getTrackName`. Сценарий проверяет строки UTF-16, пустой список и отказ при неверной структуре ответа. Для тюнера и Bluetooth сохранены ограничения по версиям служб. Для проверки после обновления плеера смените FM на воспроизводимый трек и проверьте команду `0x22` в тестовом порту.

Начиная с 430 этот же сценарий проверяет профиль RedPower, прерывание отложенного текста звонком, возврат к текущему источнику и независимость от настроек задержки Android. Для встроенного справочника есть отдельные модульные тесты.

Для просмотра обмена в отдельном одноразовом эмуляторе выдайте отладочной Kia разрешение поверх окон. Запустите совместимые службы NWD или подайте обычную медиасессию Android с доступом Kia к уведомлениям. Встроенный в тесты экран читает кадры из подменённого USB-порта. Он не входит в APK для водителя.

```sh
adb -s "$serial" shell am instrument -w -e redPowerSeconds 90 kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Тест использует координаты Атырау и выводит передаваемый текст в журнал с меткой `KiaDemo`. Используйте только вымышленные данные. Радио, системные APK и прошивка в репозиторий не включены. См. [источники и проверку в машине](../docs/guide.md#redpower-850).

## Проверка навигации на эмуляторе

[NavigationInstrumentation](app/src/androidTest/java/kia/app/navigation/NavigationInstrumentation.kt) работает с отладочной Kia на одноразовом Android-эмуляторе. Тест меняет настройки этого экземпляра и подменяет `UsbSerialPort`. На физическом устройстве он завершится до изменения настроек. Выберите свой серийный номер эмулятора, особенно если по USB подключён планшет.

```sh
serial=emulator-5582
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$serial" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$serial" shell am instrument -w -r kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Базовый сценарий 420 включает 55 проверок, в том числе вывод «Камера» в кадре `4A` при округлении расстояния до десятков метров.

**Тип времени в Kia 427.** В `NavigationWireFramesTest` проверяются все 1 440 минут суток. Сценарий `fix415` на эмуляторе проверяет длину 9, одинаковый тип `0x09` перед контрольной суммой для обоих режимов, переход минуты назад, 17:59 → 18:00, смену режима при одинаковых цифрах и восстановление при перестроении. [Ожидаемые значения](../YNK_HOOK.md#тип-времени-в-kia-427).

**Передача времени в Kia 426.** Проверьте два режима по отдельности. Для прибытия источником служит `Eta.ArrivalTime`, для оставшейся длительности — `Eta.TimeLeft`. При одновременном изменении `Eta.DistanceLeft` и минуты проверьте, что в порт ушла одна пара `47 → 49` с новым временем. После перестроения дождитесь данных нового маршрута и проверьте, что отложенная отправка старого времени не сработала. [Поля и порядок команд](../YNK_HOOK.md#время-на-приборке-в-kia-426).

**Ведение TBT.** В Kia 426 удалены раздел «Проверка приборки», 82 ручных примера и их оценки. Для проверки штатного ведения на чистом эмуляторе с закрытым YNK используется отдельный сценарий.

```sh
adb -s "$serial" shell am instrument -w -r -e tbt424 true kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Сценарий проверяет путь от события YNK до тестового порта, включая угол выезда с кольца, строку о полосе и второй поворот. Формат времени на настоящей приборке, в том числе появление AM/PM, проверяется отдельно в автомобиле.

**Воспроизводимый сценарий.** Остановите YNK перед запуском. Вначале проверяется выбор маршрута, включая первый `ready`, повтор полного набора команд, отказ построения, смену подключения, таймаут и отмену. Поле `turnProgress` должно содержать `[9, 7, 5, 0]` при 250, 200, 125 и 50 м до манёвра. Для подписи расстояние 125 м округляется до 130 м. Сценарий вызывает настоящий `YnkHookReceiver` с тестовыми данными, проверяет поля и порядок кадров, контрольные суммы, подсказку по полосам, TBT, стрелку к финишу, отмену и повторный маршрут. При записи поворота порт один раз выдаёт `IOException`, затем открывается новое подключение. Признаки успеха — `errors=none` и `INSTRUMENTATION_CODE: -1`.

**Перестроение и время в Kia 415.** На том же эмуляторе с остановленным YNK запустите отдельный сценарий.

```sh
adb -s "$serial" shell am force-stop kia.app
adb -s "$serial" shell am instrument -w -r -e fix415 true kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Поле `rerouteTextOnlyMs` показывает задержку отдельного повтора строки «Перестроение маршрута». В 42 проверках контролируются одновременное изменение дистанции и минуты, время прибытия, длительность, полночь, смена поворота, ранний и поздний `active`, отмена и замена порта. `arrivalPairMs` показывает повторы пары расстояния и времени. `rerouteRepeatMs`, `rerouteTurnMs` и `reroutePairMs` отсчитываются от первой надписи «Перестроение маршрута». Новый поворот ожидается не раньше 1000 мс.

**Офлайн-схемы Kia 420.** Для проверки встроенной таблицы удалите загруженные карты на тестовом эмуляторе через экран карт. Для сравнения повторите с установленным Казахстаном. При остановленном YNK запустите сценарий с открытым участком улицы. Тест читает [ту же таблицу](tools/atyrau/README.md), которая входит в APK.

```sh
adb -s "$serial" shell am instrument -w -r -e offline417 true kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Ожидаются 24 проверки и `errors=none`. У ранней подсказки команда 45 содержит `0D 08 01 00` и 110 м. С выключенным ассистентом у основного поворота ожидаются `0D 08 11 24` и 640 м. Реальный знак полос без правой ветви меняет кадр на `0D 08 01 24`. Ещё проверяются плохая точность GPS, уход с линии, несовпадение манёвра, перестроение и запоздавший ответ после остановки.

С работающим YNK сравните `geometry`, `turnDistances` и `turnIcons` в режиме `liveSeconds`. Сначала запустите тестовый порт и постройте маршрут, затем повторите с запуском порта после «Поехали». В YNK 1.2.16 второй вариант может дать ноль `Route.Points` при ненулевом `Route.GeometryAhead`. Сверяйте и фактические кадры. При наличии полос проверьте их приоритет после повтора геометрии.

[Выбор карт](app/src/main/java/kia/app/entry/JunctionMapsActivity.kt) и [загрузчик](app/src/main/java/kia/app/maps/JunctionDownloads.kt) используют [каталог пакетов](tools/junctions/README.md). Проверьте выбор одного региона, отмену, удаление и обновление только установленных пакетов. При ошибке проверки файла `MapStore` сохраняет действующую версию. Скачивание во время активного ведения запускает пересчёт последнего участка. Само сопоставление работает в фоновом потоке без сети.

**Серые дороги и стрелки в Kia 420.** При остановленном YNK запустите проверку 52 условий от входного события до байтов кадра.

```sh
adb -s "$serial" shell am force-stop kia.app
adb -s "$serial" shell am instrument -w -r -e gray416 true kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Проверяются пороги 100 и 150 м для светофора без карты и полос. В сценарии проверяются два знака с интервалом 139 м, обратный порядок знаков, уточнение схемы на месте, настоящий правый поворот, плавные повороты в обе стороны и возврат основного манёвра. Одинаковый набор направлений не должен вызвать повторный кадр. В сценарии со светофором после исчезновения полос ожидаются `0D 00 01 00` на 30 и 10 м, затем `0D 08 00 24` при возврате основного поворота. [Условия удержания](../YNK_HOOK.md#повороты-и-светофоры-в-kia-420).

**Проверка с запущенным YNK.** В этом режиме события поступают через Android Broadcast от Навигатора. Начните имитацию поездки и во время проверки завершите один маршрут и начните другой. Флаг `-e arrival true` выбирает время прибытия. Без него проверяется оставшееся время. Длительность задаётся от 1 до 180 с.

```sh
adb -s "$serial" shell am instrument -w -r -e liveSeconds 115 -e arrival true \
  kia.app.test/kia.app.navigation.NavigationInstrumentation
```

Чтобы проверить позднее подключение, оставьте открытым выбор маршрута в YNK, запустите тест и подождите 20 секунд до нажатия «Поехали». В `calculationBeforeFirstTurn` и `loadingBeforeFirstTurn` должны быть ненулевые счётчики, в `compassDuringPreview` ожидается ноль.

Поле `turnIcons` содержит до 16 разных комбинаций байтов 5–8 команды манёвра. Поле `received` показывает входящие события, `frames` — число записей по кодам команд в шестнадцатеричной системе, `time` — разные пары часов и минут. Для двух маршрутов, разделённых выключением навигации, проверьте `routesWithTurnDistanceTime=2`. Это число участков с манёвром, расстоянием и временем между командами выключения. Отдельную проверку в машине проводите с настоящим адаптером.

## Мастер навигации в 422

[NavigationQuickSetup](app/src/main/java/kia/app/entry/NavigationQuickSetup.kt) открывается из раздела навигации в MainActivity. Снимок настроек и черновик разделены. Состав шагов зависит от источника и режима. При пропуске восстанавливаются исходные значения страницы, при сохранении отбрасываются правки скрытых полей. Режим mVite читается отдельно от общего.

[Семь тестов](app/src/test/java/kia/app/entry/NavigationQuickSetupTest.kt) проверяют черновик, возврат, пропуск и переключение источника. Для проверки интерфейса пройдите [шаги руководства](../docs/guide.md#быстрая-настройка), откройте мастер повторно, смените источник и закройте без сохранения. Проверьте прежний источник и дистанцию в шапке.

## Карты перекрёстков в 421

- [Панель и управление](app/src/main/java/kia/app/entry/JunctionMapsActivity.kt) принимает необязательные поля `region`, `night` и `offer`. Они меняют представление. Установка и удаление требуют действий на экране.
- [Запрос из YNK](app/src/main/java/kia/app/maps/JunctionOfferProvider.kt) возвращает метаданные одного региона и признак установки. Операции с файлами через этот интерфейс недоступны. Android Lint помечает экспортированный провайдер. Доступ к методу `offer` ограничен проверкой `callingPackage`.
- [Индекс](app/src/main/java/kia/app/maps/MapCoverage.kt) и [правила генерации](tools/junctions/README.md) работают отдельно от сопоставления манёвров. Для проверок запустите `MapCoverageTest` и `JunctionMapSearchTest`.

## Карта кода

Основные пакеты находятся в [app/src/main/java/kia/app](app/src/main/java/kia/app/). Тесты повторяют структуру в [app/src/test/java/kia/app](app/src/test/java/kia/app/). Ищите по именам методов, поскольку номера строк меняются между выпусками.

| Задача | Точка входа и дальнейший путь |
| --- | --- |
| Запуск, перезапуск и фон | [KiaApplication](app/src/main/java/kia/app/KiaApplication.kt) устанавливает обработчик сбоев. `BootReceiver`, `UsbAttachActivity` и `MainActivity` запускают [AppService](app/src/main/java/kia/app/entry/AppService.kt). Метод `startParts` поднимает модули по отдельности |
| Настройки, выбранный профиль, импорт | [MainActivity](app/src/main/java/kia/app/entry/MainActivity.kt) → [AppSettings](app/src/main/java/kia/app/core/settings/AppSettings.kt) → [SettingsTransfer](app/src/main/java/kia/app/diagnostics/SettingsTransfer.kt). Ключи сохранённых значений совместимы с предыдущими выпусками |
| USB и состояние автомобиля | `transport/usb` → [AdapterGateway](app/src/main/java/kia/app/protocol/adapter/AdapterGateway.kt) → [FrameRouter](app/src/main/java/kia/app/protocol/adapter/FrameRouter.kt) → контроллеры и [StateStore](app/src/main/java/kia/app/core/StateStore.kt). Состояние связи отслеживает `diagnostics/HealthMonitor` |
| Пропадает маршрут или знак скорости | Приёмник и декодер выбранного профиля → [DirectNavIngress](app/src/main/java/kia/app/navigation/capture/DirectNavIngress.kt) → `NavBroadcastReceiver.receiveDirect` → [NavigationFeature](app/src/main/java/kia/app/navigation/domain/NavigationFeature.kt) → [NavigationClusterSender](app/src/main/java/kia/app/navigation/cluster/NavigationClusterSender.kt) → USB |
| Полосы, дорожные события и текст | `YnkDecoder`, `YnkLaneGuide`, `YnkTextGuide`, `StreetNames` и `NavigationFeature.handleYnk`. См. [сроки и приоритеты](../YNK_HOOK.md) |
| Пропадает трек, звонок или станция | `media/capture` → `MediaFeature` → `MediaClusterSender`. Частоты и названия проверяйте в [RadioStationStore](app/src/main/java/kia/app/media/domain/RadioStationStore.kt), [RadioDirectory](app/src/main/java/kia/app/media/domain/RadioDirectory.kt) и `RadioDirectoryParser` |
| Показания и предупреждения | `tpms/TpmsController`, `sunroof/SunroofOverlayController`, `rcta/RctaController`, `adas/AdasController`. Экран шин Kia не зависит от экспериментального виджета |
| Установка и обновления | `GithubUpdateManifest` и `PrivateUpdates` выбирают компонент. `AppUpdateController` обслуживает Kia, `NavigatorUpdateController` — YNK, каталог mVite находится в `update/mvite`. При работе `FirmwareUpdateController` адаптер может быть занят |
| Ошибка или обращение | [CrashReports](app/src/main/java/kia/app/diagnostics/CrashReports.kt) либо `SupportReport` → [SupportReportClient](app/src/main/java/kia/app/diagnostics/SupportReportClient.kt). Проверьте тему, версию и номер обращения |

## Как различаются источники

| Выбор в интерфейсе | Вход | Обработка |
| --- | --- | --- |
| YNK | `YnkHookReceiver`, действие `kia.ynk.NAVI_HOOK` | `DirectNavProfile.YNK` → `YnkDecoder` для дополнительных событий и `DirectNavDecoder` для общих |
| mVite | `NaviReceiver` или `DirectMviteProvider` | `DirectNavProfile.MVITE` → `MviteDecoder`, при наличии подключается партнёрский декодер |
| 2ГИС | `DgisDashboardClient` и обработчики 2ГИС | Отдельная ветка 2ГИС, режим 2 |

**Для отладки версий до и после 411.** В выпущенном 411 общие функции прямой навигации имели исторические имена mVite. В текущих исходниках `DirectNavIngress` принимает события, `DirectNavigationMessage` описывает общие поля, `DirectRouteSession` связывает профиль с текущим USB-подключением, `DirectSupportTrace` формирует диагностические строки. Код со словом `Mvite` сохранён для самого источника, его внешнего API, совместимости декодера и старых данных.

- Значение `nav_source_mode=3` обозначает общую обработку. Внутри неё `nav_ynk_profile=true` выбирает YNK. Старое значение 3 без этого флага в резервной копии означает mVite. Прежние Auto и Yandex читаются как YNK.
- Меняйте режим и флаг вместе через `NavigationFeature.setSourceMode`. После импорта `AppService` сверяет выбор через `syncSourceSelection`. Повторный старт с тем же источником сохраняет сеанс. При смене профиля сбрасываются ожидающие подсказки и контекст маршрута.
- Ключ состояния `yandex_direct` относится к общей ветке. Старый `yandex_mvite` учитывается при очистке состояния предыдущих выпусков. Маршрут прямой навигации не восстанавливается из постоянного хранилища без своего сеанса.
- В [DirectNavProfile](app/src/main/java/kia/app/navigation/capture/DirectNavProfile.kt) проверяются выбранный источник и владелец сеанса. Приём возможен без USB. Отправка на приборку требует действующего подключения. Факт записи команды в USB ещё не подтверждает изображение на панели.

## Перед передачей исправления

1. Воспроизведите симптом на известной версии. Запишите источник, режим вывода и наличие адаптера. Смотрите первый неверный этап по пути из таблицы.
2. Добавьте регрессионный тест и выполните нужные тесты, полную проверку и сборку. Для изменений прямой навигации проверьте доступные конфигурации с модулем и без него.
3. Для профилей проверьте YNK → mVite → YNK, переход через 2ГИС, восстановление старой копии и повторный старт службы. Для YNK отдельно проверьте второй маршрут, потерю событий и восстановление USB.
4. В результатах разделяйте модульный тест, эмулятор, магнитолу и физическую приборку. Не прикладывайте к публичным сообщениям журналы маршрутов, архивы, координаты или ID адаптера.

Для проверки интерфейса TPMS на выбранном эмуляторе предусмотрен демонстрационный сценарий.

```sh
adb -e shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario tpms_sample
```

Показания в этом сценарии искусственные. Для проверки настоящего обмена требуются автомобиль и адаптер.
