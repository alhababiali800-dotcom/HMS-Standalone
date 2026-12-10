@echo off
setlocal
pushd "%~dp0" || exit /b 1

call :run "%~1"
set "result=%errorlevel%"
popd
exit /b %result%

:run
set "classes=out"
if /i "%~1"=="test" set "classes=out-test"
if not exist "%classes%" mkdir "%classes%" || exit /b 1

(
    for %%D in (gui models persistence ui utils) do (
        for %%F in ("src\%%D\*.java") do echo src/%%D/%%~nxF
    )
    if /i "%~1"=="test" (
        echo test/IntegrationTest.java
        echo test/FeatureIntegrationTest.java
    )
) > "%classes%\sources.txt"

javac --release 21 -encoding UTF-8 -sourcepath src -d "%classes%" "@%classes%\sources.txt" || exit /b 1
if /i "%~1"=="build" exit /b 0
if /i "%~1"=="test" (
    java -ea -cp "%classes%" IntegrationTest || exit /b 1
    java -ea -cp "%classes%" FeatureIntegrationTest || exit /b 1
    exit /b 0
)

java -cp "%classes%" ui.Main
exit /b %errorlevel%
