# Exportador local MP4 — MVP

La rama feature/video-renderer-mvp incorpora una primera exportación offline de storyboard vertical MP4.

## Alcance actual
- Codificación H.264 mediante MediaCodec y contenedor MP4.
- Salida vertical 720 × 1280.
- Duraciones de 15, 30 o 60 segundos.
- Tarjetas de título y escenas con texto del guion.
- Guardado mediante el selector de documentos de Android.

## Limitaciones
Esta versión inicial no genera metraje cinematográfico por IA, imágenes nuevas, voces ni música. No debe anunciarse como generador de video IA completo.

## Distribución
No distribuir el APK Debug como actualización de una instalación existente hasta verificar que usa exactamente el mismo certificado de firma. No desinstalar la app instalada ni borrar datos para probar.
