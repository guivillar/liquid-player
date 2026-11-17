#!/usr/bin/env python3
"""Gera o MD5 de referência do áudio ALAC usando o decodificador da Apple (afconvert, macOS).

O app calcula o mesmo MD5 (PCM inteiro, profundidade de bits do arquivo, little-endian,
intercalado). Como o ALAC é sem perdas, os valores só coincidem se a decodificação no Android
for idêntica bit a bit.

Uso:
  tools/referencia-alac.py ARQUIVO_OU_PASTA [...]           -> imprime "md5<TAB>formato<TAB>caminho"
  tools/referencia-alac.py --compara RELATORIO.txt RAIZ     -> confere o relatório gerado pelo app
"""
import hashlib
import os
import re
import subprocess
import sys
import tempfile


def afinfo(path):
    out = subprocess.run(["/usr/bin/afinfo", path], capture_output=True, text=True).stdout
    m = re.search(r"(\d+) ch,\s+(\d+) Hz, '?(\w+)'?", out)
    bits = re.search(r"from (\d+)-bit source", out)
    return {
        "channels": int(m.group(1)), "rate": int(m.group(2)), "codec": m.group(3),
        "bits": int(bits.group(1)) if bits else 16,
    }


def wav_data_md5(wav):
    h = hashlib.md5()
    with open(wav, "rb") as f:
        assert f.read(4) == b"RIFF"
        f.read(4)
        assert f.read(4) == b"WAVE"
        while True:
            hdr = f.read(8)
            if len(hdr) < 8:
                raise ValueError("WAV sem bloco data")
            cid, size = hdr[:4], int.from_bytes(hdr[4:], "little")
            if cid == b"data":
                left = size
                while left:
                    chunk = f.read(min(left, 1 << 20))
                    if not chunk:
                        break
                    h.update(chunk)
                    left -= len(chunk)
                return h.hexdigest()
            f.seek(size + (size & 1), 1)


def reference(path):
    info = afinfo(path)
    if info["codec"] != "alac":
        return None, info
    with tempfile.TemporaryDirectory() as tmp:
        wav = os.path.join(tmp, "ref.wav")
        subprocess.run(["/usr/bin/afconvert", "-f", "WAVE", "-d", "LEI%d" % info["bits"], path, wav],
                       check=True, capture_output=True)
        return wav_data_md5(wav), info


def files(args):
    for a in args:
        if os.path.isdir(a):
            for dp, dn, fn in os.walk(a):
                dn[:] = [d for d in dn if not d.startswith(".")]
                for n in sorted(fn):
                    if n.lower().endswith(".m4a") and not n.startswith("."):
                        yield os.path.join(dp, n)
        else:
            yield a


def compare(report, root):
    """Lê as linhas 'MD5 <caminho relativo> | <decodificador> | <md5>' do relatório do app."""
    ok = bad = 0
    for line in open(report, encoding="utf-8"):
        m = re.match(r"MD5\s+(.+?)\s+\|\s+(.+?)\s+\|\s+([0-9a-f]{32})\s*$", line.strip())
        if not m:
            continue
        rel, dec, md5 = m.groups()
        ref, info = reference(os.path.join(root, rel))
        if ref is None:
            print("IGNORADO (não é ALAC, sem referência sem perdas)  %s" % rel)
            continue
        same = ref == md5
        ok += same
        bad += not same
        print("%s  %-28s %d-bit/%d Hz  %s" % ("IGUAL " if same else "DIFERE", dec, info["bits"], info["rate"], rel))
    print("\n%d iguais, %d diferentes" % (ok, bad))
    return bad == 0


if __name__ == "__main__":
    if len(sys.argv) >= 2 and sys.argv[1] == "--compara":
        sys.exit(0 if compare(sys.argv[2], sys.argv[3]) else 1)
    for p in files(sys.argv[1:]):
        md5, info = reference(p)
        print("%s\t%s %d-bit %d Hz\t%s" % (md5 or "-", info["codec"], info["bits"], info["rate"], p))
