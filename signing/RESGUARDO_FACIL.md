# Respaldo fácil de Creador IA 360

## Dónde encontrarlo
La documentación pública de firma está en la carpeta `signing/`. El proyecto Gradle incluye `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties` y el wrapper JAR; por tanto, el wrapper ya está presente en esta rama.

## Seguridad: qué guardar y dónde
- En `signing/` solo se guardan instrucciones, huellas públicas verificadas y comprobaciones.
- El keystore original (.jks/.keystore) y sus contraseñas nunca deben subirse al repositorio, a un ZIP público ni a un commit.
- Conserva el keystore original cifrado en dos ubicaciones privadas bajo tu control. Guarda las contraseñas y el alias por separado en un gestor de contraseñas.
- Para compilación remota, configura en GitHub Actions Secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` y `ANDROID_KEY_PASSWORD`. Los valores no se pueden recuperar desde GitHub una vez guardados.

## Identidad de la app
- applicationId: `com.creadoria360.app`
- Versión de referencia: `1.7.0` (versionCode 7)
- La pantalla Ajustes incluye la tarjeta “Respaldo y seguridad”, que muestra el paquete, la versión instalada y la huella SHA-256 del certificado de firma, y permite compartir/guardar esos datos públicos.
- La huella de `identidad-publica.txt` permanece pendiente hasta compararla con el APK original o el keystore original. No inventar una huella.

## Compilar y actualizar
El workflow `.github/workflows/android-build.yml` compila una APK DEBUG y solo compila una APK release cuando están presentes los cuatro secretos de firma originales. Si faltan, la release se omite; la APK DEBUG no debe usarse para actualizar una instalación release. Para actualizar sobre la misma aplicación se requiere el mismo applicationId y el mismo certificado de firma; cambiar la clave puede provocar “conflicto de paquete”.

## Recuperación
1. Recuperar el keystore original desde una copia privada cifrada.
2. Verificar su certificado SHA-256 contra la huella obtenida de la instalación/APK original.
3. Configurar los cuatro GitHub Actions Secrets sin publicarlos.
4. Ejecutar el workflow y comprobar la firma del APK generado antes de instalar.
5. Mantener intactos los proyectos y datos existentes durante la actualización.

## Límite importante
La huella SHA-256 es pública y sirve para comparar certificados; no permite reconstruir una clave privada. Ni GitHub Actions ni la aplicación pueden recuperar automáticamente un keystore perdido. Si se pierden el original y todas sus copias, no se puede reproducir la misma firma.

## Estado comprobado
La rama contiene los scripts y archivos del Gradle Wrapper. La pantalla de identidad de firma está implementada en `MainActivity.kt`. El workflow ahora puede compilar; la firma de actualización sigue pendiente de identificar y configurar el keystore original. No se ha creado ni sustituido ninguna clave privada.
