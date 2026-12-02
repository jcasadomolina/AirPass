# 22 · Bloquear y desbloquear sin la contraseña completa

## Idea clave
Escribir una contraseña larga diez veces al día empuja a usar una corta. Las ayudas para desbloquear (unos pocos caracteres, la huella) solo son seguras si se entiende **qué protegen y frente a quién**. Y bloquear solo sirve si ocurre aunque el usuario se olvide.

## Desbloqueo rápido: la seguridad está en las reglas
Tres a seis caracteres se adivinan en segundos si alguien tiene acceso a la memoria. Cifrar la base con ellos daría una **falsa sensación de seguridad**. Por eso la base sigue abierta en memoria pero oculta (como el QuickUnlock de Keepass2Android), y la protección son las reglas:
- **un solo intento**: un fallo cierra la base y borra el código;
- **caducidad**: 15 minutos desde el bloqueo, medidos con un reloj monotónico;
- **nada en disco**: solo se recuerda cuántos caracteres usar;
- el código se guarda como SHA-256(sal aleatoria ‖ últimos caracteres), nunca los caracteres, y se compara en tiempo constante;
- si la contraseña no es más larga que el código, no se permite (el código sería la contraseña entera).

## Huella: que la clave no salga del chip
![Huella](../esquemas/huella.svg)

El esquema es el de KeePassDX y Keepass2Android:
1. Se crea una clave AES-256-GCM en el **Android Keystore** que exige huella **en cada uso** (`setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)`) y se invalida si se registra otra huella.
2. Con ella se cifra la **clave compuesta** de la base (no la contraseña) y se guarda el resultado.
3. Para abrir, `BiometricPrompt` con un `CryptoObject`: el hardware solo deja descifrar después de reconocer la huella.

La clave del Keystore nunca sale del hardware seguro. Si alguien copia los datos de la app, solo tiene un cifrado que no puede usar. Si se añade otra huella al móvil, la clave se invalida y hay que volver a activarla con la contraseña: así nadie puede registrar su dedo y entrar.

## Bloqueo automático: dos relojes
Contar «minutos sin uso» parece trivial, pero hay dos trampas:
- si alguien **atrasa la hora del sistema**, un reloj de pared (`currentTimeMillis`) cree que no ha pasado el tiempo;
- con el equipo **suspendido**, un reloj monotónico (`nanoTime`) puede no avanzar.

`Inactividad` mide con los dos y se queda con el mayor: ninguna de las dos situaciones evita el bloqueo. Los tests usan relojes falsos para no esperar minutos.

Qué cuenta como uso: en el escritorio, un `AWTEventListener` global (teclado, ratón y rueda en cualquier ventana); en Android, los toques en la ventana principal, observados sin consumirlos. Límite conocido: en Android no cuentan el teclado en pantalla ni los diálogos.

## Disponibilidad frente a confidencialidad
¿Qué hacer si al agotarse el tiempo hay cambios sin guardar? Bloquear sin más los perdería. AirPass:
- con desbloqueo rápido, bloquea y los cambios siguen en memoria;
- sin él, **guarda en todos los sitios y después cierra**;
- si no puede guardar, **no bloquea**: avisa y vuelve a contar.

Es un compromiso explícito: perder datos del usuario también es un fallo de seguridad.

## Una trampa de Compose
El bucle del bloqueo vive en un `LaunchedEffect(Unit)`. Un parámetro leído dentro se queda con **el valor del primer momento**. `sinGuardar` y los minutos se leen con `rememberUpdatedState` para ver siempre el actual.

## Preguntas de repaso
1. ¿Por qué no se cifra la base con los caracteres del desbloqueo rápido?
2. ¿Qué se cifra con la clave de la huella y por qué no la contraseña?
3. ¿Por qué la clave de la huella se invalida al registrar otra huella?
4. ¿Qué ataque evita usar también el reloj monotónico, y cuál el de pared?
5. ¿Por qué AirPass no bloquea si no consigue guardar?
