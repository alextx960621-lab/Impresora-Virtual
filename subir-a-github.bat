@echo off
setlocal EnableExtensions EnableDelayedExpansion
chcp 65001 >nul 2>&1
title Subir Impresora Virtual a GitHub
cd /d "%~dp0"

set "REPO=https://github.com/alextx960621-lab/Impresora-Virtual.git"
set "WEB=https://github.com/alextx960621-lab/Impresora-Virtual"

echo ================================================
echo   Impresora Virtual - subir cambios a GitHub
echo   Repositorio: %WEB%
echo ================================================
echo.

where git >nul 2>&1
if errorlevel 1 (
  echo ERROR: no se encontro Git.
  echo Instalalo desde https://git-scm.com/download/win ^(todo en "Siguiente"^) y vuelve a abrir este archivo.
  echo.
  pause
  exit /b 1
)

if not exist "app\build.gradle.kts" (
  echo ERROR: este archivo tiene que estar en la carpeta principal del proyecto,
  echo junto a "gradlew" y a la carpeta "app". No lo muevas.
  echo.
  pause
  exit /b 1
)

if not exist ".git" (
  echo Primera vez en esta carpeta: preparando el repositorio...
  git init >nul
  git symbolic-ref HEAD refs/heads/main
)

git remote get-url origin >nul 2>&1
if errorlevel 1 (
  git remote add origin %REPO%
) else (
  git remote set-url origin %REPO%
)

rem Git necesita saber quien firma los cambios (se pide una sola vez y queda guardado en este proyecto).
set "GN="
for /f "delims=" %%a in ('git config user.name 2^>nul') do set "GN=%%a"
if not defined GN (
  set /p GN=Escribe tu nombre para firmar los cambios: 
  git config user.name "!GN!"
)
set "GE="
for /f "delims=" %%a in ('git config user.email 2^>nul') do set "GE=%%a"
if not defined GE (
  set /p GE=Escribe tu correo ^(el de tu cuenta de GitHub^): 
  git config user.email "!GE!"
)

echo.
echo Revisando cambios...
git add -A
git diff --cached --quiet
if errorlevel 1 (
  git status --short
  echo.
  set "MSG="
  set /p MSG=Describe el cambio en pocas palabras ^(Enter = "Actualizacion"^): 
  if not defined MSG set "MSG=Actualizacion"
  git commit -q -m "!MSG!"
  if errorlevel 1 (
    echo.
    echo ERROR: no se pudo guardar el cambio. Revisa el mensaje de arriba.
    pause
    exit /b 1
  )
) else (
  echo No hay archivos nuevos ni modificados desde la ultima vez.
)

git branch -M main

echo.
echo Subiendo a GitHub...
echo ^(Si es la primera vez, se abrira el navegador para que inicies sesion en GitHub.^)
git push -u origin main
if errorlevel 1 (
  echo.
  echo GitHub rechazo el envio. Probando a traer primero lo que ya hay en GitHub...
  git pull --rebase origin main
  if errorlevel 1 (
    git rebase --abort >nul 2>&1
    echo.
    echo ERROR: hay cambios distintos en GitHub y en esta carpeta que no se pueden unir solos.
    echo Copia el mensaje de arriba y pasaselo a quien te ayuda con el proyecto.
    pause
    exit /b 1
  )
  git push -u origin main
  if errorlevel 1 (
    echo.
    echo ERROR: no se pudo subir. Revisa tu internet y que hayas iniciado sesion en GitHub.
    pause
    exit /b 1
  )
)

echo.
echo ================================================
echo   LISTO: los cambios ya estan en GitHub.
echo   GitHub compila el APK solo ^(unos 5 a 10 minutos^).
echo   Para bajarlo: Actions ^> ultimo "Compilar APK" con visto verde ^> Artifacts.
echo ================================================
start "" "%WEB%/actions"
echo.
pause
