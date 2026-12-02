# 24 · Un canal seguro en la red local

## Idea clave
Para sincronizar el móvil con el ordenador sin nube hace falta un canal que nadie más en la Wi-Fi pueda leer ni falsificar. No se inventa criptografía: se **combinan primitivas estándar** (HKDF y AES-GCM) con un secreto que solo tiene quien ve la pantalla.

## El protocolo
![Canal QR](../esquemas/canal-qr.svg)

1. El ordenador abre un puerto y muestra un QR: `airpass://sync?v=1&h=<IPs locales>&p=<puerto>&k=<32 bytes aleatorios>`. La clave es de **un solo uso** y solo la tiene quien ve la pantalla.
2. El móvil lo escanea y se conecta. Cada lado envía 32 bytes aleatorios.
3. **HKDF-SHA256**(clave del QR, sal = aleatorio del móvil ‖ aleatorio del ordenador) produce **una clave AES-256-GCM por sentido**. Los aleatorios hacen que cada sesión tenga claves nuevas.
4. Cada mensaje es su longitud + AES-GCM con **nonce = contador**. Nadie puede leerlo, falsificarlo, repetirlo ni cambiarlo de orden: un mensaje repetido o reordenado llega con otro contador y no se autentica.
5. El móvil envía su `.kdbx`; el ordenador lo fusiona y devuelve el resultado; el móvil fusiona. Cada uno guarda su fichero.

## AES-GCM y el nonce
GCM es cifrado autenticado ([tema 04](04-cifrado-autenticado.md)): cifra y añade una etiqueta. Su regla de oro: **no repetir nunca un nonce con la misma clave**, porque revela el XOR de los textos y permite falsificar. Un contador por sentido, con una clave distinta en cada sentido, lo garantiza sin enviar el nonce.

## El QR es entrada no confiable
Cualquiera puede mostrar un QR. Antes de conectar se valida:
- solo direcciones **IPv4 literales de red local** (privadas, de enlace local o el propio equipo), nunca nombres ni Internet;
- puerto ≥ 1024, clave de exactamente 32 bytes, versión 1;
- límite de 64 MiB por mensaje y tiempos de espera; una sola conexión; al cerrar el diálogo se cierra el puerto y se borra la clave.

**Riesgo aceptado**: alguien en la red puede conectarse antes con una clave falsa y gastar el intento. Solo es denegación de servicio: no obtiene nada.

## Diagnosticar una red
Cuando falló («No se encuentra el ordenador»), se tradujo cada error de conexión a una causa probable: tiempo agotado → cortafuegos o aislamiento del router; rechazada → nadie escucha; permiso denegado → permiso de red local de Android ([tema 21](21-el-mismo-codigo-en-android.md)). Truco: abrir `http://IP:PUERTO` en el navegador del móvil; si el ordenador dice «Quien se ha conectado no es AirPass», la red llega y el problema está en la app.

## Qué hace AirPass
- `crypto/Canal.kt`: `hkdfSha256` y AES-GCM con BouncyCastle, probados con los vectores oficiales (RFC 5869 y la especificación de GCM).
- `core/SincronizacionLocal.kt`: `leerInvitacion`, `ServidorSync`, `sincronizarCon`. Tests con sockets reales: intercambio completo, clave falsa rechazada, otra base.
- El escáner de Google Play Services lee el QR sin que AirPass pida permiso de cámara.

## Preguntas de repaso
1. ¿Por qué se usan los dos aleatorios como sal de HKDF en lugar de la clave del QR tal cual?
2. ¿Por qué hay una clave distinta para cada sentido?
3. ¿Qué impide que alguien en la Wi-Fi repita un mensaje grabado?
4. ¿Por qué el QR solo admite IPv4 de red local?
