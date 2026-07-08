@echo off
setlocal
set ROOT=%~dp0
mkdir "%ROOT%out" 2>nul

echo Building C risk engine...
gcc -O3 -std=c11 -Wall -Wextra -o "%ROOT%src\c\risk_engine.exe" "%ROOT%src\c\risk_engine.c" -lm
if errorlevel 1 exit /b 1

echo Building JNI native library...
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot
"%JAVA_HOME%\bin\javac" -h "%ROOT%src\c" -d "%ROOT%out" "%ROOT%src\java\com\nse\prism\PrismNativeEngine.java"
if errorlevel 1 exit /b 1

gcc -shared -I"%ROOT%src\c" -I"%JAVA_HOME%\include" -I"%JAVA_HOME%\include\win32" -o "%ROOT%out\prism_native.dll" "%ROOT%src\c\prism_jni.c"
if errorlevel 1 exit /b 1

echo Building Java web app...
"%JAVA_HOME%\bin\javac" -source 8 -target 8 -cp "%ROOT%out" -d "%ROOT%out" "%ROOT%src\java\com\nse\prism\PrismNativeEngine.java" "%ROOT%src\java\com\nse\prism\PrismOracleRepository.java" "%ROOT%src\java\com\nse\prism\PrismWebServer.java"
if errorlevel 1 exit /b 1

echo Build complete.
