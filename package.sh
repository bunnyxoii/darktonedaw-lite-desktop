#!/bin/bash
set -e
umask 022
export JAVA_HOME=${JAVA_HOME:-$HOME/workspace/toolchain/jdk-17.0.20.1+1}
cd "$(dirname "$0")"
V=3.39x
export V
rm -rf dist staging && mkdir -p dist staging/app
# fat jar
cd build/classes && $JAVA_HOME/bin/jar cfe ../../staging/app/StaticBlackDAW.jar com.bunny.darktonedawlite.desktop.Main . >/dev/null && cd ../..
rm -rf staging/stdlibx && mkdir staging/stdlibx && cd staging/stdlibx && $JAVA_HOME/bin/jar xf $HOME/workspace/darktonedaw-lite-desktop/build/kotlin-stdlib.jar && rm -rf META-INF && $JAVA_HOME/bin/jar uf $HOME/workspace/darktonedaw-lite-desktop/staging/app/StaticBlackDAW.jar . && cd $HOME/workspace/darktonedaw-lite-desktop
cp README.md LICENSE staging/app/ 2>/dev/null || true
# linux runtime via jlink
$JAVA_HOME/bin/jlink --add-modules java.base,java.desktop,java.logging --strip-debug --no-header-files --no-man-pages --compress=2 --output staging/linux-runtime
mkdir -p staging/linux/StaticBlackDAW/lib
cp -r staging/linux-runtime staging/linux/StaticBlackDAW/runtime
cp staging/app/StaticBlackDAW.jar README.md LICENSE staging/linux/StaticBlackDAW/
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
cp native/linux-x64/libXtst.so.6 staging/linux/StaticBlackDAW/lib/
cp native/linux-x64/LICENSE-libXtst.txt staging/linux/StaticBlackDAW/lib/
cat > staging/linux/StaticBlackDAW/StaticBlackDAW <<'SH'
#!/bin/sh
DIR="$(cd "$(dirname "$0")" && pwd)"
LD_LIBRARY_PATH="$DIR/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export LD_LIBRARY_PATH
exec "$DIR/runtime/bin/java" -jar "$DIR/StaticBlackDAW.jar" "$@"
SH
chmod +x staging/linux/StaticBlackDAW/StaticBlackDAW
cp icon.png staging/linux/StaticBlackDAW/ 2>/dev/null || true
# Permissions (Dec 18 2026): a normal user must be able to read
# and run everything — the 3.21 .deb shipped root-locked files
# and Ubuntu users got Permission denied.
chmod -R a+rX staging/linux/StaticBlackDAW
tar -czf dist/StaticBlackDAW-$V-linux-x64.tar.gz -C staging/linux StaticBlackDAW
# deb + rpm via fpm
mkdir -p staging/pkgroot/opt staging/pkgroot/usr/share/applications staging/pkgroot/usr/share/icons/hicolor/256x256/apps
cp -r staging/linux/StaticBlackDAW staging/pkgroot/opt/
cp icon.png staging/pkgroot/usr/share/icons/hicolor/256x256/apps/staticblack-daw.png
cat > staging/pkgroot/usr/share/applications/staticblack-daw.desktop <<'DT'
[Desktop Entry]
Name=StaticBlack DAW
Comment=Free DAW for goth, industrial, hellektro, aggrotech, EBM and emo metal
Exec=/opt/StaticBlackDAW/StaticBlackDAW
Icon=staticblack-daw
Type=Application
Categories=AudioVideo;Audio;Music;
DT
chmod -R a+rX staging/pkgroot
export PATH=$HOME/workspace/editor-build/tool-debs/bin:$PATH
FPM=$(ls $HOME/.cache/electron-builder/fpm@2.1.4/*/fpm | head -1)
"$FPM" -s dir -t deb -n staticblack-daw -v $V --license MIT --maintainer "Bunny Xii <zoeflapjacks@gmail.com>" --description "Free DAW for goth, industrial, hellektro, aggrotech, EBM and emo metal. 109 instruments, 260 synth sounds, DJ Decks, 57 vocal presets, offline, no account, no ads. StaticBlackDAW is free on Android (synth and decks) and PC/Linux; DarkFamiliar is the sold assistant edition." --depends libx11-6 --depends libxext6 --depends libxi6 --depends libxrender1 --depends 'libasound2t64 | libasound2' --depends fontconfig -C staging/pkgroot -p dist/StaticBlackDAW-$V-amd64.deb opt usr
"$FPM" -s dir -t rpm -n staticblack-daw -v $V --license MIT --maintainer "Bunny Xii <zoeflapjacks@gmail.com>" --description "Free DAW for goth, industrial, hellektro, aggrotech, EBM and emo metal. StaticBlackDAW is free on Android (synth and decks) and PC/Linux; DarkFamiliar is the sold assistant edition." --depends libX11 --depends libXext --depends libXi --depends libXrender --depends alsa-lib --depends fontconfig -C staging/pkgroot -p dist/StaticBlackDAW-$V-x86_64.rpm opt usr
# AppImage: AppDir + mksquashfs + runtime
mkdir -p staging/AppDir/usr
cp -r staging/linux/StaticBlackDAW staging/AppDir/usr/
cp staging/pkgroot/usr/share/applications/staticblack-daw.desktop staging/AppDir/
cp icon.png staging/AppDir/staticblack-daw.png
cat > staging/AppDir/AppRun <<'SH'
#!/bin/sh
DIR="$(cd "$(dirname "$0")" && pwd)"
exec "$DIR/usr/StaticBlackDAW/StaticBlackDAW" "$@"
SH
chmod +x staging/AppDir/AppRun
chmod -R a+rX staging/AppDir
MKSQ=$(find $HOME/.cache/electron-builder/appimage-12.0.1 -path '*linux-x64/mksquashfs' | head -1)
RUNTIME=$(find $HOME/.cache/electron-builder/appimage-12.0.1 -path '*runtime-x64*' -type f | head -1)
"$MKSQ" staging/AppDir staging/app.squashfs -root-owned -noappend -comp gzip >/dev/null
cat "$RUNTIME" staging/app.squashfs > dist/StaticBlackDAW-$V-x86_64.AppImage
chmod +x dist/StaticBlackDAW-$V-x86_64.AppImage
# Windows portable + NSIS installer with bundled JRE
mkdir -p staging/win/StaticBlackDAW
python3 - <<'PY'
import zipfile, pathlib
import os
z=zipfile.ZipFile('/tmp/win-jre.zip' if os.path.exists('/tmp/win-jre.zip') else os.path.expanduser('~/workspace/toolchain/win-jre.zip'))
out=pathlib.Path('staging/win/StaticBlackDAW/runtime')
for n in z.namelist():
    parts=n.split('/',1)
    if len(parts)<2 or not parts[1]: continue
    dest=out/parts[1]
    if n.endswith('/'): dest.mkdir(parents=True,exist_ok=True)
    else:
        dest.parent.mkdir(parents=True,exist_ok=True)
        dest.write_bytes(z.read(n))
PY
cp staging/app/StaticBlackDAW.jar README.md LICENSE staging/win/StaticBlackDAW/
cat > staging/win/StaticBlackDAW/StaticBlackDAW.bat <<'BAT'
@echo off
start "" "%~dp0runtime\bin\javaw.exe" -jar "%~dp0StaticBlackDAW.jar"
BAT
python3 - <<'PY'
import zipfile,pathlib
src=pathlib.Path('staging/win/StaticBlackDAW')
import os as _os
with zipfile.ZipFile('dist/StaticBlackDAW-'+_os.environ.get('V','3.28')+'-windows-x64-portable.zip','w',zipfile.ZIP_DEFLATED) as z:
    for p in src.rglob('*'):
        if p.is_file(): z.write(p, 'StaticBlackDAW/'+str(p.relative_to(src)))
PY
cat > staging/installer.nsi <<'NSI'
Name "StaticBlack DAW"
OutFile "../dist/StaticBlackDAW-3.39x-Setup.exe"
InstallDir "$PROGRAMFILES64\StaticBlack DAW"
RequestExecutionLevel admin
Page directory
Page instfiles
Section
  SetOutPath "$INSTDIR"
  File /r "win\StaticBlackDAW\*.*"
  CreateShortcut "$DESKTOP\StaticBlack DAW.lnk" "$INSTDIR\runtime\bin\javaw.exe" '-jar "$INSTDIR\StaticBlackDAW.jar"' "$INSTDIR\runtime\bin\javaw.exe"
  CreateDirectory "$SMPROGRAMS\StaticBlack DAW"
  CreateShortcut "$SMPROGRAMS\StaticBlack DAW\StaticBlack DAW.lnk" "$INSTDIR\runtime\bin\javaw.exe" '-jar "$INSTDIR\StaticBlackDAW.jar"'
  WriteUninstaller "$INSTDIR\Uninstall.exe"
SectionEnd
Section "Uninstall"
  RMDir /r "$INSTDIR"
  Delete "$DESKTOP\StaticBlack DAW.lnk"
SectionEnd
NSI
MAKENSIS=$(ls $HOME/.cache/electron-builder/nsis-3.0.4.1/*/linux/makensis | head -1)
export NSISDIR=$(dirname "$(dirname "$MAKENSIS")")
"$MAKENSIS" staging/installer.nsi >/dev/null
ls -lh dist/
