# Plex Música TV

App de música para Android TV que reproduce la biblioteca de un servidor Plex. Está pensada para un Xiaomi Mi Box S (2nd Gen) y nació como alternativa a Plexamp, que no tiene versión para TV.

## Instalar
- **En la TV:** abre la app *Downloader* y escribe
  `github.com/araveauabogado-alt/plex-musica-tv/releases/latest/download/PlexMusicaTV.apk`
- **Desde el teléfono:** baja `PlexMusicaTV.apk` desde *Releases* y pásalo a la TV con *Send Files to TV*.

Las versiones nuevas se instalan encima de la anterior, porque todas usan la misma firma.

## Funciones
- **Vinculación** con un código en plex.tv/link, sin escribir la contraseña en la TV. La app elige sola la mejor conexión con el servidor.
- **Inicio:** lanzamientos recientes, reproducciones recientes, agregados recientemente y discos que esta semana cumplen 10, 25 o 50 años.
- **Biblioteca:** artistas, álbumes, playlists y búsqueda. Se puede ordenar A–Z o por agregados recientemente, y una fila de letras permite saltar en el orden A–Z.
- **Reproduciendo:** fondo con dos colores de la carátula, forma de onda que también sirve para adelantar y retroceder, y ficha técnica del archivo (codec, bits, kHz y kbps). La calidad es la original, sin transcodificar.
- **Cola:** ver lo que viene, saltar, quitar o vaciar. Manteniendo OK sobre un disco o canción se agrega a continuación o al final.
- **Visualizador** con estética de display LCD de radio de los 90: Espectro (ecualizador), Onda y Halo, con los colores de la carátula.
- **Barra de reproducción** arriba en la biblioteca, con carátula y controles.
- **Control remoto:** Atrás lleva a Reproduciendo; mantener Atrás sube el foco a las pestañas.
- Las canciones escuchadas se registran en Plex (scrobble).

## Forma de onda instantánea
Si en Plex activas *Configuración → Servidor → Biblioteca → "Analizar pistas de audio para volumen"*, la forma de onda aparece al instante. Si no, la calcula la TV, que tarda unos segundos la primera vez que suena cada canción.

## Desarrollo
- Kotlin con Views (sin Compose), Media3/ExoPlayer, OkHttp y Coil. Sin código nativo.
- Cada push a `main` compila el APK con GitHub Actions y lo publica en *Releases* como `v2.0.N`. Para que un commit no genere versión, incluye `[skip ci]` en el mensaje.
- La firma sale del secreto `KEYSTORE_B64`. No la cambies: obligaría a desinstalar la app.
- `tools/preview/` contiene los scripts que dibujan maquetas de las pantallas, el ícono y el banner.
