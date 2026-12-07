# Storia by DSK

**Chatea con personajes de IA y juega historias interactivas ilustradas — todo funciona en tu móvil Android.**

[English](README.md)

## Capturas
<p align="center">
<img src="docs/screenshots/01.jpg" width="23%" />
<img src="docs/screenshots/02.jpg" width="23%" />
<img src="docs/screenshots/03.jpg" width="23%" />
<img src="docs/screenshots/04.jpg" width="23%" />
</p>

## Funciones
- **Chat** con personajes que creas tú (o inventa la IA): respuestas en streaming, memoria con resúmenes automáticos, voz propia y "ilustrar este mensaje" para dibujar la escena. Busca, ordena, renombra y exporta cada chat.
- **Asistente**: el modelo tal cual, sin prompt de sistema ni personajes, para cualquier otra tarea. Conversaciones guardadas con búsqueda, orden, favoritos, carpetas, bloqueo con contraseña y exportación; escribe lo que quieras y conviértelo en **imagen** o **audio** con dos botones sobre la caja de texto (también en cada burbuja).
- **Historias interactivas**: la IA narra, ofrece opciones y también puedes escribir tu propia acción. Turnos estructurados (JSON con gramática), mundo y personajes a partir de una idea (premisa aleatoria, género personalizado), opciones del protagonista (género, nombre), duración, complejidad, dificultad y persona narrativa, deshacer, resumen automático para que no olvide nada, ilustración opcional de cada turno, portada y retratos. Toca un personaje de la historia para ver su ficha y **chatear con él**. Estado en tiempo real mientras piensa.
- **Voces**: texto a voz bajo demanda (Supertonic 3, 31 idiomas, 10 voces). El género de la voz coincide con el del personaje; en las historias cada personaje lee sus diálogos con su voz.
- **Imágenes**: SDXS en un solo paso de difusión (unos 8 s por imagen en un móvil de gama alta). **Mejorar caras** (GFPGAN) desde el visor a pantalla completa, con deslizador antes/después y zoom; si te quedas con la mejora, se actualiza en todos los sitios donde aparece la imagen.
- **Exportar**: libro en PDF (portada generada, personajes, imágenes y capítulos), chats e historias en texto, y un ZIP completo con audios, PDF, imágenes y textos. Guarda imágenes en la galería del móvil.
- Galería con búsqueda, orden y renombrado; visor a pantalla completa con zoom. Guarda imágenes a 2× o 4× con ampliación en el móvil (Real-ESRGAN).
- Favoritos y carpetas para chats, historias y personajes; **copia de seguridad** en un archivo `.storia` (exportar / importar, también desde otras apps); informe de rendimiento que puedes copiar para pedir ayuda; pantalla de **Rendimiento de la IA** con prueba fija de velocidad por modelo (texto, imagen, voz), consola en vivo y comparador; **diario** de lugares y pistas en cada historia.
- **Selector de modelo** con tarjetas (velocidad, tamaño, sin censura/oficial, idiomas), selección múltiple para borrar chats, historias y personajes, un registro de nombres e ideas para que los nombres generados sean variados (se borra en Ajustes), liberación automática de memoria antes de los trabajos pesados de IA y un modo rendimiento para los hilos del modelo.
- **Buscador de modelos**: explora modelos de texto (GGUF) de Hugging Face desde la propia app, ordenados por más nuevos, más antiguos o tamaño, con filtro de tamaño máximo, tamaños de archivo y aviso de si caben en tu RAM. Varias descargas a la vez con barras de progreso en vivo; al terminar salen como una tarjeta más. El gestor de modelos tiene vista compacta o detallada y un orden independiente para cada tipo de modelo.
- Español / inglés, tema claro / oscuro / OLED, modo vertical, cronómetros en todo lo que hace la IA, botones de parar y trabajos en segundo plano con notificación.

## Privacidad y contenido de IA
Toda la inferencia ocurre **en el dispositivo**: tus chats, historias, imágenes y voces nunca se suben. La app solo usa internet para descargar modelos de IA (bajo demanda, verificados con SHA-256, solo con Wi-Fi por defecto). Sin anuncios, analítica ni telemetría.
El modelo de lenguaje por defecto es **sin censura** (Llama 3.2 3B abliterado): no rechaza peticiones, así que eres responsable de lo que creas. Se bloquean las peticiones que implican a menores en contextos sexuales. Consulta [NOTICE](NOTICE) para las licencias y restricciones de uso de cada modelo.

## Modelos de IA
Los modelos **no** están en el APK ni en el repositorio (una pequeña excepción: el ampliador Real-ESRGAN de 2,4 MB va dentro de la app). El catálogo son datos (`app/src/main/assets/models.json`, URL fijadas + SHA-256); los ficheros vienen de su origen y de la [release `models-v1`](https://github.com/dskmusic/storia/releases/tag/models-v1) del repositorio.

| Uso | Modelo | Tamaño |
|---|---|---|
| Texto (por defecto, recomendado) | Llama 3.2 3B (abliterado), Q4_0 | 1,9 GB |
| Texto (alternativas) | Qwen3 1.7B (abliterado, más rápido; bueno para historias), Gemma 3 1B, LFM2.5 1.2B (Q4), Llama 3.2 1B (Q8, con filtros oficiales; opcional, se activa en Ajustes) | 0,7–1,1 GB |
| Voz | Supertonic 3 (int8) | 145 MB |
| Imágenes | SDXS 512 (fp16) | ~1,3 GB |
| Caras | SCRFD + ArcFace + GFPGAN (+ inswapper, no comercial) | ~1,1 GB |

Requisitos: Android 8+ (arm64) y se recomiendan **8 GB de RAM o más**. Velocidad de referencia en un Xiaomi 14T Pro: unos 15 tokens/s escribiendo y 30 tokens/s leyendo el prompt.

## Compilar
Abre la carpeta en Android Studio y pulsa ▶, o ejecuta `./gradlew assembleDebug`. Solo se compila `arm64-v8a`. El motor de lenguaje es llama.cpp (librerías precompiladas) con una pequeña capa JNI en `app/src/main/cpp`; voz, imágenes y caras corren sobre ONNX Runtime.

## Release
GitHub → Actions → **Build release APK** genera el APK y el AAB firmados (secretos `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).

## Arquitectura
Kotlin + Jetpack Compose (Material 3). `ui` pantallas · `llm` motor, runners de chat e historias, memoria · `tts` voz · `ai` imágenes, caras y gestión de modelos · `data` persistencia JSON · `export` PDF / ZIP / texto.

## Licencia
Apache 2.0 — ver [LICENSE](LICENSE) y [NOTICE](NOTICE). Hecho con ❤️ por [DSK](https://www.dskmusic.com/dsk_dev_redirect.php) · dskmusicapps@gmail.com
