# Respaldo fácil de Creador IA 360

## Dónde encontrarlo
La documentación y el inventario público de identidad se guardan aquí:
`signing/`

Este directorio debe contener únicamente documentación, huellas públicas y comprobaciones. Nunca se debe subir aquí el keystore privado, su contraseña, el alias secreto ni el Base64.

## Estructura recomendada
- `signing/README.md`: reglas de seguridad y recuperación.
- `signing/RESGUARDO_FACIL.md`: este procedimiento.
- `signing/identidad-publica.txt`: paquete, versión y huella SHA-256 pública de la firma una vez obtenida desde el APK original.
- Copia privada cifrada del keystore: fuera del repositorio, en dos ubicaciones seguras (por ejemplo, almacenamiento personal cifrado y USB cifrada).
- Credenciales: gestor de contraseñas, separadas de las copias del keystore.

## Identidad que debe conservarse
- Paquete Android: `com.creadoria360.app`
- Versión de referencia en la rama: `1.7.0` (versionCode 7)
- La huella SHA-256 debe calcularse desde el certificado del APK instalado/original o desde el keystore confirmado. No inventarla ni sustituirla por una huella nueva.
- Las actualizaciones deben mantener el mismo applicationId y estar firmadas con el mismo certificado de firma. Si se cambia el certificado, Android normalmente rechazará la actualización como conflicto de paquete.

## Recuperación
1. Recuperar el keystore original desde una de las copias cifradas.
2. Verificar su certificado SHA-256 contra `identidad-publica.txt`.
3. Configurar las credenciales como GitHub Actions Secrets (nunca en archivos del repositorio).
4. Compilar y firmar con esa misma clave.
5. Antes de instalar, comprobar que el APK nuevo tiene el mismo applicationId y certificado.

## Límite importante
La huella SHA-256 es un identificador público y sirve para comparar; no permite reconstruir la clave privada. Si se pierden el keystore y todas las copias, no se puede recuperar la misma firma.

## Estado de implementación
Este documento organiza el respaldo, pero no crea ni descubre el keystore original, no configura por sí solo GitHub Actions y no añade todavía una pantalla de huella dentro de la app. Esos pasos requieren identificar primero la firma original y verificar el workflow de compilación existente.
