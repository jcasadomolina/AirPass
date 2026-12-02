# 20 · Contraseñas aleatorias y entropía

## Idea clave
Una contraseña generada es tan fuerte como **el número de posibilidades entre las que se eligió**, y solo si se eligió **sin sesgo**. Tres errores típicos lo estropean: el sesgo de módulo, colocar siempre en el mismo sitio los caracteres obligatorios y medir la fuerza con una fórmula que no corresponde.

## Sesgo de módulo
Tomar un byte aleatorio (0-255) y hacer `byte % n` parece elegir entre `n` caracteres, pero si 256 no es múltiplo de `n`, los primeros valores salen más veces. Con 76 caracteres: 256 = 3·76 + 28, así que los 28 primeros aparecen 4 veces de cada 256 y los demás 3.

`SecureRandom.nextInt(n)` no tiene ese problema: descarta los valores sobrantes y vuelve a sortear (*rechazo*). AirPass usa siempre `nextInt`.

## «Al menos uno de cada grupo» sin dejar huella
Si se exige una mayúscula, una minúscula, un dígito y un símbolo, lo fácil es poner primero uno de cada y después rellenar. Pero entonces el atacante sabe que **el primer carácter es una mayúscula**. AirPass pone uno de cada grupo y después **baraja** toda la contraseña con Fisher-Yates (cada permutación igual de probable).

## Medir la fuerza
- **Contraseña generada**: bits = longitud × log2(caracteres posibles). 16 caracteres de 84 posibles ≈ 102 bits; 8 ≈ 51. Con «uno de cada grupo» es algo menor; KeePass y KeePassXC lo calculan igual. La barra llega a verde a 128 bits.
- **Contraseña escrita por el usuario** (`estimarBits`): longitud × log2 de los tipos de caracteres que usa. Es una **cota superior**: no detecta palabras de diccionario ni patrones («Password1!» sale mejor de lo que es).

## Reparto por capas
El sorteo está en `crypto` (`contrasenaAleatoria`), las opciones en `core` (`OpcionesGenerador`, `bits()`) y la pantalla en `shared`. La interfaz nunca ve `crypto`: solo pide «genera con estas opciones».

## La fecha del cambio de contraseña
KDBX no guarda «cuándo cambió la contraseña». Se deduce del historial sin ampliar el formato: desde la versión más reciente hacia atrás, la primera cuya anterior tenía otra contraseña. La comparación usa `MessageDigest.isEqual` (tiempo constante).

## Una anécdota sobre tests
El valor esperado de un test de fechas se calculó de cabeza y estuvo mal dos veces (un Base64 inventado y un año de más). El test lo detectó. **Los valores esperados se calculan con una herramienta independiente**, no a mano.

## Preguntas de repaso
1. ¿Por qué `byte % 76` no es uniforme y `nextInt(76)` sí?
2. ¿Qué filtra un generador que pone siempre la mayúscula obligatoria al principio?
3. ¿Cuántos bits tiene una contraseña de 12 caracteres elegidos entre 64?
4. ¿Por qué `estimarBits` es solo una cota superior?
