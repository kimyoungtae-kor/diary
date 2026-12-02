@echo off
setlocal

pushd "%~dp0frontend"
if errorlevel 1 exit /b 1
call npm ci --no-audit --no-fund
if errorlevel 1 goto failed
call npm run build
if errorlevel 1 goto failed
popd

pushd "%~dp0backend"
if errorlevel 1 exit /b 1
call gradlew.bat --no-daemon bootJar
if errorlevel 1 goto failed
if not defined PDS_PORT set "PDS_PORT=4193"
echo PDS Diary: http://127.0.0.1:%PDS_PORT%/
java -jar "build\libs\pds-diary-0.1.0.jar" "--spring.config.import=optional:file:../.env[.properties]"
set "pdsExitCode=%ERRORLEVEL%"
popd
exit /b %pdsExitCode%

:failed
popd
exit /b 1
