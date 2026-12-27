Pots Device Agent — автономный MCP-сервер на локальной сети
================================================================

Pots Device Agent позволяет вашему приложению Pots управлять этим устройством
по локальной сети (LAN): mTLS + pinning, MCP 2026-07-28 (и legacy initialize),
инструменты device_info, exec, files_list, files_read, process_list, network_info.
Агент привязан к одной установке Pots (провижининг-блок в provisioning.json).

В комплекте уже идёт свой runtime (jlink-образ JVM): устанавливать Java, Python,
Node или что-либо ещё НЕ нужно. Требуется только базовая система.

Приватность/права
-----------------
Агент НИКОГДА не повышает привилегии. Он работает ровно с правами того
пользователя, от которого установлен/запущен:
  * установка от root / Администратора → privilege=root|admin, служба/задача
    SYSTEM/root;
  * обычная пользовательская установка → privilege=user, автозапуск в сеансе
    этого пользователя.
Провижининг-блок содержит только публичные данные (публичный ключ контроллера,
сертификат, nonce, срок); приватный ключ Pots никогда не покидает телефон.

Linux (tar.gz)
--------------
  tar xzf pots-device-agent-<версия>-linux-amd64.tar.gz
  cd pots-device-agent
  ./install.sh --provisioning provisioning.json      # пользовательский режим
  sudo ./install.sh --system --provisioning provisioning.json   # системный (root)
Опции: --user/--system, --prefix DIR, --data-dir DIR, --unit-dir DIR, --no-start.
Без systemd на хосте: запустите вручную
  ./bin/pots-device-agent --data-dir "$HOME/.local/share/pots-agent"
Удаление: ./uninstall.sh [--user|--system] [--purge].

Linux (.deb)
------------
  sudo apt install ./pots-device-agent-<версия>-linux-amd64.deb   # или dpkg -i
Пакет ставит /opt/pots-device-agent, /usr/bin/pots-device-agent и systemd unit
pots-device-agent.service. Для провижининга скопируйте provisioning.json в
/var/lib/pots-device-agent/ (0600) и выполните:
  sudo systemctl enable --now pots-device-agent.service

Windows (zip)
-------------
Распакуйте архив целиком и в PowerShell:
  .\install.ps1 -ProvisioningFile .\provisioning.json
Без прав администратора — установка в %LOCALAPPDATA%\Programs\pots-device-agent,
данные в %LOCALAPPDATA%\.pots-agent, автозапуск при входе (Планировщик).
Из PowerShell от имени Администратора — установка в Program Files, данные в
%ProgramData%\pots-agent, автозадача SYSTEM при старте и правило брандмауэра
для TCP 47100 (профиль Private). Принудительно: -User или -System.
Брандмауэр: в пользовательском режиме правило добавить нельзя — при первом
запуске Windows Defender Firewall спросит про javaw.exe; до «Разрешить» (сеть
Private) LAN-эндпоинт недоступен. mDNS (UDP 5353) на Windows не открывается ни
в одном режиме: приложение Pots находит агента TCP-сканом подсети по порту 47100.
Удаление: .\uninstall.ps1 [-System] [-Purge].

Провижининг
-----------
provisioning.json выдаёт приложение Pots (Настройки → Контроль устройств) и
передаёт вместе с пакетом. Он действует 30 минут с момента выдачи — первый
запуск агента должен произойти в этом окне; дальше агент хранит свою
идентичность в agent-identity.json (0600) и перезапускается без TTL.

Ручной запуск и параметры
-------------------------
  pots-device-agent [--data-dir DIR] [--provisioning FILE] [--host 0.0.0.0]
                    [--port 47100] [--name NAME] [--no-mdns] [--version]
Те же параметры читаются из окружения: POTS_AGENT_DATA_DIR,
POTS_AGENT_PROVISIONING, POTS_AGENT_HOST, POTS_AGENT_PORT, POTS_AGENT_NAME,
POTS_AGENT_NO_MDNS=1.

Аудит: <data-dir>/audit.jsonl (каждый вызов инструмента).
