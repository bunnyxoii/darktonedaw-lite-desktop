#!/bin/bash
set -e
umask 022
export JAVA_HOME=${JAVA_HOME:-$HOME/workspace/toolchain/jdk-17.0.20.1+1}
cd "$(dirname "$0")"
V=3.28
export V
rm -rf dist staging && mkdir -p dist staging/app
# fat jar
cd build/classes && $JAVA_HOME/bin/jar cfe ../../staging/app/DarkToneDAW-Lite.jar com.bunny.darktonedawlite.desktop.Main . >/dev/null && cd ../..
rm -rf staging/stdlibx && mkdir staging/stdlibx && cd staging/stdlibx && $JAVA_HOME/bin/jar xf $HOME/workspace/darktonedaw-lite-desktop/build/kotlin-stdlib.jar && rm -rf META-INF && $JAVA_HOME/bin/jar uf $HOME/workspace/darktonedaw-lite-desktop/staging/app/DarkToneDAW-Lite.jar . && cd $HOME/workspace/darktonedaw-lite-desktop
cp README.md LICENSE staging/app/ 2>/dev/null || true
# linux runtime via jlink
$JAVA_HOME/bin/jlink --add-modules java.base,java.desktop,java.logging --strip-debug --no-header-files --no-man-pages --compress=2 --output staging/linux-runtime
mkdir -p staging/linux/DarkToneDAW-Lite/lib
cp -r staging/linux-runtime staging/linux/DarkToneDAW-Lite/runtime
cp staging/app/DarkToneDAW-Lite.jar README.md LICENSE staging/linux/DarkToneDAW-Lite/
# Bundled libXtst (v3.25): Java's X11 window library needs
# libXtst.so.6, but a plain `dpkg -i` on Ubuntu does not pull
# libxtst6 in, so the GUI died silently with UnsatisfiedLinkError.
# Ship our own copy (Ubuntu noble libxtst6 1.2.3, MIT/X11 licence
# in LICENSE-libXtst.txt) and put lib/ first on the loader path,
# so .deb/.rpm/tar.gz/AppImage all run with or without libxtst6
# installed. It is NOT in the .deb Depends / .rpm Requires:
# keeping it there made `dpkg -i` refuse to configure the
# package on a machine without libxtst6, even though the
# bundled copy runs fine (repeat hunt Dec 19 2026).
test -f native/linux-x64/libXtst.so.6 || { echo "MISSING native/linux-x64/libXtst.so.6"; exit 1; }
cp native/linux-x64/libXtst.so.6 staging/linux/DarkToneDAW-Lite/lib/
cp native/linux-x64/LICENSE-libXtst.txt staging/linux/DarkToneDAW-Lite/lib/
cat > staging/linux/DarkToneDAW-Lite/DarkToneDAW-Lite <<'SH'
#!/bin/sh
DIR="$(cd "$(dirname "$0")" && pwd)"
LD_LIBRARY_PATH="$DIR/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export LD_LIBRARY_PATH
exec "$DIR/runtime/bin/java" -jar "$DIR/DarkToneDAW-Lite.jar" "$@"
SH
chmod +x staging/linux/DarkToneDAW-Lite/DarkToneDAW-Lite
cp icon.png staging/linux/DarkToneDAW-Lite/ 2>/dev/null || true
# Permissions (Dec 18 2026): a normal user must be able to read
# and run everything — the 3.21 .deb shipped root-locked files
# and Ubuntu users got Permission denied.
chmod -R a+rX staging/linux/DarkToneDAW-Lite
tar -czf dist/DarkToneDAW-Lite-$V-linux-x64.tar.gz -C staging/linux DarkToneDAW-Lite
# deb + rpm via fpm
mkdir -p staging/pkgroot/opt staging/pkgroot/usr/share/applications staging/pkgroot/usr/share/icons/hicolor/256x256/apps
cp -r staging/linux/DarkToneDAW-Lite staging/pkgroot/opt/
cp icon.png staging/pkgroot/usr/share/icons/hicolor/256x256/apps/darktonedaw-lite.png
cat > staging/pkgroot/usr/share/applications/darktonedaw-lite.desktop <<'DT'
[Desktop Entry]
Name=DarkToneDAW Lite
Comment=Free DAW for goth, industrial, hellektro, aggrotech, EBM and emo metal
Exec=/opt/DarkToneDAW-Lite/DarkToneDAW-Lite
Icon=darktonedaw-lite
Type=Application
Categories=AudioVideo;Audio;Music;
DT
chmod -R a+rX staging/pkgroot
export PATH=$HOME/workspace/editor-build/tool-debs/bin:$PATH
FPM=$(ls $HOME/.cache/electron-builder/fpm@2.1.4/*/fpm | head -1)
"$FPM" -s dir -t deb -n darktonedaw-lite -v $V --license MIT --maintainer "Bunny Xii <zoeflapjacks@gmail.com>" --description "Free DAW for goth, industrial, hellektro, aggrotech, EBM and emo metal. 109 instruments, 57 vocal presets, offline, no account, no ads." --depends libx11-6 --depends libxext6 --depends libxi6 --depends libxrender1 --depends 'libasound2t64 | libasound2' --depends fontconfig -C staging/pkgroot -p dist/DarkToneDAW-Lite-$V-amd64.deb opt usr
"$FPM" -s dir -t rpm -n darktonedaw-lite -v $V --license MIT --maintainer "Bunny Xii <zoeflapjacks@gmail.com>" --description "Free DAW for goth, industrial, hellektro, aggrotech, EBM and emo metal." --depends libX11 --depends libXext --depends libXi --depends libXrender --depends alsa-lib --depends fontconfig -C staging/pkgroot -p dist/DarkToneDAW-Lite-$V-x86_64.rpm opt usr
# AppImage: AppDir + mksquashfs + runtime
mkdir -p staging/AppDir/usr
cp -r staging/linux/DarkToneDAW-Lite staging/AppDir/usr/
cp staging/pkgroot/usr/share/applications/darktonedaw-lite.desktop staging/AppDir/
cp icon.png staging/AppDir/darktonedaw-lite.png
cat > staging/AppDir/AppRun <<'SH'
#!/bin/sh
DIR="$(cd "$(dirname "$0")" && pwd)"
exec "$DIR/usr/DarkToneDAW-Lite/DarkToneDAW-Lite" "$@"
SH
chmod +x staging/AppDir/AppRun
chmod -R a+rX staging/AppDir
MKSQ=$(find $HOME/.cache/electron-builder/appimage-12.0.1 -path '*linux-x64/mksquashfs' | head -1)
RUNTIME=$(find $HOME/.cache/electron-builder/appimage-12.0.1 -path '*runtime-x64*' -type f | head -1)
"$MKSQ" staging/AppDir staging/app.squashfs -root-owned -noappend -comp gzip >/dev/null
cat "$RUNTIME" staging/app.squashfs > dist/DarkToneDAW-Lite-$V-x86_64.AppImage
chmod +x dist/DarkToneDAW-Lite-$V-x86_64.AppImage
# Windows portable + NSIS installer with bundled JRE
mkdir -p staging/win/DarkToneDAW-Lite
python3 - <<'PY'
import zipfile, pathlib
import os
z=zipfile.ZipFile('/tmp/win-jre.zip' if os.path.exists('/tmp/win-jre.zip') else os.path.expanduser('~/workspace/toolchain/win-jre.zip'))
out=pathlib.Path('staging/win/DarkToneDAW-Lite/runtime')
for n in z.namelist():
    parts=n.split('/',1)
    if len(parts)<2 or not parts[1]: continue
    dest=out/parts[1]
    if n.endswith('/'): dest.mkdir(parents=True,exist_ok=True)
    else:
        dest.parent.mkdir(parents=True,exist_ok=True)
        dest.write_bytes(z.read(n))
PY
cp staging/app/DarkToneDAW-Lite.jar README.md LICENSE staging/win/DarkToneDAW-Lite/
cat > staging/win/DarkToneDAW-Lite/DarkToneDAW-Lite.bat <<'BAT'
@echo off
start "" "%~dp0runtime\bin\javaw.exe" -jar "%~dp0DarkToneDAW-Lite.jar"
BAT
python3 - <<'PY'
import zipfile,pathlib
src=pathlib.Path('staging/win/DarkToneDAW-Lite')
import os as _os
with zipfile.ZipFile('dist/DarkToneDAW-Lite-'+_os.environ.get('V','3.28')+'-windows-x64-portable.zip','w',zipfile.ZIP_DEFLATED) as z:
    for p in src.rglob('*'):
        if p.is_file(): z.write(p, 'DarkToneDAW-Lite/'+str(p.relative_to(src)))
PY
cat > staging/installer.nsi <<'NSI'
Name "DarkToneDAW Lite"
OutFile "../dist/DarkToneDAW-Lite-3.28-Setup.exe"
InstallDir "$PROGRAMFILES64\DarkToneDAW Lite"
RequestExecutionLevel admin
Page directory
Page instfiles
Section
  SetOutPath "$INSTDIR"
  File /r "win\DarkToneDAW-Lite\*.*"
  CreateShortcut "$DESKTOP\DarkToneDAW Lite.lnk" "$INSTDIR\runtime\bin\javaw.exe" '-jar "$INSTDIR\DarkToneDAW-Lite.jar"' "$INSTDIR\runtime\bin\javaw.exe"
  CreateDirectory "$SMPROGRAMS\DarkToneDAW Lite"
  CreateShortcut "$SMPROGRAMS\DarkToneDAW Lite\DarkToneDAW Lite.lnk" "$INSTDIR\runtime\bin\javaw.exe" '-jar "$INSTDIR\DarkToneDAW-Lite.jar"'
  WriteUninstaller "$INSTDIR\Uninstall.exe"
SectionEnd
Section "Uninstall"
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\DarkToneDAW Lite.lnk"
SectionEnd
NSI
MAKENSIS=$(ls $HOME/.cache/electron-builder/nsis-3.0.4.1/*/linux/makensis | head -1)
export NSISDIR=$(dirname "$(dirname "$MAKENSIS")")
"$MAKENSIS" staging/installer.nsi >/dev/null
ls -lh dist/
