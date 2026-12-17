@echo off
rem SYS-MRI offline bundle launcher (D-133): bundled JRE, CVE bundle, BOM table.
rem Environment variables you set yourself (SYSMRI_VULN, SYSMRI_BOMS, SYSMRI_FONT, JAVA_OPTS) win.
rem Memory: set SYSMRI_JAVA_OPTS=-Xmx4g (comes after JAVA_OPTS, so it wins; the run screen passes it on to each analysis).
setlocal
set "HERE=%~dp0"
rem Java: SYSMRI_JAVA, then jre\ here, then the separately delivered ..\sysmri-jre\ (D-141), then JAVA_HOME, then PATH.
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java.exe"
if exist "%HERE%..\sysmri-jre\bin\java.exe" set "JAVA=%HERE%..\sysmri-jre\bin\java.exe"
if exist "%HERE%jre\bin\java.exe" set "JAVA=%HERE%jre\bin\java.exe"
if defined SYSMRI_JAVA set "JAVA=%SYSMRI_JAVA%"
if "%JAVA%"=="java" where java >nul 2>nul || (
  echo Java 21 not found. Unzip sysmri-jre-*.zip next to this folder so that ..\sysmri-jre\bin\java.exe exists, or set SYSMRI_JAVA.
  exit /b 9
)
if not defined SYSMRI_VULN set "SYSMRI_VULN=%HERE%data\sysmri-vuln.tsv.gz"
if not defined SYSMRI_BOMS set "SYSMRI_BOMS=%HERE%data\sysmri-bom.txt.gz"
rem PDF Korean font: Windows Malgun Gothic first; the bundled NanumGothic only when Malgun is missing.
if not defined SYSMRI_FONT if not exist "%WINDIR%\Fonts\malgun.ttf" set "SYSMRI_FONT=%HERE%fonts\NanumGothic-Regular.ttf,%HERE%fonts\NanumGothic-Bold.ttf"
"%JAVA%" %JAVA_OPTS% %SYSMRI_JAVA_OPTS% -Dfile.encoding=UTF-8 -cp "%HERE%lib\*" io.github.drsmin.sysmri.app.cli.SysmriCli %*
exit /b %ERRORLEVEL%
