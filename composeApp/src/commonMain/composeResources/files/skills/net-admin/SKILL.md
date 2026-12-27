---
name: net-admin
description: Сеть, сайт и сервер: LAN-диагностика, DNS/TCP/TLS/HTTP, порты, сертификаты, заголовки безопасности, роутер/ТВ/ADB, правка конфигов с бэкапом.
---

# Сеть и сервер

## Быстрая диагностика

1. **Имя** — `network_probe` (DNS A/AAAA) или `dig +short A example.com` в sandbox.
2. **Порт** — `network_probe` (TCP) или `nc -vz host port`; локально `ss -tulpn` (кто слушает).
3. **TLS** — `network_probe` (subject/issuer/SAN/срок/версия) или `openssl s_client -connect host:443 -servername host -brief`.
4. **HTTP** — `network_probe` (статус, редиректы, ключевые заголовки, security headers) или `curl -sS -D- -o /dev/null -L https://…`.
5. **Локальная сеть** — `network_scan` по `192.168.1.0/24` (только private ranges), затем точечный `network_probe` по найденным адресам.

## Типовые проблемы

| Симптом | Где смотреть |
|---|---|
| Не резолвится имя | DNS: `dig`, `/etc/resolv.conf`, split-horizon |
| Connection refused | сервис не слушает: `ss -tulpn`, лог юнита/контейнера |
| Timeout | маршрут/фаервол: `ip route`, `iptables -S`/`nft list ruleset`, порт в `network_scan` |
| Сертификат просрочен/не совпадает SAN | `network_probe` TLS: `not_after`, `sans`; перевыпуск/цепочка |
| 301/302-петля | `network_probe` redirects: схема, `www`, HSTS |
| Нет CORS/HSTS/CSP/X-Frame-Options | security headers в отчёте `network_probe` |
| ТВ/телефон не виден | `adb_list_devices`, `adb_diagnose`, `network_scan` на 5555 |

## Что реально доступно в sandbox

Универсальный набор — `ip`, `ss`, `dig`/`nslookup`, `curl`, `openssl`, `nc`, базовые утилиты POSIX. `nmap` и другие инструменты могут отсутствовать: проверь `command -v nmap` и не обещай то, чего нет; заменяй связкой `network_scan` + `network_probe` + `curl`/`openssl`.

## Правка конфигов

Всегда копия до правки: `cp file file.bak-$(date +%F)`. Затем одна правка, валидация синтаксиса (если у сервиса есть), `reload`, проверка через `network_probe`/`curl`, при ошибке — откат из бэкапа. Не перезапускай боевые сервисы без подтверждения владельца.

## Роутер, ТВ, ADB

Роутер: проверь шлюз `ip route`, доступность веб-панели `network_probe`, открытые порты `network_scan`. ТВ/Android: включи wireless debugging, `adb_list_devices` → `adb_diagnose` → `adb_shell`; помни про uid 2000 и подтверждения.

Результат (таблица «что → результат», найденные хосты/порты, изменения и бэкапы) сохрани в Obsidian.
