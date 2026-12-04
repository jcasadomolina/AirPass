<p align="center">
  <img src="app-desktop/src/main/resources/airpass.png" alt="Logo de AirPass" width="120">
</p>

<h1 align="center">AirPass</h1>

<p align="center">
  Gestor de contraseñas para Windows y Android, compatible con KeePass.<br>
  Tus contraseñas, cifradas en un fichero tuyo, sincronizadas por donde tú elijas.
</p>

<p align="center">
  <a href="https://github.com/jcasadomolina/AirPass/releases/latest"><img src="https://img.shields.io/github/v/release/jcasadomolina/AirPass?include_prereleases&label=versi%C3%B3n" alt="Versión"></a>
  <a href="https://github.com/jcasadomolina/AirPass/actions/workflows/ci.yml"><img src="https://github.com/jcasadomolina/AirPass/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licencia-GPL--3.0-blue" alt="Licencia GPL-3.0"></a>
</p>

> [!WARNING]
> **Versión beta.** AirPass es un proyecto personal de aprendizaje sobre seguridad y no ha pasado una auditoría externa. Si lo usas con contraseñas reales, guarda copias de tu base de datos.

## Qué hace

- **Compatible con KeePass**: usa el formato abierto KDBX 4. Tu base se abre también con KeePass, KeePassXC o KeePassDX, así que nunca quedas atado a AirPass.
- **Tú eliges dónde vive tu base**: en el dispositivo, en Google Drive, OneDrive o Dropbox, o en tu propio servidor Nextcloud/WebDAV. Y puede estar en varios sitios a la vez.
- **Sincronización sin perder cambios**: al guardar, AirPass fusiona lo que hayas cambiado en otros dispositivos, con las mismas reglas que KeePass.
- **Sincronización por QR en tu Wi-Fi**: el ordenador muestra un código, el móvil lo escanea y las dos bases quedan iguales sin pasar por ninguna nube.
- **Desbloqueo cómodo**: con los últimos caracteres de la contraseña (un solo intento) o con la huella en Android.
- **Bloqueo automático** tras unos minutos sin uso.
- Grupos con color, generador de contraseñas, historial de cada entrada, papelera, importar y exportar KDBX y CSV.

## Descargar

Descarga la última versión en **[Releases](https://github.com/jcasadomolina/AirPass/releases)**.

| Plataforma | Fichero | Cómo instalar |
|---|---|---|
| Windows 10/11 | `AirPass-1.0.1-windows.zip` | Descomprímelo y abre `AirPass.exe`. No necesita instalar Java: lo lleva dentro. |
| Android 7 o posterior | `AirPass-1.0.1.apk` | Ábrelo en el móvil y permite instalar apps de origen desconocido. |

Windows SmartScreen puede avisar de que la app no es conocida, porque el ejecutable no tiene firma de código. Pulsa **Más información → Ejecutar de todas formas**.

## Seguridad

- **Cifrado de KeePass**: AES-256 o ChaCha20 y la clave derivada con Argon2id. La base nueva usa Argon2id con 64 MiB de memoria.
- **Nada sale sin cifrar**: la nube o el servidor solo ven el fichero cifrado. La contraseña maestra no se guarda nunca.
- **Secretos en memoria** en búferes que se borran al bloquear; el portapapeles se vacía a los 12 segundos.
- **Android**: sin capturas de pantalla (FLAG_SECURE), sin copias de seguridad del sistema y acceso solo al fichero que eliges. La huella usa una clave del Android Keystore que nunca sale del hardware seguro.
- **Sincronización**: WebDAV solo por HTTPS y sin pisar lo que otro dispositivo haya escrito; el canal por QR va cifrado y autenticado con AES-256-GCM.
- **Sin criptografía propia**: solo primitivas estándar (BouncyCastle), probadas con los vectores oficiales.

El modelo de amenazas y los requisitos están en [docs/seguridad.md](docs/seguridad.md). Para avisar de una vulnerabilidad, lee [SECURITY.md](SECURITY.md).

![Qué protege tus contraseñas, capa a capa](docs/diagramas/capas-seguridad.png)

## Cómo funciona por dentro

AirPass no tiene servidor propio: la lógica corre en tu dispositivo y la «base de datos» es un fichero `.kdbx` cifrado, que puede vivir en el disco, en la nube o en tu servidor. Cada imagen enlaza a su versión HTML en [docs/diagramas/](docs/diagramas/).

**Arquitectura.** Las dos apps comparten la interfaz; el núcleo lee, fusiona y guarda el formato KDBX, y solo él habla con la criptografía y con los sitios donde se guarda la base.

![Arquitectura de AirPass](docs/diagramas/arquitectura.png)

**Las capas de un fichero `.kdbx`.** Al guardar, los datos atraviesan estas capas de arriba abajo; al abrir, se recorren al revés: primero se autentica y solo después se descifra.

![Las capas de un fichero .kdbx](docs/diagramas/capas-kdbx.png)

**Qué guarda una base.** No son tablas, sino un árbol XML: grupos anidados, entradas con su historial, adjuntos y el registro de lo borrado, que es lo que permite fusionar sin resucitar entradas.

![Qué guarda un fichero .kdbx](docs/diagramas/modelo-datos.png)

**Dónde se ejecuta.** El ejecutable de Windows lleva su propio Java; en Android, la huella usa el Keystore. La nube y Nextcloud solo reciben el fichero ya cifrado.

![Dónde se ejecuta y dónde vive tu base](docs/diagramas/despliegue.png)

**Sincronizar por QR.** El QR lleva una clave de un solo uso; con ella y dos números aleatorios, cada lado deriva sus claves AES-GCM y la base viaja cifrada por la Wi-Fi.

![Sincronizar por QR en la red local](docs/diagramas/secuencia-qr.png)

## Compilar

Requisitos: **JDK 21** y, para Android, el SDK de Android (Android Studio).

```bash
git clone https://github.com/jcasadomolina/AirPass.git
cd AirPass
./gradlew test                                # tests de crypto, core y shared
./gradlew :app-desktop:run                    # abrir la app de escritorio
./gradlew :app-desktop:createDistributable    # carpeta con AirPass.exe
./gradlew :app-android:assembleDebug          # APK de depuración
```

En Windows, usa `gradlew.bat`.

## Estructura

| Módulo | Contenido |
|---|---|
| `crypto` | Primitivas criptográficas: Argon2, AES, ChaCha20, HKDF, AES-GCM, aleatoriedad |
| `core` | Formato KDBX (leer, editar, guardar), fusión, sincronización, WebDAV |
| `shared` | Interfaz común en Compose Multiplatform |
| `app-desktop` | App de Windows |
| `app-android` | App de Android |

Más documentación:
- [docs/analisis-keepass.md](docs/analisis-keepass.md): cómo funciona KeePass y el formato KDBX.
- [docs/plan-desarrollo.md](docs/plan-desarrollo.md): stack, arquitectura y requisitos.
- [docs/adr/](docs/adr/): decisiones de arquitectura.

## Contribuir

- Nada de criptografía propia: solo primitivas de bibliotecas reconocidas.
- Los cambios en `crypto` y `core` necesitan tests.
- No copies código de KeePass: AirPass se implementa a partir de la especificación del formato.

## Licencia

[GPL-3.0](LICENSE). KeePass es una marca de Dominik Reichl; AirPass no está afiliado al proyecto KeePass.
