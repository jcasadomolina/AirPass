# 25 · Hablar con un servidor: WebDAV

## Idea clave
WebDAV (el protocolo de Nextcloud y muchos NAS) permite guardar la base en un servidor propio. Al hablar con un servidor hay tres frentes: **el transporte** (que nadie lea la contraseña por el camino), **las respuestas** (son entrada no confiable) y **la concurrencia** (no pisar lo que otro escribió).

## El transporte: solo HTTPS
Con HTTP la contraseña del servidor viaja en claro. AirPass **solo admite `https://`**; HTTP únicamente hacia el propio equipo, para pruebas. Android refuerza lo mismo: bloquea el HTTP en claro por defecto ([tema 21](21-el-mismo-codigo-en-android.md)).

La contraseña del servidor **no se guarda**: se pide al abrir, vive en un `CharArray` y `olvidar()` la borra al bloquear. Se recuerdan la carpeta, el usuario y el fichero. Límite anotado: la cabecera de autenticación que exige OkHttp es un `String`, que no se puede borrar. En Nextcloud se recomienda una **contraseña de aplicación**, que se puede revocar sin cambiar la principal.

## Las respuestas: XML de otro
Para listar la carpeta se usa `PROPFIND`, que devuelve XML. Ese XML lo escribe el servidor, así que se lee con **las mismas defensas que el `.kdbx`**: sin DTD y, con ello, sin entidades externas (XXE). También hay un límite de 64 MiB por respuesta, para que un servidor no pueda agotar la memoria. Solo se muestran los ficheros `.kdbx`.

## La concurrencia: ETag e If-Match
![WebDAV y ETag](../esquemas/webdav-etag.svg)

El servidor da a cada versión del fichero una etiqueta (**ETag**). AirPass recuerda la de lo último que leyó y, al escribir, envía `If-Match: <etag>`: «guarda solo si sigue siendo esa versión». Si otro dispositivo escribió entretanto, el servidor responde **412** y no se pisa nada; AirPass avisa de que hay que volver a sincronizar. Para un fichero nuevo se usa `If-None-Match: *`: «solo si no existe».

Esto cierra la ventana entre leer y escribir que en un fichero normal no se puede cerrar ([tema 23](23-fusionar-dos-versiones.md)).

## Por qué OkHttp
`HttpURLConnection`, el cliente de Java, no admite el método `PROPFIND`. OkHttp 4.12 sí. Se añadió **solo en `core`** y sus tipos no salen de ahí: la interfaz pública usa `String`. Si algún día se cambia de cliente, solo se toca un fichero.

## Cómo se prueba sin servidor
- Tests de `core` con un servidor WebDAV falso hecho con `com.sun.net.httpserver` (usuario, ETag, 412, respuesta con DTD).
- En el emulador, un servidor falso de 60 líneas en Python y `adb reverse tcp:8080 tcp:8080`.
- Falta la prueba con un Nextcloud real.

## Preguntas de repaso
1. ¿Por qué no se admite HTTP aunque el usuario lo pida?
2. ¿Por qué la respuesta de `PROPFIND` necesita las mismas defensas que el `.kdbx`?
3. ¿Qué significa un 412 y qué hace AirPass al recibirlo?
4. ¿Qué ventaja tiene una contraseña de aplicación de Nextcloud?
