@echo off
rem Pots Device Agent launcher: runs the bundled JRE image next to this script.
setlocal
set "AGENT_DIR=%~dp0.."
if not exist "%AGENT_DIR%\runtime\bin\java.exe" (
  echo pots-device-agent: bundled runtime not found under %AGENT_DIR%\runtime 1>&2
  exit /b 127
)
"%AGENT_DIR%\runtime\bin\java.exe" %POTS_AGENT_JAVA_OPTS% -cp "%AGENT_DIR%\lib\*" com.pusios.pots.devicecontrol.DeviceAgentMain %*
