# Resguardo de firma y secretos — Creador IA 360

## Regla de seguridad
Este directorio contiene únicamente documentación y plantillas. **No subir aquí** archivos .jks, .keystore, contraseñas, alias privados, tokens ni archivos Base64 de una firma. El archivo .gitignore excluye esos materiales del repositorio.

## Firma de Android
La firma de una actualización debe usar exactamente el mismo keystore, alias y credenciales que la versión instalada anteriormente. Crear otra firma no recupera la anterior y puede causar el error «conflicto de paquete».

Mantén una copia del keystore original en dos ubicaciones privadas bajo tu control, cifradas y protegidas con contraseña. Conserva por separado, en un gestor de contraseñas, el alias, la contraseña del keystore y la contraseña de la clave. Comprueba que puedes descifrar y leer la copia de respaldo antes de depender de ella.

## Automatización con GitHub Actions
Cuando se configure la firma de versiones, se deberán cargar como GitHub Actions Secrets del repositorio:
- ANDROID_KEYSTORE_BASE64: contenido Base64 del keystore.
- ANDROID_KEYSTORE_PASSWORD: contraseña del almacén.
- ANDROID_KEY_ALIAS: alias de la clave.
- ANDROID_KEY_PASSWORD: contraseña de la clave.

El workflow deberá reconstruir el keystore temporalmente durante el job, firmar el APK y borrar el archivo temporal al finalizar. Los secretos no se deben imprimir en logs ni guardar como artefactos. Si faltan secretos, el build debe producir una APK de diagnóstico no firmada para distribución, o detener la publicación; nunca generar una identidad de firma nueva silenciosamente.

## Recuperación
GitHub Actions puede volver a usar secretos que ya estén configurados, pero no permite recuperar ni mostrar sus valores. ChatGPT tampoco puede reconstruir una clave privada perdida. Si se pierden el keystore original y todas sus copias, no existe una recuperación automática de esa misma firma.

## Claves de proveedores de IA
Las claves Gemini/OpenAI deben permanecer en el backend como secretos del proveedor. No incluirlas en el APK, en preferencias compartidas ni en este repositorio.

## Estado de verificación
La aplicación instalada de referencia (`com.creadoria360.app`, versión 1.8.1, versionCode 9) reporta el certificado SHA-256 `C9:AC:4E:9D:AE:F4:3C:AE:3D:5E:C2:E5:BC:28:41:BC:A2:1D:F0:3A:B6:38:CC:0E:6E:73:E0:40:DE:A0:82:31`. El workflow compara la llave de Release contra esta huella y bloquea la compilación firmada si no coincide. Las llaves revisadas previamente reportaron `F1:20:...`, que no coincide; aún falta localizar y verificar una copia original que produzca exactamente la huella de la app instalada. No configurar ni reemplazar secretos hasta confirmar esa coincidencia.
