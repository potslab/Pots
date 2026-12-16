# Синхронизация с GitHub

Репозиторий: **https://github.com/potslab/Pots** (публичный).

Ветка `main` на GitHub — самая полная ветка разработки. Локально она может
называться иначе: исторически это `release/3.22.x`, а базовая линия релизов
живёт на colife в `/home/comp/Projects/pots-release`. Поэтому перед любым
пушем сверяйтесь, что пушите именно ту ветку, которую считаете основной.

## Что где лежит

| Место | Роль |
|---|---|
| `potslab/Pots@main` | публичное зеркало, самая полная ветка |
| `colife:/home/comp/Projects/pots-release@main` | базовая линия релиза, там работают агенты compy |
| локальный `release/3.22.x` | рабочая ветка на zoomarchy |
| `origin` = `pusi-os/pots` | старый аккаунт, доступа нет, не пушить |

## Ежедневный цикл

```bash
cd /run/media/al/ARCHIVE/code/pusi/apps/pots

# 1. забрать чужую работу до своей правки
git fetch colife main
git log --oneline HEAD..colife/main     # что появилось у команды
git merge colife/main

# 2. своя правка, гейт, коммит
#    ... правки ...
export JAVA_HOME="$HOME/.gradle/jdks/jdk-21.0.13+9"
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew --no-daemon --no-parallel --max-workers=1 spotlessApply
./gradlew --no-daemon --no-parallel --max-workers=1 :composeApp:desktopTest

# 3. забрать автоправки CI, если он уже успел закоммитить
git fetch potslab main
git merge --ff-only potslab/main

# 4. публикация
git push potslab release/3.22.x:main
```

## Ловушка автокоммита CI

`Unit Tests` (`.github/workflows/test.yml`) на каждый push в `main` прогоняет
`spotlessApply` и `:screenshotTests:updateScreenshots`, а затем сам коммитит
результат с сообщением `Auto-fix: ... [skip ci]` и пушит обратно.

Из этого следует:

- **Не пушьте следующий коммит, пока CI не закончил.** Иначе его шаг
  «Commit and push changes» падает, потому что ветка уже ушла вперёд.
- Перед следующим пушем всегда `git fetch potslab main && git merge --ff-only`.
- Шаг пропускается для коммитов с `[skip ci]` и для коммитов бота, поэтому
  петли нет.

## Что CI делает и чего не делает

`Unit Tests` — единственный воркфлоу, который запускается на push в `main`:

| Джоб | Что проверяет |
|---|---|
| `test` | spotless, скриншот-тесты, `:composeApp:desktopTest`, автокоммит форматирования |
| `android` | собирает FOSS debug APK и проверяет, что в него попал бандл веб-панели |

Остальные воркфлоу запускаются только вручную или по тегу: `release.yml` (по
тегу `v*`), `aur.yml`, `flatpak.yml`, `play-store.yml`, `winget.yml`,
`adi-registration.yml`. `static.yml` (GitHub Pages) отключён: сайт живёт на
pots.guru, а WASM-сборка в CI слишком дорогая.

Релизных APK на GitHub пока нет — но механизм готов: по push тега `v*`
(и только тогда, см. ниже) `release.yml` собирает только Android/Linux/Windows: APK, MSI, DEB, RPM,
AppImage, tar и Flatpak, подписывает APK тем же FOSS-ключом и публикует
GitHub Release ассетами. macOS/DMG в пайплайне нет. Ручной `workflow_dispatch` на ветке собирает
те же артефакты, но GitHub Release **не создаёт**: релизная джоба запускается
только при push тега `v*` или при явных `create_release=true` и
`release_tag=v…`, причём тег обязан указывать ровно на коммит этого запуска.
Скрипт `scripts/pots-publish-sync/pots_publish_sync.py` добавлен в репозиторий:
он забирает только опубликованный стабильный GitHub Release, проверяет
размеры/SHA-256/сертификат APK и атомарно обновляет `manifest.json`. Инструкция
по установке — `scripts/pots-publish-sync/README.md`. На VPS и colife он пока
не установлен; текущая публикация pots.guru — вручную через colife
(`/home/comp/.hermes/scripts/pots_publish.py`, живой манифест 3.22.11/255).

Last verified: 2026-12-16 — release.yml собирает только Android/Linux/Windows; pots-publish-sync добавлен в репозиторий, на VPS не установлен, живую публикацию выполняет colife pots_publish.py.

## Подпись коммитов

Все коммиты подписываются аккаунтом `potslab`:

```bash
git config user.name  "potslab"
git config user.email "362434179+potslab@users.noreply.github.com"
```

Noreply-адрес привязан к аккаунту, поэтому GitHub показывает автором
`potslab`, а не «unlinked». Коммиты, сделанные до 2026-12-02, подписаны
`teletonn` — их история не переписывалась.

## Секреты

Токен лежит в `~/.hermes/.env` (`GITHUB_TOKEN`, chmod 600) и в gh как
аккаунт `potslab`. `gh auth setup-git` настроен, поэтому `git push` по HTTPS
работает без пароля.

В репозитории намеренно **отслеживается** `androidApp/foss-release.keystore`:
это публичная подпись FOSS-сборок, а не секрет. Play-ключ, `.env`,
`local.properties` и прочие личные ключи перечислены в `.gitignore` и в
репозиторий не попадают.

## Подпись APK: один ключ на все каналы

Все APK, которые собираются и здесь, и в CI, подписываются **одним** ключом.
Иначе Android откажется ставить обновление поверх установленной версии
(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).

| Канал | Ключ | Отпечаток SHA-256 |
|---|---|---|
| `release.yml` в CI | `androidApp/foss-release.keystore`, alias `pots-foss` | `74a50246…969c4d` |
| `scripts/publish-apk.sh` (дашборд) | тот же ключ (с 2026-12-02) | `74a50246…969c4d` |
| `POTS_DEBUG_SIGNING=1` | `$ANDROID_USER_HOME/debug.keystore` | `5179df58…c736fc` |

Сертификат: `CN=Pots FOSS Release, OU=Pusi, O=Pusi, C=RU`.

Проверка перед установкой и публикацией:

```bash
AS="$HOME/Android/Sdk/build-tools/36.0.0/apksigner"
"$AS" verify --print-certs androidApp/build/outputs/apk/foss/release/androidApp-foss-release.apk \
  | grep 'SHA-256'
# должно быть 74a50246d414fca6bb323af8814419c3a8e239ea778be6d0e50f132a8b969c4d
```

Скрипт `publish-apk.sh` сверяет отпечаток сам и падает, если Gradle подписал
чем-то другим. `release.yml` делает то же самое шагом
«Verify APK signing certificate».

**Переход со старой debug-подписи.** Сборки, сделанные до 2026-12-02 через
дашборд, подписаны debug-ключом. Поверх них foss-подписанный APK не встанет:
нужно один раз удалить приложение. Дальше все обновления ставятся нормально.

## GitHub Actions: что включено

| Воркфлоу | Состояние | Что делает |
|---|---|---|
| `release.yml` | включён | по тегу `v*`: APK (Android), MSI (Windows), DEB, RPM, AppImage, tar, Flatpak (Linux); macOS/DMG не собираются |
| `aur.yml` | включён | публикация в AUR |
| `test.yml` | включён | spotless, скриншот-тесты, desktopTest, сборка debug APK |
| `static.yml` (Pages) | **выключен** | сайт живёт на pots.guru, WASM-сборка в CI слишком дорогая |
| `flatpak.yml`, `play-store.yml`, `winget.yml`, `adi-registration.yml` | **выключены** | не входят в набор «Android, Windows, macOS, Linux, AUR» |

Выключение сделано на уровне репозитория, файлы воркфлоу остались в дереве:
включить обратно — `gh api -X PUT repos/potslab/Pots/actions/workflows/<file>/enable`.

## Известные расхождения

- `AppUpdate.kt` ходит за релизами на `api.github.com/repos/pusi-os/pots`,
  то есть на старый аккаунт. Пока релизов на `potslab` нет, это неважно, но
  при переезде релизов константу нужно поменять на `potslab/Pots`.
- `docs/getting-started.md` предлагает `brew install --cask pusi-os/tap/pots`
  и `winget install pusi-os.Pots`. Это отдельные каналы распространения со
  своими идентификаторами, они не переименовываются вместе с репозиторием.