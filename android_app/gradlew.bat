@echo off
setlocal

set DIRNAME=%~dp0
if "%DIRNAME%" == "" set DIRNAME=.

if defined JAVA_HOME (
    set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
) else if exist "C:\Program Files\Microsoft\jdk-17.0.21.21-hotspot\bin\java.exe" (
    set "JAVA_HOME=C:\Program Files\Microsoft\jdk-17.0.21.21-hotspot"
    set "JAVA_EXE=C:\Program Files\Microsoft\jdk-17.0.21.21-hotspot\bin\java.exe"
) else (
    set "JAVA_EXE=java.exe"
)

set "CLASSPATH=%DIRNAME%gradle\wrapper\gradle-wrapper.jar"
"%JAVA_EXE%" -Xmx64m -Xms64m -classpath "%CLASSPATH%" org.gradle.wrapper.GradleWrapperMain %*

