#!/usr/bin/env python3
"""Packs release/aivrelon-input/aivrelon.jar (made by build.sh) for Windows and Linux x64."""
import hashlib, json, shutil, tarfile, tempfile, zipfile
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PARTS = ROOT/'.tools/portable'      # Temurin 25 runtimes, their release JSON and JavaFX jars
JAR = ROOT/'release/aivrelon-input/aivrelon.jar'
OUT = ROOT/'release'
FX = Path.home()/'Library/Caches/Coursier/v1/https/repo1.maven.org/maven2/org/openjfx'
# Menlo ships only with macOS. Without a replacement code would use a proportional font.
FONT = {'windows': 'Consolas', 'linux': 'Monospaced'}

def checked_runtime(system):
    f = PARTS/f'{system}.jre'
    digests = [a['digest'].split(':')[1] for a in json.loads((PARTS/'temurin.json').read_text())['assets']
               if f'jre_x64_{system}_hotspot' in a['name'] and a['name'].endswith(('.tar.gz', '.zip'))]
    if hashlib.sha256(f.read_bytes()).hexdigest() not in digests: raise SystemExit(f'Checksum mismatch: {f}')
    return f

def pack(system):
    win = system == 'windows'
    name = f'aivrelon-{system}-x64'
    runtime = checked_runtime(system)
    mac = set()
    for m in ('graphics', 'base', 'controls'):
        with zipfile.ZipFile(next((FX/f'javafx-{m}/27.0.1.1').glob('*-mac-aarch64.jar'))) as z: mac.update(z.namelist())
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)/name
        lib = root/'lib'
        lib.mkdir(parents=True)
        with zipfile.ZipFile(JAR) as src, zipfile.ZipFile(lib/'aivrelon.jar', 'w', zipfile.ZIP_DEFLATED) as dst:
            for e in src.infolist():
                p = e.filename
                if e.is_dir() or p in mac and p != 'META-INF/MANIFEST.MF' or p.endswith(('.dylib', '.jnilib', 'module-info.class')) \
                   or p.startswith(('javafx/', 'com/sun/javafx/', 'com/sun/glass/', 'com/sun/prism/')): continue
                data = src.read(e)
                if p == 'styles.css':
                    assert b'"Menlo"' in data
                    data = data.replace(b'"Menlo"', f'"{FONT[system]}"'.encode())
                dst.writestr(p, data)
            assert {'forge/Main.class', 'forge/PullPanel.class', 'forge/GitPanel.class', 'styles.css', 'aivrelon.png'} <= set(dst.namelist())
        jars = list(PARTS.glob(f"javafx-*-{'win' if win else 'linux'}.jar"))
        assert len(jars) == 3
        for j in jars: shutil.copy2(j, lib)
        with zipfile.ZipFile(JAR) as z: (root/'aivrelon.png').write_bytes(z.read('aivrelon.png'))
        if win:
            with zipfile.ZipFile(runtime) as z: z.extractall(root)
        else:
            with tarfile.open(runtime) as z: z.extractall(root, filter='data')
        next(root.glob('jdk-*')).rename(root/'runtime')
        opts = '-Dfile.encoding=UTF-8 --enable-native-access=ALL-UNNAMED -cp "lib/*" forge.Main'
        start = 'aivrelon.cmd' if win else 'sh aivrelon.sh'
        if win:
            (root/'aivrelon.cmd').write_text(f'@echo off\nsetlocal\npushd "%~dp0"\nstart "" "runtime\\bin\\javaw.exe" {opts}\npopd\n', newline='\r\n')
        else:
            (root/'aivrelon.sh').write_text(f'#!/bin/sh\nset -eu\ncd "$(dirname "$0")"\nexec ./runtime/bin/java {opts}\n')
            (root/'aivrelon.sh').chmod(0o755)
        (root/'START.txt').write_text(f'''aivrelon · {system} x64

Extract the complete archive to a writable folder. Start with {start}.
Java 25 is bundled. Keep lib and runtime alongside the launcher.
{'' if win else 'Linux needs a graphical session and GTK 3.' + chr(10)}
Open a folder from the project name. Use Ctrl+S to save.
Source control and pull requests need Git installed and on PATH.
{'Git for Windows includes a credential store.' if win else 'To stay signed in, set up a Git credential helper such as libsecret.'}
Without a credential store the sign-in lasts until aivrelon closes.
Install language toolchains and AI providers separately.
Review AI permissions before enabling automation. Project scripts run with your account privileges.
Voice capture and the SDK download panel are available in the Mac build only.

This build was assembled on macOS. It has not been run on {system}.
It includes Eclipse Temurin OpenJDK 25 (see runtime/legal), JavaFX 27.0.1.1,
Scala 3, RichTextFX and Gson.
''', encoding='utf-8')
        out = OUT/(name + ('.zip' if win else '.tar.gz'))
        part = out.with_name(out.name + '.part')
        if win:
            with zipfile.ZipFile(part, 'w', zipfile.ZIP_DEFLATED, compresslevel=5) as z:
                for f in sorted(root.rglob('*')):
                    if f.is_file(): z.write(f, f.relative_to(tmp))
        else:
            with tarfile.open(part, 'w:gz', compresslevel=5) as z: z.add(root, name)
        part.replace(out)
    return f'{out.name} {out.stat().st_size}'

if __name__ == '__main__':
    with ProcessPoolExecutor(2) as pool:
        for line in pool.map(pack, ('windows', 'linux')): print(line)
