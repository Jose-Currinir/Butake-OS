#!/usr/bin/env python3
"""Revisa que cada app privilegiada de la imagen tenga autorizados sus permisos privilegiados de plataforma.

Butake OS usa ro.control_privapp_permissions=enforce: si una priv-app pide un permiso privilegiado de la plataforma
que no está en ninguna lista privapp-permissions, Android no termina de arrancar (se queda en la animación).

Uso: revisar-permisos.py target_files.zip [lista-extra.xml ...]
     (las listas extra reemplazan a las del mismo nombre dentro de target-files, como hace firmar.sh)
Sale con código 1 si falta algo. Necesita aapt2 del SDK de Android en el Mac.
"""
import glob
import os
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

AAPT2 = os.path.expanduser("~/Library/Android/sdk/build-tools/36.0.0/aapt2")
# Apps firmadas con la llave de plataforma: reciben sus permisos por firma, no necesitan lista.
POR_FIRMA = {"com.android.shell"}


def main():
    tf, extras = sys.argv[1], sys.argv[2:]
    with tempfile.TemporaryDirectory() as tmp:
        with zipfile.ZipFile(tf) as z:
            for n in z.namelist():
                if (n == "SYSTEM/framework/framework-res.apk"
                        or ("/priv-app/" in n and n.endswith(".apk"))
                        or ("/etc/permissions/" in n and n.endswith(".xml"))):
                    z.extract(n, tmp)
        for extra in extras:
            destinos = glob.glob(os.path.join(tmp, "SYSTEM", "**", os.path.basename(extra)), recursive=True)
            if not destinos:
                sys.exit("%s no está en target-files" % os.path.basename(extra))
            for d in destinos:
                with open(extra, "rb") as f, open(d, "wb") as g:
                    g.write(f.read())

        manifiesto = subprocess.run([AAPT2, "dump", "xmltree", "--file", "AndroidManifest.xml",
                                     os.path.join(tmp, "SYSTEM/framework/framework-res.apk")],
                                    capture_output=True, text=True, check=True).stdout
        privilegiados, actual = set(), None
        for linea in manifiesto.splitlines():
            if re.match(r"\s*E: permission ", linea):
                actual = None
            m = re.search(r'android:name\(0x01010003\)="([^"]+)"', linea)
            if m and actual is None:
                actual = m.group(1)
            m = re.search(r"protectionLevel\(0x01010009\)=(0x[0-9a-f]+)", linea)
            if m and actual:
                if int(m.group(1), 16) & 0x10:
                    privilegiados.add(actual)
                actual = None

        permitidos = {}
        for f in glob.glob(os.path.join(tmp, "SYSTEM", "**", "etc", "permissions", "*.xml"), recursive=True):
            try:
                raiz = ET.parse(f).getroot()
            except ET.ParseError as error:
                sys.exit("Lista ilegible %s: %s" % (f, error))
            for bloque in raiz.iter("privapp-permissions"):
                conjunto = permitidos.setdefault(bloque.get("package"), set())
                for p in bloque:
                    conjunto.add(p.get("name"))

        faltas = 0
        for apk in sorted(glob.glob(os.path.join(tmp, "SYSTEM", "**", "priv-app", "*", "*.apk"), recursive=True)):
            info = subprocess.run([AAPT2, "dump", "badging", apk], capture_output=True, text=True).stdout
            m = re.search(r"package: name='([^']+)'", info)
            if not m or m.group(1) in POR_FIRMA:
                continue
            pide = set(re.findall(r"uses-permission: name='([^']+)'", info))
            falta = sorted((pide & privilegiados) - permitidos.get(m.group(1), set()))
            if falta:
                faltas += 1
                print("FALTA %s: %s" % (m.group(1), ", ".join(falta)))
        print("Permisos privilegiados revisados: %d apps con faltas" % faltas)
        sys.exit(1 if faltas else 0)


if __name__ == "__main__":
    main()
