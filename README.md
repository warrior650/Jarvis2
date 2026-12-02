# Jarvis (asistente de voz para Android)

Al abrir la app por primera vez pide permiso de micrófono y arranca un servicio
en primer plano que escucha de forma continua. Con la pantalla apagada, di por
ejemplo «Jarvis, sube el volumen».

## Órdenes incluidas

- sube / baja el volumen
- volumen al 50 (cualquier porcentaje), al máximo, al mínimo
- silencio / quita el silencio
- enciende / apaga la linterna
- abre WhatsApp, YouTube… (cualquier app instalada, por su nombre)
- llama a mamá / llama al 600123456 (busca en tus contactos)
- memoria: «te presento a Julián, es mi amigo», «recuerda que…», «¿quién es Julián?»,
  «¿qué sabes de Julián?», «olvida a Julián», «olvídalo todo»
- responde en voz alta a las órdenes de apps, llamadas y memoria

Para añadir más, edita `CommandProcessor.kt`.

## Obtener el APK desde GitHub

1. Crea un repositorio en GitHub y sube todo el contenido de esta carpeta.
2. Ve a la pestaña **Actions** → workflow **Build APK** (se lanza solo con cada push,
   o con *Run workflow*).
3. Cuando termine, abre la ejecución y descarga el artefacto **jarvis-debug-apk**.
4. Descomprime el zip e instala `app-debug.apk` en el móvil (permite "instalar apps
   de origen desconocido").

## Permisos (se piden al abrir la app)

Micrófono, notificaciones, llamadas y contactos. Además, pulsa **Permitir abrir apps con
la pantalla apagada** (concede "mostrar sobre otras apps"): sin él, Android 10+ bloquea que
un servicio en segundo plano abra otras apps.

## Memoria

Se guarda en un fichero privado del móvil (`memory.json`), no sale del dispositivo. Al
preguntar por un tema busca las notas que contienen esas palabras. No "entiende" lo guardado,
solo lo recupera: si dices «Julián es mi amigo» y luego preguntas «¿quién es Julián?», responde
«Julián es mi amigo». El botón «Ver / borrar lo que recuerda» muestra todo lo guardado.

## Notas

- Usa el reconocedor de voz de Google del propio móvil (`SpeechRecognizer`). Hay que
  tenerlo instalado y, para uso sin conexión, descargar el idioma español en
  Ajustes → Google → Voz.
- Algunos móviles hacen un pequeño "bip" al reiniciar la escucha.
- Pulsa "Evitar que Android lo cierre (batería)" para que el sistema no mate el servicio.
- Desde Android 14 no se puede arrancar un servicio de micrófono automáticamente al
  encender el móvil: hay que abrir la app una vez tras cada reinicio.
