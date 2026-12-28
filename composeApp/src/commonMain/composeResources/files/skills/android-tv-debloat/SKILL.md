---
name: android-tv-debloat
description: Настройка и обезжиривание Android TV / Google TV через ADB-инструменты Pots — план по уровням риска, обратимое отключение пакетов, проверка HOME и ТВ-входов, отчёт до/после. Включает встроенную справку по Xiaomi / Mi TV (PatchWall).
---

# Android TV / Google TV: обезжиривание через ADB

Убираем вендорский мусор, рекламу, телеметрию и вендорские лончеры с ТВ или ТВ-приставки — без root и обратимо. Механика одна для Xiaomi/Redmi (PatchWall), TCL, Hisense, Philips, Sony и обычных боксов; различаются только имена пакетов.

## Инструменты Pots — никакого CLI `adb`

У тебя НЕТ бинарника `adb`: ни `adb connect`, ни `adb shell`, ни выгрузки APK на хост. Работаешь строго инструментами:

1. `adb_list_devices` — какие устройства известны, адрес, доверено ли устройство.
2. `adb_diagnose` — один CNXN-пробник устройства или `host:port` плюс последние строки ADB-лога: отличить «никто не слушает», «не ADB», «ждёт подтверждения», «уже доверено». Ничего не меняет.
3. `adb_connect` — подключиться по `device_id` или добавить новый `host:port` (только приватные адреса); новое устройство ждёт подтверждения владельца в чате.
4. `adb_shell(device_id="...", command="...")` — одна shell-команда на устройстве, дедлайн 30 с, в ответе последние 8 KB вывода.

Что важно помнить про `adb_shell`:

- Выполняется от uid 2000 (`shell`), **не root**. Root-only путей и части секций `dumpsys` нет — не обещай их.
- Устройство без сопряжения принимает только read-only allowlist: `getprop`, `dumpsys`, `ps`, `cat`, `ls`, `pm list`, `pm path`, `settings get`, `logcat -d`, `id`, `date`. Любой другой программы (`cmd`, `settings list`, `pm query-services`, `pm disable-user`) на неподтверждённом устройстве отказ — байт до устройства не уйдёт.
- Метасимволы `;`, `&`, `|`, `>`, `<`, `$`, обратный слэш, обратная кавычка, перевод строки переводят команду в «не read-only» — пайпы и перенаправления не пройдут. Одну команду — один вызов `adb_shell`, фильтруй вывод сам.
- Любая изменяющая команда (`pm disable-user`, `settings put`, `pm clear`, `am force-stop`) на доверенном устройстве **ждёт подтверждения владельца в чате** — это штатный гейт, не ошибка. Команды вроде `cmd package resolve-activity`, `pm query-services`, `settings list` тоже просят подтверждение (allowlist консервативный) — предупреди владельца заранее, что подтверждений будет несколько.
- В headless-прогонах (heartbeat, расписание) подтвердить некому: изменяющие команды там запрещены, только чтение.

## Куда складывать план, снимки и отчёт

- **Заметка Obsidian** (`obsidian_write_note`) — основной носитель: план до изменений и итоговый отчёт после. Если хранилище не настроено или инструмент недоступен — отдай тот же текст в чат и предложи сохранить.
- **Снимки состояния** — сырые выводы команд пиши в датированный каталог `~/tv-cleanup/<date>/` в песочнице через `execute_shell_command` (`mkdir -p ~/tv-cleanup/<date>` и запись файлов); если файловой записи нет — сохрани сводку в заметку Obsidian.
- Ключи ADB, коды сопряжения и отпечатки ключей не выводи в чат, заметки и память.

## Порядок работы

1. **Сначала исследование и письменный план, потом изменения.** Владелец хочет план ДО правок: что за пакет, что сломается, если отключить, уровень риска (tiers), за и против. Затем явное подтверждение объёма/уровней. Только после этого подключайся и применяй. Прыжок сразу к исполнению — главный режим отказа.
2. **Снимок состояния в датированный каталог** (`~/tv-cleanup/<date>/` или заметка): `pm list packages`, `pm list packages -d`, `pm list packages -u`, `settings list global`, `settings list secure`, `getprop`, и `dumpsys package <pkg>` для каждого спорного пакета. Каждый — отдельным `adb_shell(device_id="...", command="...")`. Этот снимок и есть план отката.
3. **Применяй партиями по 4–6** и после каждой проверяй: HOME резолвится, Wi-Fi/BT на месте, ТВ-входы живы, в логах нет новых падений (`logcat -d -t 200` через `adb_shell`).
4. **Проверь и отчитайся**, затем решите вопрос с ADB на 5555.

## Жёсткие правила

- **Только `pm disable-user --user 0 <pkg>`. Никогда `pm uninstall --user 0`.** Удалённый системный пакет не вернуть сбросом к заводским: устройство уйдёт в bootloop, пытаясь его согласовать. Отключение — один `pm enable <pkg>` (или `pm enable --user 0 <pkg>`) назад.
- **Проверяй, кто владеет HOME, прежде чем трогать что-либо похожее на лончер:**
  `adb_shell(device_id="...", command="cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")`.
  Вендорский лончер может вовсе не заявлять HOME (Xiaomi PatchWall на части прошивок объявляет только `SetDefaultLauncher`) — тогда его отключение не осиротит ТВ.
- **Никогда не отключай пакет, обслуживающий собственные ТВ-входы:** `com.mediatek.tvinput`, `com.mediatek.tv.service`, `com.mediatek.wwtv.tvcenter` (он же окно Live TV / HDMI), `mitv.service`, пакет BT-пульта. Для ТВ, работающего как монитор, это разница между рабочим экраном и чёрным. Проверяй списком того, что реально обслуживает HDMI/AV/тюнер:
  `adb_shell(device_id="...", command="pm query-services -a android.media.tv.TvInputService")`.
- **Сначала переназначь screensaver, потом отключай вендорский dream:**
  `adb_shell(device_id="...", command="settings put secure screensaver_components com.android.dreams.basic/.Colors")` (любой другой установленный `.Dream`), затем `pm disable-user --user 0 com.mitv.dream`.
- **Потеря функции — осознанный выбор, а не побочный эффект.** Голосовой ассистент отключён = мёртвый микрофон пульта. `mediashell` отключён = нет Chromecast. Mi Cast/Miracast отключён = нет зеркалирования с телефона. OTA-апдейтер отключён = обновления только руками, и каждое OTA возвращает отключённые пакеты. Подавай это как выбор с названной ценой, не закапывай.
- **ADB на 5555 — plaintext.** Либо закрой (Developer options off, отозвать авторизации, reboot, убедиться что порт отказывает — `adb_diagnose` по `host:5555` или `network_scan`), либо явно скажи, что порт остаётся открыт и почему.

## Диагностика, которая действительно значит что-то

- `adb_shell(device_id="...", command="dumpsys cpuinfo")` и `adb_shell(device_id="...", command="ps -A -o PID,NAME,RSS --sort=-RSS")` — CPU и RSS по процессам (фильтруй вывод сам: пайпы запрещены, вывод режется по 8 KB — бери верх списка).
- **Игнорируй `load average` на MediaTek/MStar.** На холостом ТВ он стоит на 50–70: так считаются uninterruptible kernel threads видеотракта (scaler, audio, HDMI Rx). До и после чистки он не меняется. Суди по RSS/CPU процессов и `MemFree`/`MemAvailable`.
- `MemFree` выглядит пугающе (50–80 MB на 1.5–2 GB ТВ), а `MemAvailable` (700+ MB) здоров — это кеш делает свою работу.

## Доказательства: какой пакет — рекламный/телеметрийный путь

Раньше это доказывали разбором APK на хосте с `adb` (выгрузка APK и локальный `strings` по dex). **В Pots такого сценария нет:** в приложении нет бинарника `adb` и нет выгрузки файлов с устройства, а песочница — не хост с Android SDK (если сомневаешься — `command -v adb` через `execute_shell_command`).

Что реально доступно через `adb_shell`:

- `adb_shell(device_id="...", command="pm path <pkg>")` — путь APK (`package:/system/priv-app/X/X.apk`).
- `adb_shell(device_id="...", command="dumpsys package <pkg>")` — разрешения, сервисы, ресиверы, провайдеры, иногда intent-фильтры рекламных/аналитических сервисов.
- Встроенная таблица хостов ниже (раздел «Xiaomi / Mi TV specifics») — результат разбора APK на десктопе, проверенная справка; ссылайся на неё как на справку, а не как на свежий замер с этого ТВ.
- `adb_shell(device_id="...", command="getprop")` — `ota`/`build.date`/`sys.boot.reason`: `reboot,ota` значит, что вендорское обновление приземлилось и вернуло отключённые пакеты.

Если владельцу нужно доказательство именно из APK текущей ревизии — честно скажи, что это отдельный сценарий на компьютере с `adb`, не в Pots.

## Подводные камни

- После вендорского OTA отключённые пакеты возвращаются, и HOME может вернуться к стоковому лончеру. Перепроверь `pm list packages -d` и повтори; плановая проверка дешевле, чем заметить через месяцы.
- `pm clear <launcher>` убирает осиротевшие строки рекомендаций после отключения питающего их приложения, но сбрасывает раскладку иконок.
- `dumpsys` в пайпе печатает `Failed to write while dumping service ...: Broken pipe` — здесь пайпов нет, но и сам вывод режется по 8 KB: широкие дампы (весь `dumpsys package`) обрежутся, задавай узкие запросы.
- Не перезагружай ТВ, который служит монитором, без плана восстановления: часть наборов пересогласует EDID при загрузке, и хост откатится на более низкий режим. Знай физическое восстановление (переподключить кабель) заранее; если владелец не готов — отложи перезагрузку и скажи об этом.
- Имена пакетов различаются даже между ревизиями прошивки одной модели. Читай фактический `pm list packages` этого устройства; не вставляй чужой список целиком.
- Пакеты, которые есть в `pm list packages -u`, но отсутствуют в `pm list packages`, уже удалены для user 0 — оставь их в покое, не «переотключай».

## Отчёт

Отчитайся: что отключено по уровням, `MemFree`/`MemAvailable` до и после, keep-list перепроверен включённым, одну-две вещи, которых пользователь заметит. Применённое состояние запиши `obsidian_write_note` (статус, список пакетов, проверка, что сознательно не тронуто) и сохрани сырые снимки в `~/tv-cleanup/<date>/`, если доступна запись в песочнице. Не выдумывай выводы: каждая строка отчёта — из фактического ответа `adb_shell`.

## Xiaomi / Mi TV specifics (встроенная справка)

Группы пакетов, наблюдавшиеся на MiTV-MOOQ1 (tarzan) / MOOQ0 (croods), Android TV 10–11. Имена меняются от прошивки к прошивке — подтверждай каждый `pm list packages` перед применением.

### Tier 0 — без потери функциональности

Телеметрия / реклама / партнёрская обвязка:

```
com.miui.tv.analytics              # телеметрия, mitv.tracking.miui.com
com.xiaomi.statistic               # статистика + клиент Xiaomi-аккаунта
com.xiaomi.tvqs.overseas           # «TV quality service» телеметрия — часть списков оставляет его ради ресиверов quick settings
com.google.android.feedback        # отчёты о падениях
com.xm.webcontent                  # промо-веб-контент
android.autoinstalls.config.xiaomi.amelie   # автоустановка партнёрских APK
com.xiaomi.floatingframe           # плавающий промо-оверлей (может уже быть удалён для user 0)
fusion.android.tv.demo             # демо-цикл для витрин
com.mstar.android.tv.disclaimercustomization
com.xiaomo.tv.milegal              # юридические/приватностные экраны
com.xiaomi.mitv.tvmanager          # «TV Manager» — ускорялка, дублирующая утилита
com.xiaomi.mimusic2                # Mi Music (мертво в РФ)
com.google.android.play.games
com.google.android.videos          # Play Movies (мертво в РФ)
com.jio.web.androidtv              # предустановка JioTV
```

### Tier 1 — PatchWall и его спутники (основной выигрыш)

```
com.mitv.tvhome.atv        # лончер PatchWall — реклама + рекомендации
com.mitv.tvhome.michannel  # рекомендательные каналы Mi
com.mitv.tvhome.mitvplus   # FAST-каналы Mi TV+
com.mitv.dream             # скринсейвер MiDream (сначала переназначь screensaver_components)
com.mitv.milinkservice     # Mi Cast
com.xiaomi.mitv.smartshare # приёмник Miracast
com.xiaomi.wfdsinkhelperservice
```

Цена: кнопка PatchWall (четыре квадрата) на пульте ничего не делает; Mi Cast / Miracast зеркалирование пропадает (Chromecast через `com.google.android.apps.mediashell` — отдельная история, он выживает).

### Tier 2 — решение, а не дефолт

```
com.xiaomi.mitv.updateservice  # OTA, ~45 MB RSS, будит ТВ ночью
com.google.android.katniss     # Google Assistant, два процесса, ~120 MB — убивает микрофон пульта
com.google.android.apps.mediashell   # встроенный Chromecast
com.google.android.tvrecommendations # строка рекомендаций
com.google.android.backdrop          # ambient-скринсейвер
com.google.android.youtube.tvmusic
com.mitv.tvlock                      # родительский PIN
com.mediatek.wwtv.webview            # HbbTV red-button сервисы
```

### Tier 3 — стоковый лончер, в последнюю очередь

`com.google.android.tvlauncher` — отключать только после того, как установлен и подтверждён как HOME заменитель (`dumpsys activity activities`, строка `mResumedActivity`). `com.android.tv.settings/.system.FallbackHome` — страховка; **никогда** не отключать.

### Не трогать

```
com.mediatek.tvinput          # HDMI 1-3, AV, component, SCART, тюнер
com.mediatek.tv.service       # ядро ТВ-сервисов, TVRemoteServiceAgent, Netflix key
com.mediatek.wwtv.tvcenter    # Live TV / HDMI окно (com.mitv.livetv.tv.MainActivity)
mitv.service, com.mediatek.network, com.mediatek.wwtv.setupwizard
com.xiaomi.android.tvsetup.partnercustomizer   # BleRcActivity = сопряжение BT-пульта
com.mi.bluetooth, com.android.bluetooth
com.android.tv.settings       # Настройки + FallbackHome
com.google.android.gms / gsf / vending          # Play services и магазин
com.google.android.inputmethod.latin           # Gboard
com.mitv.overseaservice       # хостит netflixService
```

### Хосты, виденные внутри APK

| Пакет | Хосты |
|---|---|
| PatchWall | `googleads.g.doubleclick.net`, `pubads.g.doubleclick.net`, `pagead2.googlesyndication.com`, `ow.pubmatic.com`, `imasdk.googleapis.com`, `ru-pay`/`rubss`/`inbss.tv.global.mi.com`, `c.id.mi.com`, `threeplr-dtid-0.api.amazonvideo.com` |
| analytics | `mitv.tracking.miui.com`, `sdkconfig.ad.xiaomi.com`, `app-measurement.com`, crashlytics |
| statistic | `api.account.xiaomi.com`, `api.device.xiaomi.net`, `milink.pandora.xiaomi.com`, `*.micloud.xiaomi.net` |
| updater | `noregion.xiaomi.com`, `patchwall-atv.firebaseio.com` |
| TvQS | Firebase / `app-measurement.com` |

Полезный набор для DNS-блокировки, если в сети есть резолвер: хосты выше плюс `*.tv.global.mi.com`.

### Лончеры, если стоковый надо убрать

| Вариант | Компромисс на 1.5–2 GB ТВ |
|---|---|
| CleanYourTV launcher (`com.gathin.tvhome`, ~575 KB, без сети и сервисов) | лучший на малой RAM, есть меню Inputs для HDMI/AV/Live TV; надо собрать (JDK 17–22 + SDK 34) или взять community-сборку |
| Projectivy | есть в Play Store, отполирован, но тяжелее и лезет в сеть за обоями |
| FLauncher (FOSS, Flutter) | лёгкий UI, но Flutter-рантайм на слабом SoC, меню Inputs из коробки нет |

Кнопки пульта (Netflix/Okko/ivi/KinoPoisk) работают, пока включены их целевые пакеты; маппинг через key-сервис на части моделей стоит удержания автоповтора громкости — не включай сервис, пока владелец не попросит маппинг.

### Заметки по прошивкам

- Netflix на части сборок, будучи отключённым, включается обратно после перезагрузки (наблюдатель внутри `com.mediatek.tv.service`); на других остаётся выключенным. Проверяй после перезагрузки, а не предполагай.
- `com.duokan.factorytest` объявляет HOME с тем же приоритетом, что и заменитель лончера — отключи его до смены лончера, иначе HOME может уехать на заводской тест.
- Актуальные списки обезжиривания по моделям: CleanYourTV (`Gathin23/cleanyourtv`, `examples/<model>/debloat.txt` и `docs/devices/<model>.md` с заметками по конкретным экземплярам). Читай заметки по устройству, а не только список — там записано, что реально уцелело после перезагрузки.
