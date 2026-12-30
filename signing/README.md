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

## Estado
Esta carpeta documenta el procedimiento seguro. Todavía no contiene una firma privada y no habilita por sí sola la firma automática: falta verificar cuál es el keystore original de Creador IA 360 y conectar los secretos al workflow de Android.
