"""Genera kdbx31-aes-aeskdf.kdbx, un fichero KDBX 3.1 de prueba (contraseña «airpass-test»).

Está escrito desde la especificación del formato, en otro lenguaje y sin compartir código con AirPass, para que un
error de AirPass al leer KDBX 3.1 no se repita aquí. Tiene lo que suele traer una base de Keepass2Android: AES-KDF,
contraseñas con Salsa20, fechas ISO, un adjunto comprimido en Meta/Binaries y una versión en el historial.
Uso: python generar-kdbx31.py (necesita el paquete cryptography).
"""
import base64
import gzip
import hashlib
import os
import struct

from cryptography.hazmat.primitives import padding
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

CONTRASENA = b"airpass-test"
RONDAS = 6000


def salsa20(clave, nonce):
    """Generador del flujo Salsa20/20 (bytes), según la especificación de Bernstein."""
    def rotl(v, c):
        return ((v << c) & 0xFFFFFFFF) | (v >> (32 - c))

    def qr(x, a, b, c, d):
        x[b] ^= rotl((x[a] + x[d]) & 0xFFFFFFFF, 7)
        x[c] ^= rotl((x[b] + x[a]) & 0xFFFFFFFF, 9)
        x[d] ^= rotl((x[c] + x[b]) & 0xFFFFFFFF, 13)
        x[a] ^= rotl((x[d] + x[c]) & 0xFFFFFFFF, 18)

    k = struct.unpack("<8I", clave)
    n = struct.unpack("<2I", nonce)
    c = struct.unpack("<4I", b"expand 32-byte k")
    contador = 0
    while True:
        estado = [c[0], k[0], k[1], k[2], k[3], c[1], n[0], n[1],
                  contador & 0xFFFFFFFF, contador >> 32, c[2], k[4], k[5], k[6], k[7], c[3]]
        x = list(estado)
        for _ in range(10):
            qr(x, 0, 4, 8, 12); qr(x, 5, 9, 13, 1); qr(x, 10, 14, 2, 6); qr(x, 15, 3, 7, 11)
            qr(x, 0, 1, 2, 3); qr(x, 5, 6, 7, 4); qr(x, 10, 11, 8, 9); qr(x, 15, 12, 13, 14)
        yield from struct.pack("<16I", *[(a + b) & 0xFFFFFFFF for a, b in zip(x, estado)])
        contador += 1


# Comprobación con el vector de eSTREAM (conjunto 1, vector 0) antes de usarlo.
assert bytes(b for _, b in zip(range(16), salsa20(b"\x80" + bytes(31), bytes(8)))).hex() == "e3be8fdd8beca2e3ea8ef9475b29a6e7"

semilla_maestra, semilla_kdf, iv, clave_flujo, inicio = (os.urandom(n) for n in (32, 32, 16, 32, 32))


def campo(tipo, valor):
    return struct.pack("<BH", tipo, len(valor)) + valor


cabecera = struct.pack("<III", 0x9AA2D903, 0xB54BFB67, 0x00030001) + b"".join([
    campo(2, bytes.fromhex("31c1f2e6bf714350be5805216afc5aff")),
    campo(3, struct.pack("<I", 1)),
    campo(4, semilla_maestra),
    campo(5, semilla_kdf),
    campo(6, struct.pack("<Q", RONDAS)),
    campo(7, iv),
    campo(8, clave_flujo),
    campo(9, inicio),
    campo(10, struct.pack("<I", 2)),
    campo(0, b"\r\n\r\n"),
])

flujo = salsa20(hashlib.sha256(clave_flujo).digest(), bytes.fromhex("e830094b97205d2a"))


def protegido(texto):
    claro = texto.encode()
    return base64.b64encode(bytes(b ^ next(flujo) for b in claro)).decode()


uuid_raiz, uuid_entrada = (base64.b64encode(os.urandom(16)).decode() for _ in range(2))
adjunto = base64.b64encode(gzip.compress("hola desde KDBX 3".encode())).decode()
cabecera_hash = base64.b64encode(hashlib.sha256(cabecera).digest()).decode()
# El orden del documento manda en el flujo: primero la contraseña actual y después la del historial.
actual, anterior = protegido("secreto31"), protegido("antigua31")
xml = f"""<?xml version="1.0" encoding="utf-8" standalone="yes"?>
<KeePassFile><Meta><Generator>generar-kdbx31.py</Generator><HeaderHash>{cabecera_hash}</HeaderHash>
<DatabaseName>Prueba 3.1</DatabaseName><DatabaseNameChanged>2024-03-01T10:00:00Z</DatabaseNameChanged>
<MemoryProtection><ProtectPassword>True</ProtectPassword></MemoryProtection>
<RecycleBinEnabled>False</RecycleBinEnabled>
<Binaries><Binary ID="0" Compressed="True">{adjunto}</Binary></Binaries></Meta>
<Root><Group><UUID>{uuid_raiz}</UUID><Name>Prueba 3.1</Name>
<Times><CreationTime>2024-03-01T10:00:00Z</CreationTime><LastModificationTime>2024-03-01T10:00:00Z</LastModificationTime></Times>
<Entry><UUID>{uuid_entrada}</UUID>
<Times><CreationTime>2024-03-01T10:00:00Z</CreationTime><LastModificationTime>2024-03-02T12:30:00Z</LastModificationTime></Times>
<String><Key>Title</Key><Value>Correo</Value></String><String><Key>UserName</Key><Value>ana</Value></String>
<String><Key>Password</Key><Value Protected="True">{actual}</Value></String>
<Binary><Key>nota.txt</Key><Value Ref="0" /></Binary>
<History><Entry><UUID>{uuid_entrada}</UUID>
<Times><CreationTime>2024-03-01T10:00:00Z</CreationTime><LastModificationTime>2024-03-01T10:00:00Z</LastModificationTime></Times>
<String><Key>Title</Key><Value>Correo</Value></String><String><Key>UserName</Key><Value>ana</Value></String>
<String><Key>Password</Key><Value Protected="True">{anterior}</Value></String></Entry></History>
</Entry></Group><DeletedObjects /></Root></KeePassFile>"""

datos = gzip.compress(xml.encode())
bloques = struct.pack("<I", 0) + hashlib.sha256(datos).digest() + struct.pack("<i", len(datos)) + datos
bloques += struct.pack("<I", 1) + bytes(32) + struct.pack("<i", 0)

compuesta = hashlib.sha256(hashlib.sha256(CONTRASENA).digest()).digest()
ecb = Cipher(algorithms.AES(semilla_kdf), modes.ECB()).encryptor()
transformada = compuesta
for _ in range(RONDAS):
    transformada = ecb.update(transformada)
clave = hashlib.sha256(semilla_maestra + hashlib.sha256(transformada).digest()).digest()

relleno = padding.PKCS7(128).padder()
claro = relleno.update(inicio + bloques) + relleno.finalize()
cbc = Cipher(algorithms.AES(clave), modes.CBC(iv)).encryptor()
with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "kdbx31-aes-aeskdf.kdbx"), "wb") as f:
    f.write(cabecera + cbc.update(claro) + cbc.finalize())
print("kdbx31-aes-aeskdf.kdbx generado")
