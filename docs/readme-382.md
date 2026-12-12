# Архив README до версии 382 включительно

> **Архив сборок до 382.** [Актуальное руководство](guide.md) и [настройка YNK](../YNK_HOOK.md) учитывают изменения после этого выпуска. Давление и температуру шин смотрите в самой Kia. Передачу в 3D Home TEYES закрыли из-за необходимости root-доступа. Передача давления в отдельный виджет TEYES была самостоятельным экспериментом.

Снимок документации релиза 382. Номера APK, примеры команд и отметки о проверках относятся к указанным ниже версиям. [Актуальная установка и обновление](../README.md).

Подключаем Android-магнитолу TEYES/CC4 к штатной панели Kia через переделанный USB CAN-адаптер: TPMS, медиа, звонки, навигация, RCTA, CANBUS и обновления APK без отдельного закрытого сервера.

В релизе `23.28-sunroof / 382` появились диагностика штатного TEYES ADAS, источник навигации MVite и переключаемый формат компаса Kia Navi. [Проверка 382](../updates/verification_382.json).

[![Скачать KIA 382 APK](https://img.shields.io/badge/%D0%A1%D0%BA%D0%B0%D1%87%D0%B0%D1%82%D1%8C-KIA%20382%20APK-17a673?style=for-the-badge&logo=android&logoColor=white)](https://github.com/mrglonin/kia/releases/download/v23.28-382/kia_382_sunroof.apk)

- APK KIA: [kia_382_sunroof.apk](https://github.com/mrglonin/kia/releases/download/v23.28-382/kia_382_sunroof.apk)
- APK Yandex Navigator mod: [yandex_navi-7_10-universal-kia-mod-teyes-compat.apk](https://github.com/mrglonin/kia/releases/download/v23.10-364/yandex_navi-7_10-universal-kia-mod-teyes-compat.apk)
- Манифест обновлений: [updates/latest.json](../updates/latest.json)
- GitHub Release: [`v23.28-382`](https://github.com/mrglonin/kia/releases/tag/v23.28-382)
- Текущий публичный релиз: `23.28-sunroof` / `382`

## Релиз

| Компонент | Версия | Файл | SHA-256 |
| --- | --- | --- | --- |
| KIA app | `23.28-sunroof` / `382` | `updates/kia_382_sunroof.apk`, 7 812 398 байт | `800dcdf8d3344a8d9297df6c851dfb0985bda54ec3323553709a8a6cee185a8f` |
| Yandex Navigator Kia mod | `7.10-kia.20260805-teyes-compat` / `71011062` | [release asset `yandex_navi-7_10-universal-kia-mod-teyes-compat.apk`](https://github.com/mrglonin/kia/releases/download/v23.10-364/yandex_navi-7_10-universal-kia-mod-teyes-compat.apk), 115 302 487 байт | `4933982fff578e64fe7b2d31a67dd0346afa167a27004fcc70e9c0f7646c72b8` |

В `382` кнопка **Настройки → ADAS → Диагностика** за 10 секунд проверяет подключение к TEYES и приём событий о разметке. Постоянную подписку можно включить отдельно. В разделе **Навигация** доступны источник **MVite** и формат **Компас Kia Navi**. [Отчёт 382](../updates/verification_382.json).

В `381` переход `60 → 40 → 60` считается новым событием даже при ошибке записи промежуточных 40. В настройках навигации добавлен чекбокс «Повторять ограничение каждые 15 секунд», по умолчанию выключенный. При включении новый лимит отправляется сразу, следующий повтор — через 15 секунд; одинаковые свежие сообщения не сдвигают таймер, отсутствие лимита останавливает его. Выбор сохраняется и входит в экспорт/импорт. [Отчёт 381](../updates/verification_381.json).

В `380` неуспешная отправка свежего дорожного лимита повторяется через 250 мс в течение максимум 3 секунд от получения. Новый лимит заменяет ожидающий, свежий ноль/отсутствие лимита или закрытие разрешающего режима отменяют ожидание. После `WRITTEN` повторов нет; старые знаки из USB-очереди не восстанавливаются. [Отчёт 380](../updates/verification_380.json).

В `379` нулевые/пустые значения и сохранённые знаки из фоновых повторов не отправляются. Поддерживаются все значения `1–255`, включая `5` и `10`; режим выбирается в настройках навигации. [Отчёт 379](../updates/verification_379.json).

В `378` первое ожидающее прикрепления окно не удаляется повторным событием; перед исходной речью добавлено 1200 мс PCM-тишины для подготовки аудиотракта. [Отчёт 378](../updates/verification_378.json).

В `377` устранён обрыв предупреждения при сне: короткий звук отделён от скрываемого окна и не повторяется при пробуждении. Проверены 75 модульных тестов подсистемы люка и 144 проверки контроллера. [Отчёт 377](../updates/verification_377.json).

В `376` первый подтверждённый OPEN больше не требует начального CLOSED. После переподключения новый OPEN после последнего CLOSED показывается сразу; дубликаты не перезапускают оповещение. ACC не зависит от закрытых методов SpdManager, а временно пустой ответ службы не снимает подписку. Проверены 469 unit-тестов и 421 проверка установленного APK на Android-эмуляторе. [Отчёт 376](../updates/verification_376.json). Фактический доступ к службе и слышимость на магнитоле требуют проверки в машине.

В `375` предупреждение объединено в один звуковой файл: исходный сигнал ADAS, пауза 140 мс и «Внимание, люк открыт». Повторы на 3-й и 6-й секундах удалены. Завершение звука не закрывает оверлей, а касание, кнопка или закрытие люка сразу останавливают звук. Предупреждение остаётся обязательным при выключенном звуке обычных переходов. Проверены 464 unit-теста, включая 20 сценариев однократного воспроизведения и отмены, и 79 Android-проверок: полное завершение, отсутствие повторов до 9,95 с, касание и реальное закрытие люка во время речи. [Отчёт 375](../updates/verification_375.json).

В `373` небольшое или подтверждённое предупреждение TPMS больше не блокирует анимацию люка. Видимое критическое предупреждение временно откладывает её; недавнее событие показывается после подтверждения. Кузов полностью непрозрачен, размер увеличен на 20% независимо от DPI. Последнее реальное положение люка сохраняется в отдельном runtime-хранилище: ACC OFF использует его без нового кадра люка, в том числе после потери USB, сна или перезапуска процесса. Подтверждение предупреждения не изменяет положение.

В `374` открытие и закрытие озвучиваются отдельными женскими фразами с одним общим переключателем. При выключении зажигания с открытым люком используется выбранный задний сигнал TEYES ADAS: исходный активный канал без изменения волны выведен в оба динамика. Предупреждение всегда со звуком. Три кнопки предпросмотра и отдельный выключатель предупреждения отсутствуют. [Происхождение и границы совпадения голоса](sunroof-sound-sources.md). Проверены 466 unit-тестов и 45 проверок реального Android-воспроизведения, переключателя и интерфейса; 143 проверки фонового оверлея из `373` относятся к неизменённому коду. [Отчёт 374](../updates/verification_374.json).

В `23.18-sunroof` добавлены компактная анимация открытия/закрытия люка и отдельное предупреждение об открытом люке при ACC OFF. Для предупреждения доступны короткие сигналы TEYES; касание, переданная приложению кнопка или закрытие люка подтверждают эпизод. Режим включается отдельно, начальное положение и повторные кадры не вызывают ложного открытия. Задержка сна TEYES не меняется.

Проверено для `372`: `453` unit-теста, `79` сценариев TPMS/USB, `35` сценариев компаса, `52` проверки наблюдателя TEYES и `32` проверки Android-эмулятора. `lintRelease`: `0 errors / 78 warnings`; release-сборка, ZIP CRC, zipalign 16K и прежняя подпись APK. Физические ACC, звук и передача кнопок конкретной магнитолы требуют проверки в автомобиле.

В `23.16` исправлены предупреждения и фоновый опрос TPMS: выбирается максимальная тяжесть всех причин, изменение цифр не возвращает закрытую плашку, а новая причина или усиление опасности снова включает предупреждение. После 30 секунд отсутствия причины допускается новый эпизод. Опрос и получение сведений адаптера выполняются в фоне; новое USB-соединение запускает запрос TPMS, частичные кадры не сдвигают его бесконечно. Свежесть показаний использует монотонное время, остановка службы очищает плашку/звук, а изменение окна учитывает активность приложения. Интервалы сохранены: `120 / 5 / 1 с`.

Проверено для `23.16`: `391` unit-тест, `79` сценариев TPMS/предупреждений/USB-health и `35` сценариев компаса; `lintRelease` — `0 errors / 74 warnings`; release-сборка, ZIP CRC, zipalign и прежняя подпись APK. Стенды исполняют настоящие классы с заменами границ Android/USB; физическая магнитола в этом прогоне не подключалась. Отдельная карточка TPMS из отозванной 367 отсутствует.

В `23.15` исправлен GPS-компас: старые и повторные точки не заменяют свежий курс, сохранённые источники проверяются до выбора, а остановка блокирует запоздавший курс движения. Положение, скорость и направление принимаются независимо, поэтому обновления разных GPS-источников не теряют скорость навигации. Основа приложения — 366; отдельная карточка TPMS из отозванной 367 отсутствует.

Проверено для `23.15`: `354` unit-теста и `35` регрессионных сценариев компаса без ошибок, сборка release, ZIP CRC, zipalign и прежняя подпись APK. Android-службы в регрессионном стенде заменены проверочными реализациями; направление на физической приборной панели ещё не проверялось. Порог GPS-курса `1,4 м/с` и округление до `30°` сохранены.

В `23.12` добавлена передача давления из USB-адаптера KIA в штатный виджет TEYES. Добавьте виджет на главный экран и включите **Настройки → TPMS → Передавать давление в виджет TEYES**. По умолчанию функция выключена; выбор сохраняется и входит в экспорт/импорт настроек.

Пока передача включена, источник виджета — USB-адаптер KIA. Используется отдельный кэш аппаратных данных, поэтому демонстрационные значения в виджет не попадают. Давление показывается в Bar, температура — `__`. Неизвестные показания, данные старше `180 с` и показания после отключения USB очищаются; после переподключения нужны новые данные от адаптера. Выключение функции и штатная остановка KIA также очищают виджет.

У оригинального виджета TEYES нет собственного срока действия показаний: при принудительной остановке процесса KIA последнее значение может остаться на экране. Проверка передачи и отображения выполнена в Android LAB с оригинальным приёмником и макетами виджета; физическая проверка на TEYES CC4 Pro ещё не выполнена.

В `23.11` в **Настройки → RCTA → Тип анимации** добавлен третий стиль **TEYES**: оригинальная красная пульсация по краю экрана со стороны опасности. Типы 1 и 2 и их параметры сохранены; новый стиль включается вручную. RCTA передаёт только наличие опасности слева/справа, поэтому используется красное предупреждение без выдуманного уровня близости.

В блоке **Тип звукового предупреждения** можно выбрать **Сигнал** или **Голос** для любого стиля. В стиле TEYES сигнал направлен в левый/правый стереоканал; голос использует оригинальные русские подсказки TEYES. При опасности с обеих сторон фразы чередуются с паузой и не перекрывают друг друга. Реальное голосовое предупреждение имеет приоритет над демонстрацией. Отключение звука, снятие события и смена режима отменяют воспроизведение и отложенный повтор. Выбор сохраняется и входит в экспорт/импорт настроек; по умолчанию остаётся сигнал.

Проверено для `23.12`: `351` unit-тест без failures/errors/skips; `lintDebug` и `lintRelease` — по `0 errors` / `74 warnings`; release-сборка, ZIP CRC, zipalign и прежняя подпись APK. Отдельный стенд с неизменёнными production-классами и Android API stubs прошёл `23/23` сценария: источник USB, очистка, срок действия, переподключение, остановка и защита от возврата старых данных. В Android LAB подтверждены передача между приложениями, отображение давления и очистка через оригинальный приёмник и макеты TEYES. Это не заменяет проверку на физической магнитоле.

Yandex Navigator mod остаётся версии `7.10-kia.20260805-teyes-compat / 71011062` из `v23.10-364`; его APK и блок манифеста не изменены.

## Что работает

- Поддерживается только адаптер после переделки и прошивки от автора Drive2: [профиль автора](https://www.drive2.ru/users/76508/), [информация о переделке адаптера](https://www.drive2.ru/l/717368666034802531/).
- TPMS-экран под Kia: давление, температура, предупреждения, ускоренный опрос при аварийных значениях. Опционально — передача давления в штатный виджет TEYES.
- Медиа и звонки: TEYES/CC4, Android-плееры, BT/USB/FM/AM, подписи источника и текста на приборку.
- Навигация: Yandex Core Bridge, 2GIS fallback, режимы `обычный`, `TBT`, `стрелка к финишу`, номерные съезды с кругового, угловые манёвры, lane/gray-road/micro-maneuver логика и опциональный дальний знак «прямо».
- RCTA: предупреждение слева/справа/с двух сторон, overlay поверх камеры, три стиля, сигнал или русские голосовые подсказки.
- CAN/USB: обмен с переделанным адаптером, TPMS poll, температура панели и health-статус адаптера.
- Обновления: KIA APK и Yandex mod APK через `updates/latest.json`.

## Скриншоты

| TPMS | TPMS warning |
| --- | --- |
| ![TPMS](screenshots/dashboard-tpms.png) | ![TPMS warning](screenshots/dashboard-tpms-warning.png) |

| Widget mode | Sunroof |
| --- | --- |
| ![Navigation widget](screenshots/dashboard-navigation-widget.png) | ![Sunroof open](screenshots/dashboard-sunroof-open.png) |

| RCTA overlay | RCTA settings |
| --- | --- |
| ![RCTA overlay](screenshots/overlay-rcta-both.png) | ![RCTA settings](screenshots/settings-rcta.png) |

| Navigation | Media |
| --- | --- |
| ![Navigation settings](screenshots/settings-navigation.png) | ![Media settings](screenshots/settings-media.png) |

| TPMS settings | CANBUS |
| --- | --- |
| ![TPMS settings](screenshots/settings-tpms.png) | ![CANBUS settings](screenshots/settings-canbus.png) |

| General |
| --- |
| ![General settings](screenshots/settings-general.png) |

## Установка

ADB:

```bash
adb install -r updates/kia_378_sunroof.apk
curl -L -o /tmp/yandex_navi-7_10-universal-kia-mod-teyes-compat.apk \
  https://github.com/mrglonin/kia/releases/download/v23.10-364/yandex_navi-7_10-universal-kia-mod-teyes-compat.apk
adb install -r /tmp/yandex_navi-7_10-universal-kia-mod-teyes-compat.apk
```

На магнитоле:

1. Установить `kia_378_sunroof.apk`.
2. Выдать runtime permissions: уведомления, геолокация и Bluetooth — только для используемых функций.
3. Включить специальные права: поверх окон, доступ к уведомлениям и игнор оптимизации батареи.
4. Подключить USB CAN-адаптер, переделанный и прошитый по инструкции автора: [Drive2 76508](https://www.drive2.ru/users/76508/), [переделка адаптера](https://www.drive2.ru/l/717368666034802531/).
5. Установить или обновить Yandex Navigator mod до `yandex_navi-7_10-universal-kia-mod-teyes-compat.apk`. Package/versionCode остаются `ru.yandex.yandexnavi` / `71011062`; KIA распознаёт новую сборку по SHA-256 и размеру.

С уже установленного Kia mod обновление ставится поверх и сохраняет данные. Официальный либо иначе подписанный Yandex Android не разрешит заменить этим APK: сначала сохраните нужные данные, удалите прежнее приложение и затем установите mod.

## Сборка

Требования: Android SDK, JDK 17 из Android Studio, Gradle wrapper из `app/`.

```bash
cd app
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
ANDROID_HOME="/Users/legion/Library/Android/sdk" \
./gradlew :app:assembleRelease --console=plain
```

Release-сборка подписывается публичным debug-keystore из `signing/kia-debug-release.keystore`, чтобы публичный APK можно было пересобрать с той же подписью. Для своего форка меняйте keystore в `app/app/build.gradle`.

## QA

Проверки настоящего кода на JVM (нужны JDK, Android SDK и JUnit-зависимости после Gradle unit-тестов):

```bash
python3 tools/tpms_regression.py --output /tmp/kia-tpms-check
python3 tools/compass_regression.py --output /tmp/kia-compass-check
```

Для TPMS доступны отдельные сценарии `tools/tpms_regression/scheduler.py`, `alerts.py` и `health.py`; каждый принимает `--source` и `--output`. Используются `JAVA_HOME`/`PATH` и `ANDROID_HOME`/`ANDROID_SDK_ROOT`; журналы и хеши исходников сохраняются в каталоге результата. Эти проверки не устанавливают приложение на устройство и не измеряют физический USB, звук или датчики.

Быстрые сценарии через встроенный `QaReceiver`:

```bash
ADB=/Users/legion/Library/Android/sdk/platform-tools/adb
$ADB -s emulator-5554 install -r updates/kia_378_sunroof.apk
$ADB -s emulator-5554 shell am start -n kia.app/.entry.MainActivity
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario tpms_sample
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario tpms_high_pressure_warning
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario nav_stale_lane_conflict_sample
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario nav_micro_main_counter_sample
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario nav_main_preview_sample
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario nav_roundabout_exit_continuity_sample --ei exit 3 --ez tbt false
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario nav_speed_limit_clear_sample
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario nav_speed_limit_idle_sample
$ADB -s emulator-5554 shell am broadcast -n kia.app/.qa.QaReceiver -a kia.app.QA_SCENARIO --es scenario rcta_both
```

Проверка установленной версии:

```bash
adb shell dumpsys package kia.app | grep -E 'versionCode|versionName|lastUpdateTime'
```

Подробный журнал решений и фактических TX в приборку:

```bash
adb pull /sdcard/Android/data/kia.app/files/navigation-logs/
```

## Структура

- `app/` - Android Gradle project для `kia.app`.
- `updates/` - публичные APK и `latest.json`.
- `updates/yandex/` - прежний совместимый ARM7-артефакт; актуальный universal Yandex mod публикуется в assets текущего GitHub Release.
- `signing/` - публичный debug release keystore.
- `tools/` - CAN/UART/navigation/APK utilities.
- `docs/screenshots/` - скриншоты текущего публичного релиза.

## Границы

- APK Yandex Navigator mod лежит как готовый installable artifact; права на Yandex/брендовые компоненты не переоформляются этим репозиторием.
- Рабочий USB CAN-адаптер не является обычным заводским адаптером: нужна переделка и прошивка от [автора Drive2](https://www.drive2.ru/users/76508/), описание здесь: [drive2.ru/l/717368666034802531](https://www.drive2.ru/l/717368666034802531/).
- Публичный debug-keystore нужен для воспроизводимости обновлений, не используйте его как приватный production key.
- `updates/latest.json` и ссылки в этом README указывают на текущий публичный `main`.

## Лицензия

Исходный код KIA-приложения и локальные tools открыты по MIT License. Сторонние APK, фирменные изображения, логотипы и материалы сохраняют права владельцев.
