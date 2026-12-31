# Creador IA 360

Aplicación Android independiente para planificación y creación asistida de contenido audiovisual, películas, miniseries y publicaciones para redes. Este repositorio corresponde a **Creador IA 360** y no debe confundirse ni fusionarse con **Video IA Creator 2.1**.

## Estado de la rama

- Rama de desarrollo: `version-1.8.0`
- Versión Android: `1.8.0`
- `versionCode`: `8`
- `applicationId`: `com.creadoria360.app`
- `minSdk`: 26 (Android 8.0)
- `compileSdk` / `targetSdk`: 35
- Java y Kotlin JVM target: 17
- Gradle: 8.9

La compilación Debug de GitHub Actions #172 se completó correctamente en el commit `034d9d89775bdca464d5d24aaf352413e58203a5` (artefacto `Creador-IA-360-v1.8.0-debug`, ID `18293628531`, tamaño aproximado 17.1 MB). Las 11 pruebas del backend pasaron y `assembleDebug` terminó correctamente. El artefacto Debug no está firmado como Release porque faltan los secretos de la clave original. Esto confirma la compilación, no una prueba de instalación o funcionamiento en un dispositivo físico.

## Áreas funcionales

La aplicación integra herramientas para guiones y escenas, desarrollo de películas y miniseries, biblia de producción, continuidad, storyboard y planos, planificación y coordinación de rodaje, casting, presupuesto, postproducción, doblaje, música, sonido, promoción, distribución, derechos, campañas, publicación y análisis. La disponibilidad de cada función y de cada proveedor depende de su configuración y de los recursos realmente conectados.

## Compilar Android

Requisitos: JDK 17, Android SDK compatible con API 35 y Gradle Wrapper incluido en el repositorio.

```bash
./gradlew --version
./gradlew --no-daemon -Pandroid.useAndroidX=true assembleDebug
```

El APK Debug se genera en:

```
app/build/outputs/apk/debug/
```

En Windows se puede usar `gradlew.bat`.

## Firma de actualización

**No se debe crear ni usar una clave de firma sustituta para actualizar una instalación existente.** Android requiere que la actualización use el mismo certificado de firma de la aplicación instalada.

El workflow reconoce estos GitHub Actions Secrets:
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Solo debe configurarse el keystore original de Creador IA 360. Si no están presentes todos los secretos, el workflow omite Release y no genera una clave nueva. La huella SHA-256 del certificado original continúa pendiente de verificación.

Consulta [signing/README.md](signing/README.md) antes de configurar la firma. Nunca subas keystores, contraseñas, tokens ni claves privadas al repositorio.

## Backend opcional para IA

El backend Node.js se encuentra en `backend/`. Expone:
- `GET /health` (requiere el token de acceso cuando el servidor ya está configurado)
- `POST /api/gemini`
- `POST /api/openai`

Las claves de Gemini y OpenAI deben permanecer como variables privadas del servidor, nunca dentro del APK o del código Android. Las llamadas externas pueden generar cargos; el repositorio no incluye alojamiento ni garantiza cuotas gratuitas. Antes de publicar el backend, usa HTTPS y revisa las medidas de autenticación, cuotas y protección contra abuso.

Consulta [backend/README.md](backend/README.md) y `backend/.env.example`.

## Proyecto y datos

- Mantener Creador IA 360 separado de Video IA Creator 2.1.
- No reemplazar los ZIP históricos: sirven como referencias de versiones anteriores.
- No tratar un APK Debug como actualización compatible hasta verificar su certificado.
- Proteger proyectos, datos y respaldos antes de cualquier instalación o migración.
- El objetivo de presupuesto inicial es $0 MXN; cualquier servicio externo de pago debe permanecer desactivado hasta que se autorice.

## Historial y artefactos

Los APK de diagnóstico se publican como artefactos de GitHub Actions. Un artefacto Debug no equivale a una versión Release firmada para distribución.
