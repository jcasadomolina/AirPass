# 23 · Fusionar dos versiones de una base

## Idea clave
Sincronizar no es copiar el fichero más nuevo: eso **pierde los cambios** del otro lado. Es **fusionar** las dos versiones con reglas deterministas, de forma que los dos dispositivos lleguen al mismo resultado. Y antes de escribir hay que comprobar que nadie ha escrito entretanto.

## Por qué no un servidor propio
Un servidor de AirPass sería superficie de ataque, cuentas, contraseñas y la obligación de no ver nunca los datos (*zero-knowledge*). Importar y exportar a mano pierde cambios. Lo elegido: el `.kdbx` vive en una carpeta que ya sincroniza otro (Drive, OneDrive, Dropbox, Nextcloud) y AirPass fusiona. **La nube solo ve el fichero cifrado.**

## Las reglas (las de KeePass)
![Fusión](../esquemas/fusion.svg)

- **Identidad por UUID**, no por título.
- Lo que solo está en la otra versión se **añade**.
- Si está en las dos, **gana la `LastModificationTime` más reciente** y la otra va al **historial** (unión de historiales, sin repetidos y en orden).
- Si se movió de grupo, manda `LocationChanged`.
- **Borrados**: unión de `<DeletedObjects>`, salvo lo modificado después de borrarse. Sin esa lista, lo borrado en un lado «resucitaría» desde el otro.
- Los **adjuntos** se referencian por número: al copiar una entrada hay que copiar el adjunto y **renumerar** la referencia, o apuntaría al adjunto equivocado.
- Fusionar dos veces no duplica nada (*idempotencia*).

Importar otra base usa las mismas reglas, sin su papelera.

## Leer, fusionar, escribir
**Concurrencia optimista**: no se bloquea el fichero; se detecta si cambió.
1. Al abrir se guarda la **huella** (SHA-256) del fichero leído.
2. Al guardar se vuelve a leer: si la huella cambió, otro dispositivo escribió. Se abre con la clave de la sesión y se fusiona antes de escribir.
3. Si ya no abre con esa clave (cambiaron la contraseña en el otro lado), **no se escribe encima**: se avisa. Proteger los datos del otro lado.

Queda una ventana pequeña entre leer y escribir. En un fichero no se puede cerrar; en WebDAV sí, con `If-Match` ([tema 25](25-hablar-con-un-servidor.md)).

## Varios sitios a la vez
![Varios sitios](../esquemas/varios-sitios.svg)

Una base puede guardarse en varios sitios (un principal y copias). `guardarEn` lee todos, fusiona lo nuevo de cada uno y escribe **el mismo resultado en todos**: convergen. Detalles:
- un sitio caído se salta y se avisa; se pondrá al día la próxima vez;
- si un sitio solo reescribió lo mismo, se anota su huella **sin volver a escribir**, para que la nube no suba el fichero en bucle;
- otra contraseña en cualquier sitio bloquea la escritura en todos;
- un sitio recién añadido con otra base u otra contraseña no se añade.

## Datos en claro: el CSV
Importar y exportar CSV (KeePassXC, Bitwarden, Chrome, Firefox) rompe la regla de «la nube solo ve el cifrado»: **el CSV va en claro**. Por eso hay un aviso obligatorio antes de exportar y un recordatorio de borrarlo. La *inyección de fórmulas* (campos que empiezan por `=`, `+`, `-` o `@` se ejecutan en Excel) no se corrige alterando los valores, porque una contraseña cambiada dejaría de servir; se avisa de no abrirlo con una hoja de cálculo, como hace KeePassXC.

## Preguntas de repaso
1. ¿Qué se perdería si sincronizar fuera «copiar el fichero más nuevo»?
2. ¿Para qué sirve `<DeletedObjects>` al fusionar?
3. ¿Por qué hay que renumerar los adjuntos al copiar una entrada?
4. ¿Qué hace AirPass si el fichero ya no abre con la clave de la sesión?
5. ¿Por qué no se vuelve a escribir un sitio que solo reescribió lo mismo?
