# 19 · Editar y guardar sin romper el fichero

## Idea clave
Editar una base de datos son tres problemas distintos: **cambiar el XML sin perder historia**, **no pedir la contraseña cada vez que se guarda** y **no dejar nunca el fichero a medias**. Cada uno tiene su técnica.

## Editar sin perder historia
- **UUID aleatorio** de 16 bytes para cada entrada o grupo nuevo: es su identidad para siempre, aunque cambie el título.
- **Historial**: antes de modificar una entrada se guarda una copia en su `<History>`. Una contraseña cambiada por error se recupera. «Volver a la versión anterior» hace lo mismo al revés: la versión actual pasa al historial antes de restaurar, así que **restaurar se puede deshacer**.
- **Papelera frente a borrado**: si la base tiene papelera (`Meta/RecycleBinEnabled`), borrar mueve la entrada allí. Si no, se elimina y se anota su UUID en `<DeletedObjects>`. Esa lista es la que luego permite a la sincronización distinguir «se borró a propósito» de «falta porque nunca llegó» ([tema 23](23-fusionar-dos-versiones.md)).
- **Fechas de KDBX 4**: segundos desde el año 1, en un Int64 little-endian codificado en Base64. Hasta 1970 hay 62 135 596 800 segundos. Una fecha que no se entiende se muestra como «Desconocida»: es un dato del fichero, no debe romper la app.
- Un campo que el fichero marca como **protegido** sigue cifrado con el flujo interno al editarlo, aunque sea uno que AirPass no protegería por sí mismo (por ejemplo, las notas).

## La clave compuesta en memoria
KeePass no pide la contraseña al guardar: conserva la **clave compuesta** (SHA-256 de la contraseña, 32 bytes). De ella no se puede recuperar la contraseña, pero sí derivar otra vez las claves del fichero. AirPass hace lo mismo: `BaseDeDatos` la guarda, y `borrarSecretos()` la rellena con ceros al bloquear. Guardar una base ya bloqueada lanza una excepción: así nunca se escribe un fichero cifrado con una clave de ceros.

La misma clave compuesta sirve para comprobar la contraseña al activar el desbloqueo rápido (comparación en tiempo constante) y es lo que se cifra con la huella ([tema 22](22-desbloquear-sin-la-contrasena.md)).

## Guardado atómico (SR-10)
![Guardado atómico](../esquemas/guardado-atomico.svg)

1. Generar los bytes.
2. **Comprobar que se pueden volver a abrir** antes de tocar el original (`guardarVerificado`).
3. Escribirlos en un fichero temporal **de la misma carpeta**.
4. `force(true)`: obliga al sistema a llevarlos al disco (*fsync*).
5. Renombrar el temporal sobre el original con `ATOMIC_MOVE`.

Un renombrado dentro del mismo volumen es atómico: o queda el fichero antiguo o queda el nuevo, nunca uno a medias, aunque se vaya la luz. Por eso el temporal va en la misma carpeta y no en `/tmp`.

## Cuando no hay atomicidad: Android
Con el selector de documentos de Android no hay rutas ni renombrado: solo una `Uri`. `escribirEnUri` hace lo mejor posible:
- abre con `"rwt"` y además **trunca a mano**, porque algunos proveedores no truncan y dejarían restos del fichero anterior al final;
- `fd.sync()`;
- **relee y compara**; si algo falla, reescribe el contenido anterior.

Lección: cuando una garantía no está disponible, se compensa con **verificación y vuelta atrás**, y se documenta el límite (si falla también la vuelta atrás, el fichero puede quedar dañado).

## Varios sitios a la vez
`guardarEn` aplica estas escrituras a una lista de sitios: fichero, documento de Android o servidor WebDAV. Lo explica el [tema 23](23-fusionar-dos-versiones.md).

## Qué hace AirPass
- `EditarKdbx.kt`: `anadirEntrada`, `modificarEntrada`, `borrarEntrada`, `restaurarVersionAnterior`, `anadirGrupo`.
- `crearKdbx`: base nueva con AES-256, Argon2id (64 MiB, 2 iteraciones, 2 hilos), GZip y papelera.
- Comprobado con un oráculo externo: KeePassXC abre los ficheros editados por AirPass.

## Preguntas de repaso
1. ¿Por qué conservar la clave compuesta no equivale a guardar la contraseña?
2. ¿Para qué sirve `<DeletedObjects>` si ya existe la papelera?
3. ¿Por qué el fichero temporal tiene que estar en la misma carpeta que el original?
4. ¿Qué hace `escribirEnUri` para compensar que no puede renombrar?
5. ¿Por qué restaurar una versión anterior se puede deshacer?
