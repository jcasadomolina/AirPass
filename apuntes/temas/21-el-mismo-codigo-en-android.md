# 21 · El mismo código en Android

## Idea clave
Un código probado en la JVM de escritorio **no está probado en Android**: otra máquina virtual (ART), otras bibliotecas del sistema, otro proveedor criptográfico (Conscrypt) y otras reglas de permisos que cambian con cada versión. Hay que probar en el dispositivo y conocer el modelo de seguridad de la plataforma.

## Lo que se rompió al llevar el núcleo
- **XML**: el analizador de Android rechaza la opción `disallow-doctype-decl` con una excepción. La defensa contra XXE pasó a tres capas portables: rechazar a mano un `<!DOCTYPE` antes de analizar (y los bytes nulos, para no fallar con UTF-16), intentar la opción donde exista y comprobar `documento.doctype == null` después ([tema 14](14-el-xml-y-los-campos-protegidos.md)).
- **ChaCha20**: con el ChaCha20 del sistema las contraseñas salían como basura, **sin ningún error**. Se cambió a la implementación de BouncyCastle. Regla: para un formato de fichero, **la misma implementación criptográfica en todas las plataformas**; los vectores de prueba lo validan.
- **Rendimiento**: Argon2 en Java puro tarda unos 35 s en el emulador. Riesgo anotado.

## El modelo de seguridad de Android
- **Selector de documentos (SAF)**: AirPass no pide permiso para leer el almacenamiento; el sistema le da acceso **solo al fichero elegido** (mínimo privilegio). Para recordarlo tras reiniciar hace falta `takePersistableUriPermission`. AirPass libera los permisos de los documentos que ya no usa ninguna base.
- **FLAG_SECURE**: impide capturas y grabaciones de pantalla y deja en blanco la miniatura de «recientes». Efecto secundario: las capturas para revisar el diseño salen negras, y se hacen con `ImageComposeScene` o leyendo la pantalla con `uiautomator`.
- **allowBackup=false**: la base no viaja en las copias de seguridad del sistema.
- **Portapapeles**: el extra `IS_SENSITIVE` oculta la vista previa (Android 13+) y se borra a los 12 s.
- **Visibilidad de paquetes**: desde Android 11, para saber si Drive está instalado hay que declararlo en `<queries>`.

## Cada targetSdk cambia las reglas
- **Android 17 (targetSdk 37)**: la «protección de la red local» bloquea las conexiones a la red de casa sin el permiso de ejecución `ACCESS_LOCAL_NETWORK`. El síntoma fue «No se encuentra el ordenador» con los dos en la misma Wi-Fi. El test instrumentado no lo detectó porque usaba 127.0.0.1, que no está restringido. Lección: **probar con la red real** y leer los cambios de comportamiento de cada versión.
- **HTTP en claro**: Android lo bloquea por defecto incluso hacia `localhost`. Para probar WebDAV contra un servidor local se añadió una configuración de red **solo en la compilación de depuración** (`app-android/src/debug/`).

## Iconos
- **Icono adaptable** (Android 8+): fondo y primer plano por separado; el sistema lo recorta en la forma de cada móvil. El logo debe caber en la zona segura (66 de 108 dp).
- **Capa monocroma**: Android 13 la colorea para los iconos temáticos.
- PNG en `mipmap-*` para las versiones anteriores.

## Cómo se prueba sin manos
`adb` + `uiautomator dump` para leer la pantalla y pulsar por texto; `adb shell cp` simula a otro dispositivo cambiando el fichero (mantiene el permiso; `adb push` lo revoca); `adb reverse tcp:8080 tcp:8080` hace que el `localhost` del emulador llegue al ordenador; `adb -e emu finger touch 1` simula una huella.

## Preguntas de repaso
1. ¿Por qué no basta con que los tests de `core` pasen en el ordenador?
2. ¿Qué ventaja de seguridad tiene el selector de documentos frente al permiso de almacenamiento?
3. ¿Por qué el test del QR no detectó el fallo de la red local?
4. ¿Qué hace FLAG_SECURE y qué molestia trae para el desarrollo?
