# Backend Gemini para Creador IA 360

Este directorio contiene un proxy mínimo para Cloudflare Workers. La app Android llama a este servicio por HTTPS; la clave de Google nunca se guarda en el APK.

## Requisitos

- Cuenta de Cloudflare Workers.
- Clave de Gemini API de Google AI Studio.
- Un token privado de acceso para la app.
- Revisa los límites, disponibilidad por cuenta y condiciones de la cuota gratuita de Gemini antes de usarlo. No se garantiza disponibilidad ni costo cero.

## Configuración de secretos y variables

En los ajustes del Worker configura:

- `GEMINI_API_KEY`: clave de Google AI Studio, como **Secret**.
- `APP_ACCESS_TOKEN`: token aleatorio largo, como **Secret**.
- `OPENAI_API_KEY`: opcional; clave de OpenAI como **Secret**. Solo es necesaria para habilitar `/api/openai` y puede generar cargos.
- `OPENAI_MODEL`: opcional; por defecto `gpt-4o-mini`.
- `GEMINI_MODEL`: opcional; por defecto `gemini-3.8-flash`. Usa un identificador vigente y habilitado para tu proyecto.
- `GEMINI_MAX_OUTPUT_TOKENS`: opcional; límite de salida entre 128 y 2048, por defecto 1024.

No guardes claves en el código, en el repositorio, ni en capturas. Nunca pegues secretos en el chat.

## Despliegue

1. Crea un Worker en Cloudflare.
2. Copia el contenido de `worker.js` al editor del Worker.
3. Añade los secretos anteriores en Settings → Variables and Secrets.
4. Despliega y copia la URL HTTPS del Worker.
5. La ruta de salud es `/health`; las generaciones son `/api/gemini` y, si se configura `OPENAI_API_KEY`, `/api/openai`.
6. En Creador IA 360 → Equipo IA, introduce la URL HTTPS y el mismo `APP_ACCESS_TOKEN`.


### Despliegue desde una computadora con Node.js

Desde la raíz del repositorio, ejecuta:

1. `npx wrangler login`
2. `npx wrangler secret put GEMINI_API_KEY --config backend/gemini-worker/wrangler.toml`
3. `npx wrangler secret put APP_ACCESS_TOKEN --config backend/gemini-worker/wrangler.toml`
4. `npx wrangler deploy --config backend/gemini-worker/wrangler.toml`

Wrangler solicitará los valores de los secretos en la terminal. Pégalos solo allí, nunca en GitHub ni en este chat. La configuración `wrangler.toml` ya define el nombre del Worker y el archivo principal. Después del despliegue, copia la URL HTTPS generada y configúrala en Creador IA 360 → Equipo IA.

## Seguridad y límites

- La generación exige `Authorization: Bearer APP_ACCESS_TOKEN`.
- El proxy acepta solo JSON, limita el cuerpo a 32 KB y el prompt a 12,000 caracteres.
- La salida se limita por defecto a 1,024 tokens (máximo configurable: 2,048).
- No registra intencionalmente prompts ni respuestas.
- La ruta de salud no requiere autenticación y solo informa si los secretos están configurados; no prueba la conexión real con los proveedores.
- Para producción, añade límites de uso/cuota en Cloudflare y rota el token si sospechas exposición.
- Nunca uses una clave de Gemini directamente dentro de la app Android.

## Compatibilidad actual

El cliente Android espera `GET /health` y `POST /api/gemini` con una respuesta JSON `{ "text": "..." }`. El estado de salud confirma la configuración básica del Worker, no que Gemini haya aceptado una solicitud. No marques Gemini como conectado hasta completar el despliegue y comprobar una consulta real.

El Worker conserva Gemini y añade OpenAI como proveedor opcional. La ruta `/api/openai` exige el mismo `APP_ACCESS_TOKEN` y el secreto `OPENAI_API_KEY`. La respuesta mantiene el formato `{ "text": "..." }` que espera Android. Configurar OpenAI puede generar cargos; no añadas la clave ni habilites facturación hasta autorizarlo.
