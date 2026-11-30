# Kodyfin frente a la app oficial de Jellyfin y Nuvio

Tres formas de ver el Jellyfin del amigo en el Google TV Streamer. Datos a 29 de noviembre de 2026, de una investigación con las fuentes listadas al final. «Previsto» significa que está en la especificación pero aún no construido.

**Versiones**
- **Kodyfin 0.1.0**, en desarrollo, sobre Kodi 22 RC2 (instalado a mano) y JellyCon 1.1.0.
- **Jellyfin para Android TV 0.20.1** (26/11/2026). Exige servidor 10.11 o posterior.
- **NuvioTV 1.1.1** (21/11/2026), con beta 1.2.0. Es un cliente de add-ons de Stremio; su soporte de Jellyfin es «experimental» desde la 1.1.0.

**El aparato:** el Streamer decodifica HEVC, AV1, Dolby Vision, HDR10, HDR10+ y HLG. No envía TrueHD, DTS-HD MA ni DTS:X sin decodificar a la barra de sonido, y ninguna app puede cambiarlo. Sí envía Dolby Digital, Dolby Digital Plus (por donde va el Atmos en streaming) y el núcleo DTS.

| Área | Kodyfin | Jellyfin oficial | Nuvio |
|---|---|---|---|
| Reproducción | **Mejor:** Kodi reproduce casi todo tal cual; el servidor apenas convierte | Directa si el aparato lo admite; si no, convierte (regresión de DV abierta, #5093) | Directa (ExoPlayer o mpv) o convertida |
| Códecs y HDR | HEVC, AV1, DV y HDR10; DV perfil 7 a 8.1 en Kodi 21+; HDR10+ sin verificar | HDR mejorado en 0.19–0.20; DV exige servidor 10.11+ | DV7 a 8.1, HDR10+ en AV1, HLG |
| Audio | Passthrough de DD, DD+ (Atmos) y núcleo DTS; TrueHD y DTS-HD a PCM multicanal (límite del aparato) | Passthrough autodetectado (0.20) | Passthrough, mezcla y modo noche |
| Subtítulos | **Mejor:** libass completo (ASS con estilos), PGS, VobSub y externos | ASS directos solo con libass experimental; si no, se queman y convierte | libass y mpv; AutoSync |
| Cambio de frecuencia | Ajuste de Kodi; por probar en el Streamer | Opción avanzada con fallos conocidos | AFR en modo avanzado |
| Arranque y fluidez | Kodi arranca más despacio; cada página es una llamada de Python; filas en caché | **Mejor:** nativa y ligera | Tirones de interfaz abiertos (#4816, #4817, #4820) |
| Inicio y navegación | **Mejor:** Inicio a lo Netflix; cuadrículas con orden, filtros (Sin ver, 4K, Género) y letras | Inicio clásico configurable; cuadrícula con orden y letras | Cada biblioteca de Jellyfin es una fila larga, sin cuadrícula ni letras (#4419) |
| Búsqueda | **Mejor:** teclado con ñ, resultados en vivo sin duplicados, personas disponibles, texto desde el móvil, y «Dime qué te apetece» con IA (Gemini) entre lo disponible | Rediseñada en 0.19, con voz; repite las copias | En catálogos y servidores, con voz |
| Recomendaciones | **Mejor:** filas diarias (Top 10, Porque viste, Recomendado, De tus géneros, Termina la saga) solo con lo disponible y sin ver; «Elegidas para ti» con IA, cada una con su porqué; y «Más como esta» sobre los créditos al acabar una película | Solo «Porque viste X» por biblioteca | «Más como esta» y recomendaciones al acabar (oficiales desde la PR #3218) |
| Seguir viendo | **Mejor:** reanudar y siguiente episodio juntos, una tarjeta por serie | Dos filas del servidor; copias repetidas | Propio o de Trakt; no usa el del servidor |
| Vistos | **Mejor dentro de Jellyfin:** los del servidor, y marca todas las copias | Los del servidor | **Mejor con Trakt:** Trakt, Simkl y MDBList |
| Favoritos | Mi lista (favoritos de Jellyfin) | Los del servidor | Listas propias; no lee los del servidor |
| Valoraciones | **Mejor:** No me gusta, Me gusta y Me encanta al acabar y en las fichas (Valorar), guardados en Jellyfin y en Trakt, y pesan en las recomendaciones | Muestra notas; no se puede valorar | Estrellas en beta; los tres botones solo en el fork no oficial «Nuvio Arc» |
| Tráileres | Ver tráiler con el add-on de YouTube dentro de Kodi | Abre la app de YouTube | **Mejor:** en la cabecera y la ficha (más pesado) |
| Saltar intro y créditos | En el cliente con TheIntroDB, IntroDB, AniSkip y capítulos; salta solo al ver seguidos, con «Ver la intro» para deshacer, y marca intro y créditos en la barra | Solo segmentos del servidor, que aquí no hay | En el cliente con IntroDB, AniSkip, Anime-Skip y capítulos |
| Siguiente episodio | Tarjeta con cuenta atrás de 10 s y «¿Sigues ahí?»; el cambio de episodio no pasa por Inicio | Cuenta atrás, «¿Sigues viendo?» y precarga | Autoplay con precarga |
| Pistas por serie | **Mejor:** audio, subtítulos y retrasos recordados por serie | Desde 0.20, los subtítulos pasan al siguiente episodio | No (#3470) |
| Retraso de audio y subtítulos | En el panel Audio y subtítulos, recordado por serie | No (#2479) | Sí |
| Duplicados entre bibliotecas | **Mejor:** una entrada por título, 4K, mejor versión, Elegir versión y vistos en todas las copias | Cada copia aparte | Las copias como fuentes de un título |
| Perfiles | Un usuario con Quick Connect (decidido: la casa comparte usuario) | Varios usuarios y Quick Connect | **Mejor:** perfiles con PIN |
| Ajustes | Pantalla propia, color de acento, filas de Inicio a elegir y los ajustes de Kodi con nuestro estilo | Muchos ajustes (rediseñados en 0.20) | **Mejor:** muy personalizable |
| Instalación | Más pasos, pero con asistente: un solo código de Quick Connect para Kodyfin y JellyCon, claves escritas desde el móvil con un QR y todos los ajustes de Kodi de una vez | **Mejor:** Play Store y Quick Connect | APK de GitHub |
| Riesgos | Depende de JellyCon, que usa rutas antiguas; Kodi 22 aún en RC | **Mejor:** solo depende del servidor | Proyecto joven; Jellyfin experimental (#4789) |

## Qué hace Kodyfin mejor que las dos

- **Duplicados:** una tarjeta por título en las 13 bibliotecas, con 4K, la mejor versión por defecto, Elegir versión y el visto en todas las copias.
- **Inicio y descubrimiento:** filas diarias calculadas cuando la tele está libre, con títulos disponibles y sin ver; abrir Inicio no cuesta nada.
- **Cuadrículas y búsqueda:** orden sin artículos, filtros, letras, series por género; búsqueda en vivo con personas que de verdad están disponibles.
- **Reproductor:** Kodi reproduce casi todo sin convertir, con subtítulos completos; saltos de 10 s que se suman y paneles sin parar el vídeo.
- **Todo en el cliente:** no toca el servidor, y el español está cuidado.

## Dónde Kodyfin es peor o está sin hacer

- **Arranque:** Kodi en frío tarda más que una app nativa (por medir en el Streamer).
- **Puesta en marcha:** Kodi 22 RC2 instalado a mano y un repositorio que añadir antes del asistente; las claves (TMDb, Trakt, OpenSubtitles) se escriben una vez, desde el móvil.
- **Por probar en la tele:** casi todo lo construido el 29 de noviembre se ha probado solo en el Kodi del ordenador.
- **JellyCon:** de él dependen reproducir, el progreso y reanudar; usa rutas antiguas, así que una actualización del servidor podría romperlo.

## Quejas habituales de las otras dos, y si Kodyfin las resuelve

- **Jellyfin oficial:** copias repetidas (resuelto); saltar intro exige plugins en el servidor (resuelto en el cliente); conversiones innecesarias por DV, ASS o PGS (resuelto con Kodi); sin sincronía de audio y subtítulos (resuelto); no recuerda el audio entre episodios (resuelto); Inicio pobre (resuelto).
- **Nuvio:** Jellyfin como simple fuente, sin cuadrícula ni letras (resuelto); no usa Seguir viendo ni favoritos del servidor (resuelto); contraseña con el mando (resuelto con Quick Connect); no elige versión (resuelto); sin memoria de pistas ni segmentos del servidor (resuelto); betas inestables (Kodyfin tampoco está maduro).

## Trakt

La cuenta gratuita de Trakt permite una sola app conectada. La cuenta de Trakt de la casa será solo para Kodyfin, así que no hay conflicto con Nuvio.

## Fuentes

- Jellyfin para Android TV: https://github.com/jellyfin/jellyfin-androidtv/releases, https://jellyfin.org/posts/androidtv-v0.20.0, https://jellyfin.org/posts/androidtv-v0.19.0/, https://github.com/jellyfin/jellyfin-androidtv/issues/5509, foros de https://forum.jellyfin.org (salto de intro, pistas entre episodios, cambio de frecuencia, PGS, DTS, rendimiento, Google TV Streamer).
- Nuvio: https://github.com/NuvioMedia/NuvioTV, https://github.com/NuvioMedia/NuvioTV/releases, PRs #3218, #3728, #4316, #4683 e issues #4205, #4419, #4774 del mismo repositorio, https://docs.elfhosted.com/nuvio/nuvio-vs-stremio/, https://introdb.app/.
- Nuvio Arc (fork no oficial): https://github.com/ysosrs123/NuvioTV-Fork/releases.
- El aparato: https://store.google.com/product/google_tv_streamer_specs, https://www.aftvnews.com/google-tv-streamer-does-not-support-dolby-truehd-dts-hd-or-dtsx-audio-passthrough/, https://www.androidcentral.com/apps-software/google-tv-streamer-update-seemingly-kills-dolby-truehd-dts-hd-formats-for-good.
- Kodi y JellyCon: https://kodi.wiki/view/Settings/Player/Videos, https://github.com/jellyfin/jellycon/releases.
- Trakt: https://troypoint.com/trakt-limits-users-to-one-connection/.
