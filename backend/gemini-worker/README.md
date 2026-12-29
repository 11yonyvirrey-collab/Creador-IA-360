# Backend Gemini para Creador IA 360

Este directorio contiene un proxy mínimo para Cloudflare Workers. La app Android llama a este servicio por HTTPS; la clave de Google nunca se guarda en el APK.

## Requisitos

- Cuenta de Cloudflare Workers.
- Clave de Gemini API de Google AI Studio.
- Un token privado de acceso para la app.
- Revisa los límites y condiciones de la cuota gratuita de Gemini antes de usarlo. No se garantiza disponibilidad ni costo cero.

## Configuración de secretos

En los ajustes del Worker configura estos secretos/variables:

- `GEMINI_API_KEY`: clave de Google AI Studio, como **Secret**.
- `APP_ACCESS_TOKEN`: token aleatorio largo, como **Secret**. No lo publiques en GitHub.
- `GEMINI_MODEL`: opcional; por defecto `gemini-2.0-flash`.

No guardes claves en el código, en el repositorio, ni en capturas.

## Despliegue

1. Crea un Worker en Cloudflare.
2. Copia el contenido de `worker.js` al editor del Worker.
3. Añade los secretos anteriores en Settings → Variables and Secrets.
4. Despliega y copia la URL HTTPS del Worker.
5. La ruta de salud es `/health`; la generación es `/api/gemini`.

## Seguridad y límites

- La generación exige `Authorization: Bearer APP_ACCESS_TOKEN`.
- El proxy acepta solo solicitudes JSON y limita el prompt a 12,000 caracteres.
- No registra intencionalmente prompts ni respuestas.
- El endpoint de salud no requiere autenticación y no revela secretos.
- Para producción, añade límites de uso/cuota en Cloudflare y rota el token si sospechas exposición.
- Nunca uses una clave de Gemini directamente dentro de la app Android.

## Compatibilidad actual

El cliente Android existente ya espera `GET /health` y `POST /api/gemini` con una respuesta JSON `{ "text": "..." }`. Antes de que la conexión funcione, la app también debe enviar el encabezado Bearer configurado como secreto. No marques Gemini como conectado hasta completar ese ajuste y comprobar una consulta real.
