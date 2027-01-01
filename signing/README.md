# Resguardo de firma y secretos — Creador IA 360

## Nueva identidad estable de publicación
Se generó una nueva llave de publicación para Creador IA 360. Esta llave será la identidad estable de firma para las versiones futuras.

- Archivo: `creadoria360-release.jks`
- Alias: `creadoria360-release`
- Certificado SHA-256: `67:C9:ED:15:90:DC:62:8C:02:17:40:4E:16:16:F5:4D:CE:DD:37:5F:88:90:46:C1:06:44:EC:E5:C5:ED:CA:DB`
- Próxima versión configurada: 1.8.2 (versionCode 10).

**La llave privada y sus contraseñas NO están en este repositorio.** El archivo JKS debe conservarse en dos copias privadas y seguras. Nunca regenerarlo para futuras compilaciones.

## GitHub Actions
Configurar en Settings > Secrets and variables > Actions los secretos:
- `ANDROID_KEYSTORE_BASE64`: contenido del archivo ANDROID_KEYSTORE_BASE64.txt.
- `ANDROID_KEYSTORE_PASSWORD`: contraseña del almacén.
- `ANDROID_KEY_ALIAS`: alias `creadoria360-release`.
- `ANDROID_KEY_PASSWORD`: contraseña de la clave.

El workflow compara el certificado con la huella SHA-256 indicada arriba antes de generar Release. No imprime secretos ni conserva el keystore temporal.

## Cambio de firma e instalación
Esta nueva llave NO coincide con el certificado de la versión previamente instalada. Android no permitirá actualizar esa instalación directamente. Para pasar a la nueva identidad:
1. Esperar a que el APK Release esté compilado y su firma se verifique.
2. Guardar cualquier dato local que se quiera conservar.
3. Desinstalar la versión anterior e instalar el APK Release nuevo.
4. Mantener la nueva llave y contraseñas de forma permanente para todas las versiones posteriores.

El usuario autorizó una nueva firma estable y confirmó que no tiene proyectos importantes que necesite conservar. Aun así, no desinstalar automáticamente ni afirmar que la app quedó instalada: la instalación requiere acción en el dispositivo del usuario.

## Seguridad
No subir archivos JKS, contraseñas, tokens ni contenido Base64 al repositorio. No incluir claves de proveedores IA en el APK. La llave de firma debe permanecer privada.
