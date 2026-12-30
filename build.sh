#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if (( $# )) && [[ "$1" != --test || $# -lt 2 ]]; then
  echo "Usage: ./build.sh [--test Suite ...]" >&2
  exit 2
fi
sdk="${RIDER_HOME:-$HOME/Applications/Rider.app/Contents}"
jdk="${JDK_HOME:-$sdk/jbr/Contents/Home}"
if [[ ! -x "$jdk/bin/javac" || ! -d "$sdk/lib" ]]; then
  echo "Set RIDER_HOME to Rider's Contents directory and JDK_HOME to a JDK 21+." >&2
  exit 1
fi
git="$sdk/plugins/vcs-git/lib/*"
mkdir -p build
work=$(mktemp -d "$PWD/build/check.XXXXXXXX")
mkdir -p "$work/BitbucketReviews/lib" "$work/classes" "$work/tests"
compile() {
  "$jdk/bin/javac" -encoding UTF-8 -proc:none --release 21 -cp "$sdk/lib/*:$git:$work/classes" "$@"
}
# Dependencies point left. Each package compiles against only the ones before it, so a reverse import fails here.
packages=(model ui discussion bitbucket drafts queue diff worktree .)
for package in "${packages[@]}"; do
  compile -d "$work/classes" src/reviews/"$package"/*.java
done
for dir in src/reviews/*/; do
  if [[ " ${packages[*]} " != *" $(basename "$dir") "* ]]; then
    echo "Add $dir to the package order in build.sh." >&2
    exit 1
  fi
done
mkdir -p "$work/classes/META-INF" "$work/classes/icons"
cp resources/META-INF/*.xml "$work/classes/META-INF/"
cp resources/icons/*.svg "$work/classes/icons/"
(cd "$work/classes" && zip -q -r "$work/BitbucketReviews/lib/bitbucket-reviews.jar" .)
find test/{rules,ui,loopback,support} -name '*.java' > "$work/tests.txt"
compile -d "$work/tests" "@$work/tests.txt"
mkdir -p "$work/home"
# Native Rider controls use the same Swing access and JNA dispatch library as the IDE.
"$jdk/bin/java" --add-opens=java.desktop/javax.swing=ALL-UNNAMED \
  --add-opens=java.desktop/javax.swing.plaf.basic=ALL-UNNAMED --enable-native-access=ALL-UNNAMED \
  "-Djna.boot.library.path=$sdk/lib/jna/aarch64:$sdk/lib/jna/amd64" -Djava.awt.headless=true -ea \
  "-Duser.home=$work/home" -cp "$work/tests:$work/BitbucketReviews/lib/*:$sdk/lib/*:$git" reviews.Checks "${@:2}"
if (( $# )); then exit 0; fi
(cd "$work" && zip -qr BitbucketReviews.zip BitbucketReviews)
mv "$work/BitbucketReviews.zip" build/
echo "Built $PWD/build/BitbucketReviews.zip"
