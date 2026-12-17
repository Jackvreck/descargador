# OpusFile

App de Android para guardar audio y video de YouTube, YouTube Music, Spotify, SoundCloud, TikTok, Instagram, Facebook, X y muchos sitios más.

> Spotify cifra su audio: OpusFile lee el nombre y artista de la canción en Spotify y descarga esa misma canción desde YouTube Music.

## Instalar

1. En el celular abre este enlace y descarga el APK:
   **https://github.com/Jackvreck/descargador/raw/main/apk/OpusFile.apk**
2. Ábrelo y toca **Instalar** (si lo pide, permite "instalar apps de esta fuente").

## Usar

- **Compartir:** en cualquier app toca **Compartir → OpusFile**. Aparece un menú con
  **Audio** (MP3: 192 / 128 / 64 kbps) y **Video** (MP4: 1080p / 720p / 480p), con el peso aproximado de cada opción.
- **Copiar y pegar:** copia el enlace, abre OpusFile (el enlace aparece solo), elige Audio o Video y la calidad, y toca **Descargar**.
- **Solo una parte:** activa "Solo una parte" y escribe desde y hasta qué minuto (ej. `1:30` a `2:45`).
- **Listas:** comparte una lista de YouTube (o activa "Descargar toda la lista") y se descargan 3 archivos a la vez.

Los archivos quedan en la carpeta **Descargas** del celular.
Los enlaces de YouTube Music se guardan como `Artista - Canción`; el resto, con el título.

El motor (yt-dlp) se actualiza solo una vez al día.
