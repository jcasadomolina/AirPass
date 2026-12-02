# 26 · Una interfaz para dos plataformas

## Idea clave
Escritorio y Android comparten casi toda la interfaz. Cada app solo pone lo que es de su plataforma: elegir ficheros, recordar preferencias, la huella. Compartir reduce código, pero exige conocer **qué es común de verdad** y las trampas del marco de interfaz (Compose).

## El source set intermedio
En Kotlin Multiplatform, `commonMain` no puede usar Java. Pero los dos destinos de AirPass son JVM (escritorio y Android). Se creó un source set intermedio, **`jvmComun`**, del que dependen los dos: puede usar `core` y `java.*`. Lo que difiere se declara con `expect`/`actual` (por ejemplo, «atrás» es `BackHandler` en Android y nada en el escritorio).

## Qué es de cada uno
| Común (`shared`) | Escritorio | Android |
|---|---|---|
| Pantallas, diálogos, tema, iconos, logo | `FileDialog`, rutas | Selector de documentos, Uri |
| Generador, edición, opciones | `Preferences` (registro) | `SharedPreferences` |
| Asistente de servicios, WebDAV, «Dónde se guarda» | Carpetas de Drive/OneDrive | Apps instaladas, Play Store |
| `Inactividad` | `AWTEventListener` | `pointerInput` |

## Diseño
- Tema claro y oscuro según el sistema; paleta casi negra, fondo #F1F0ED y verde #1F9D5C.
- Iconos propios dibujados como trazos, sin emojis ni la librería de Material.
- Animaciones con un propósito (un botón que pasa a «trabajando» y a ✓, tarjetas que se elevan al pasar el ratón, botones flotantes que se recogen al hacer scroll).
- **Logo**: un ojo de cerradura hecho de dos formas geométricas (círculo verde y trapecio), con el cruce en un tercer tono, al estilo de los logos de Google. Sirve en 16 px y en 512 px.

## Trampas encontradas
- `AlertDialog` atenúa el color del texto: hay que fijar `onSurface` o se ve gris.
- Un `LaunchedEffect(Unit)` se queda con el valor inicial de los parámetros: `rememberUpdatedState` ([tema 22](22-desbloquear-sin-la-contrasena.md)).
- La lista de navegación se guarda como UUID, no como objetos `Grupo`, porque el árbol se reconstruye tras cada cambio.
- El campo de búsqueda no tenía el foco al abrirse: `FocusRequester`.

## Revisar sin capturas
FLAG_SECURE deja negras las capturas de Android. Para revisar el diseño, `ImageComposeScene` dibuja las pantallas a PNG en el ordenador, en claro y en oscuro, con un programa temporal. Así se encontraron textos grises y etiquetas partidas.

## Preguntas de repaso
1. ¿Por qué `commonMain` no servía para la interfaz de AirPass y `jvmComun` sí?
2. ¿Qué le queda a cada app después de mover la interfaz a `shared`?
3. ¿Cómo se revisa el aspecto de una pantalla que no deja hacer capturas?
