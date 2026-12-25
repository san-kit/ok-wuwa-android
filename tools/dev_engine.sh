#!/bin/zsh
# Build the dev engine container, push it and (re)start the root engine on the phone.
# Usage: tools/dev_engine.sh [--no-build]    (engine listens on device port 47392, forwarded to the computer's 47392)
# Needs a rooted phone on adb. ADB and JAVA_HOME can be set in the environment.
# The dev engine is separate from the app's engine (own port, token and data dir); stop it with
#   adb shell "su -c 'pkill -f okww_engine_dev'"  and remove /data/local/tmp/okww_dev when done.
set -e
ROOT=${0:A:h:h}
ADB=${ADB:-adb}
PORT=47392
TOKEN=${OKWW_TOKEN:-devtoken}
DEV=/data/local/tmp/okww_dev
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}
cd $ROOT
if [[ "$1" != "--no-build" ]]; then
  ./gradlew :enginedev:assembleDebug --console=plain -q
fi
APK=$ROOT/enginedev/build/outputs/apk/debug/enginedev-debug.apk
TMP=$(mktemp -d)
trap 'rm -rf $TMP' EXIT
(cd $TMP && unzip -q -o $APK 'lib/arm64-v8a/*')
$ADB shell "su -c 'pkill -f okww_engine_dev; mkdir -p $DEV/lib; chmod 777 $DEV $DEV/lib'" || true
$ADB push -q $APK $DEV/engine.apk
$ADB push -q $TMP/lib/arm64-v8a/. $DEV/lib/
$ADB shell "su -c 'cd $DEV && (OPENCV_THREAD_POOL_ACTIVE_WAIT_WORKER=0 OPENCV_THREAD_POOL_ACTIVE_WAIT_MAIN=0 CLASSPATH=$DEV/engine.apk setsid app_process -Dokww.dev=true -Djava.library.path=$DEV/lib /system/bin --nice-name=okww_engine_dev com.okww.server.ServerMain --token $TOKEN --port $PORT --data $DEV/data --apk $DEV/engine.apk --libdir $DEV/lib > $DEV/engine.out 2>&1 < /dev/null &)'"
$ADB forward tcp:$PORT tcp:$PORT >/dev/null
sleep 2
$ADB shell "su -c 'tail -n 20 $DEV/engine.out'"
