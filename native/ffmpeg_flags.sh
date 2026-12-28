# Componentes mínimos de FFmpeg que usa la app:
#  - MP3: decodificar el audio de YouTube (opus/aac/vorbis) y codificarlo con LAME
#  - MP4: unir vídeo + audio sin recodificar (copia directa)
#  - Escribir metadatos (artista, título) en MP3 y MP4
FFMPEG_COMPONENTS=(
  --disable-everything
  --disable-autodetect
  --disable-doc --disable-debug --disable-network --disable-ffplay
  --disable-avdevice --disable-postproc --disable-iconv --disable-vulkan
  --enable-ffmpeg --enable-ffprobe
  --enable-avcodec --enable-avformat --enable-avfilter --enable-swresample --enable-swscale
  --enable-libmp3lame
  --enable-protocol=file,pipe
  --enable-demuxer=mov,matroska,mp3,aac,ogg,wav,flac,webm_dash_manifest,mpegts
  --enable-muxer=mp4,ipod,mov,mp3,matroska,webm,adts,ogg,opus,wav,mpegts
  --enable-decoder=aac,aac_latm,opus,vorbis,mp3,mp3float,flac,pcm_s16le,pcm_f32le
  --enable-encoder=libmp3lame,aac,pcm_s16le
  --enable-parser=aac,aac_latm,h264,hevc,vp8,vp9,av1,opus,vorbis,mpegaudio,flac
  --enable-bsf=aac_adtstoasc,h264_mp4toannexb,hevc_mp4toannexb,vp9_superframe,extract_extradata,null
  --enable-filter=abuffer,abuffersink,buffer,buffersink,aresample,aformat,anull,null,format,volume,atrim,trim,copy,acopy
)
