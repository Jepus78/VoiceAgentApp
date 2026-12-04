# VoiceAgentApp (Android + Gemini 2.5 Flash)

Asistente autónomo nativo de Android en Kotlin controlado por voz, con burbuja flotante animada, síntesis de voz (TTS) en español, control de pantalla mediante `AccessibilityService`, acceso a archivos y bucle agéntico con Function Calling conectado a la API de Google AI Studio (`gemini-2.5-flash`).

## Compilar en GitHub Actions

1. Sube todo el contenido de esta carpeta a un repositorio de GitHub (rama `main` o `master`).
2. El workflow `.github/workflows/build_apk.yml` se ejecutará automáticamente:
   - Configura JDK 17 y Gradle 8.9.
   - Genera `gradlew` y `gradle/wrapper/gradle-wrapper.jar` automáticamente si aún no están en el repo.
   - Ejecuta `./gradlew assembleDebug --stacktrace`.
   - Sube el APK resultante (`app-debug.apk`) como artefacto descargable en la pestaña **Actions**.

## Compilar localmente

Si tienes Gradle instalado en tu PC, ejecuta una sola vez en la raíz del proyecto:

```bash
gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
```

El APK quedará en `app/build/outputs/apk/debug/app-debug.apk`.
