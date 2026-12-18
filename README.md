# GD Guardián

Lanzador y guardián de progreso para Geometry Dash (`com.robtopx.geometryjump`).
Kotlin, una sola Activity, vistas XML. Compila con **Gradle 7.5 + AGP 7.4.2 + SDK 33**.

## Estructura

```
GDGuardian/
├── .github/workflows/build.yml
├── .gitignore
├── settings.gradle
├── build.gradle
├── gradle.properties
└── app/
    ├── build.gradle
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/gdguard/launcher/
        │   ├── MainActivity.kt        UI, permisos, SAF, botones
        │   ├── GameWatcherService.kt  guardián (detecta cierre del juego)
        │   ├── BackupManager.kt       respaldar / listar / restaurar (+ _prerestore)
        │   ├── GameDir.kt             orígenes: File, SAF, root
        │   ├── RootShell.kt           su opcional
        │   ├── Diagnostics.kt         informe de rutas y explicación
        │   ├── Perms.kt, Prefs.kt, Config.kt
        └── res/ (layouts, strings, themes, iconos)
```

No hay `gradlew` ni `gradle-wrapper.jar` (el jar es binario). El workflow descarga Gradle 7.5 y ejecuta `gradle assembleDebug`.

## Compilar en GitHub y bajar el APK

1. Crea un repo vacío en GitHub (p. ej. `GDGuardian`).
2. Desde la carpeta del proyecto:
   ```
   git init
   git add .
   git commit -m "GD Guardian"
   git branch -M main
   git remote add origin https://github.com/TU_USUARIO/GDGuardian.git
   git push -u origin main
   ```
   (`.github/workflows/build.yml` va incluido; es una carpeta oculta, comprueba que `git add .` la subió.)
3. Pestaña **Actions** → workflow **Build APK** (se lanza solo con el push; también con *Run workflow*).
4. Cuando termine en verde, entra a la ejecución → sección **Artifacts** → `GDGuardian-debug-apk` → descarga el zip y extrae `app-debug.apk`.
5. Instálalo en LineageOS PC (`adb install app-debug.apk` o abriéndolo).

## Uso

1. **Conceder acceso a todos los archivos** → necesario para escribir `/sdcard/BackupsGD`. Si no lo concedes, usa la carpeta propia de la app (la ruta real se muestra en el diagnóstico).
2. **Conceder acceso de uso** → necesario para detectar el cierre del juego.
3. **Activar guardián** y juega. Cuando el juego pasa a segundo plano, espera 2,5 s y respalda en `/sdcard/BackupsGD/auto_AAAA-MM-DD_HH-MM-SS/`.
4. Opcional: **Conceder carpeta del juego (SAF)** y/o **Modo root**.
5. **Ejecutar diagnóstico** para ver qué rutas existen y por qué.

Los respaldos automáticos idénticos al anterior no se guardan y se conservan los últimos 30. Cada restauración guarda antes el estado actual en `_prerestore/pre_<fecha>/`.

## Limitaciones (importante, léelo)

- **Sin root no se puede leer `/data/data/com.robtopx.geometryjump/`.** Cada app corre con su propio usuario de Linux, la carpeta es 0700 y SELinux la aísla. Con permisos de almacenamiento, SAF o `adb shell` sigue sin ser posible.
- **Lo único que puede respaldarse sin root** son archivos que el juego escriba en `/sdcard/Android/data/com.robtopx.geometryjump/`. Si GD guarda solo en `/data/data` (lo normal), ese directorio no tendrá los `.dat` y la app dirá «sin .dat». El diagnóstico lo confirma.
- **SAF sobre `Android/data`**: Android 11–12 lo permite solo con trucos y según el fabricante; **Android 13+ lo bloquea** en el selector. La app lo avisa.
- **Detección de cierre**: `ActivityLifecycleCallbacks` y `ProcessLifecycleOwner` solo observan la propia app, no otra. Por eso se usa `UsageStatsManager` (permiso «Acceso de uso»). Detecta el paso a segundo plano, no la muerte del proceso.
- **Modo root**: en tu equipo `su -c ls /data/data/...` daba «Invalid argument», o sea que probablemente no hay root real. La app comprueba `su -c id` = `uid=0` antes de activarlo; si no, lo rechaza.
- Si el juego **no llega a escribir** sus `.dat` antes de que lo cierres, no hay nada que copiar: ningún respaldo externo puede arreglarlo.

## Recomendación

Crea una cuenta de RobTop en el juego y usa **Guardar** (nube) como respaldo adicional. Sal del juego con su menú o el botón Atrás en lugar de deslizar desde recientes.

*Este proyecto no se ha podido compilar en el entorno donde se generó (sin Android SDK ni red para dependencias); la primera ejecución en GitHub Actions es la verificación real.*
