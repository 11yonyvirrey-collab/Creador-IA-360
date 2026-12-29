# Backend Gemini para Creador IA 360

Este directorio contiene un proxy para Cloudflare Workers. La app Android llama a este servicio por HTTPS; las claves de los proveedores se guardan como secretos del Worker y nunca dentro del APK.

## Requisitos

- Cuenta de Cloudflare Workers.
- Clave de Gemini API de Google AI Studio.
- Un token privado de acceso para la app.
- Clave de OpenAI API solo si se desea habilitar ese proveedor.
- Revisa los límites, disponibilidad por cuenta y condiciones de cuota de Gemini antes de usar generación. No se garantiza disponibilidad ni costo cero.

## Configuración de secretos y variables

En los ajustes del Worker configura:

- `GEMINI_API_KEY`: clave de Google AI Studio, como **Secret**.
- `APP_ACCESS_TOKEN`: token aleatorio largo, como **Secret**.
- `GEMINI_MODEL`: opcional; modelo de texto configurado para el proyecto.
- `GEMINI_MAX_OUTPUT_TOKENS`: opcional; límite de salida para texto.
- `GEMINI_IMAGE_MODEL`: opcional; modelo de imagen. Por defecto: `gemini-nano-banana-3`.
- `OPENAI_API_KEY`: opcional; clave de OpenAI API como **Secret**.
- `OPENAI_MODEL`: opcional; modelo de Responses API.
- `OPENAI_MAX_OUTPUT_TOKENS`: opcional; límite de salida para texto.

No guardes claves en el código, en el repositorio, ni en capturas. Nunca pegues secretos en el chat. No reemplaces ni elimines los secretos que ya están configurados al actualizar el código del Worker.

## Rutas disponibles

- `GET /health`: informa si los secretos requeridos están configurados. No prueba por sí sola que el proveedor acepte solicitudes.
- `POST /api/gemini`: generación de texto con Gemini.
- `POST /api/openai`: generación de texto con OpenAI, si está configurada su clave.
- `POST /api/image`: generación de imágenes con Gemini.

Todas las rutas de generación requieren `Authorization: Bearer APP_ACCESS_TOKEN`.

### Generación de imágenes

La app envía a `POST /api/image` un JSON con:

```json
{
  "prompt": "Descripción detallada de la imagen",
  "aspectRatio": "1:1"
}
```

Los formatos admitidos para `aspectRatio` son `1:1`, `16:9` y `9:16`. La respuesta satisfactoria contiene `imageBase64`, `mimeType` y `model`; Android decodifica el PNG y lo guarda en el almacenamiento privado de la app.

La generación de imágenes puede consumir cuota o generar cargos según la cuenta, el modelo y las condiciones del proveedor. No habilites facturación ni compres créditos sin autorización expresa del usuario. La función solo se ejecuta cuando se solicita una generación desde la app.

## Despliegue o actualización

1. Abre el Worker existente `creador-ia-360-gemini` en Cloudflare.
2. Actualiza el código con el contenido completo de `worker.js` de esta rama.
3. Conserva los secretos que ya existen; no los copies al editor ni al repositorio.
4. Despliega la nueva versión.
5. Comprueba `/health` y configura la URL HTTPS y el mismo `APP_ACCESS_TOKEN` en Creador IA 360 → Equipo IA.

No crees un Worker duplicado si el existente es el que usa la aplicación.

### Despliegue desde una computadora con Node.js

Desde la raíz del repositorio, si ya tienes Wrangler configurado:

1. `npx wrangler login`
2. Verifica que `backend/gemini-worker/wrangler.toml` apunte al Worker correcto.
3. Ejecuta `npx wrangler deploy --config backend/gemini-worker/wrangler.toml`.

Solo si un secreto falta y decides configurarlo, usa `npx wrangler secret put NOMBRE_DEL_SECRETO --config backend/gemini-worker/wrangler.toml`; Wrangler solicitará el valor en la terminal. No publiques secretos en GitHub ni en el chat.

## Seguridad y límites

- El proxy exige el token de autorización en las rutas de generación.
- La ruta de salud no requiere autenticación y solo informa configuración básica.
- No registres ni compartas claves, tokens, prompts privados o imágenes privadas.
- Para producción, añade límites de uso/cuota y monitoreo en Cloudflare.
- Nunca uses una clave de Gemini directamente dentro de la app Android.

## Compatibilidad y pruebas

El cliente Android de texto espera `GET /health` y `POST /api/gemini` o `POST /api/openai`, con respuesta JSON que contiene `text`. El cliente de imágenes espera `POST /api/image` y los campos `imageBase64`, `mimeType` y `model`.

Un estado saludable confirma la configuración básica del Worker, no una generación real. No marques Gemini ni la generación de imágenes como comprobados hasta desplegar el Worker y completar una solicitud real. La generación de texto e imágenes depende de los límites, disponibilidad y posibles costos de cada proveedor.
