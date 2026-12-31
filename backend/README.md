# Backend de Creador IA 360

Backend Node.js 20+ compatible con el cliente Android de la rama `version-1.8.0`.

## Rutas

- `GET /health`: informa si hay token y proveedores configurados; nunca devuelve secretos. Cuando `APP_ACCESS_TOKEN` está configurado, también requiere `Authorization: Bearer APP_ACCESS_TOKEN`; sin token configurado permite comprobar que el servidor aún no está preparado.
- `POST /api/gemini`: recibe `{ "prompt": "..." }`.
- `POST /api/openai`: recibe `{ "prompt": "..." }`.

Las dos rutas POST requieren `Authorization: Bearer APP_ACCESS_TOKEN` y `Content-Type: application/json`. El cuerpo acepta prompts de hasta 12,000 caracteres.

## Variables privadas del servidor

Copia `.env.example` a un archivo privado o configura las variables en el panel del proveedor de alojamiento:

- `APP_ACCESS_TOKEN`: token largo y aleatorio compartido con la configuración de acceso de la app.
- `GEMINI_API_KEY` y opcionalmente `GEMINI_MODEL`.
- `OPENAI_API_KEY` y opcionalmente `OPENAI_MODEL`.
- `PORT`: puerto que indique el alojamiento.

Nunca guardes claves de proveedores en Android, Git, capturas ni archivos públicos. No subas el archivo `.env`.

## Ejecución local

```sh
npm start
```

El servidor requiere HTTPS cuando se conecta desde una app distribuida. En desarrollo local, usa un proxy HTTPS confiable. No expongas directamente el puerto HTTP a Internet.

## Costos y seguridad

Este repositorio no incluye claves ni alojamiento. Gemini y OpenAI pueden generar cargos según cuenta, modelo y uso; tener el backend no garantiza uso gratuito. Para mantener el objetivo de $0 MXN, no habilites facturación y verifica los límites gratuitos vigentes antes de conectar un proveedor.

La autenticación por token compartido, el límite por IP y el tamaño máximo son protecciones básicas, no un sistema multiusuario de producción. Antes de ofrecer el servicio públicamente añade cuotas por usuario, gestión/rotación de tokens, monitoreo, protección contra abuso y un proxy HTTPS. No publiques el servidor sin esas medidas.
