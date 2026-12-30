#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${RIDER_HOME:-$HOME/Applications/Rider.app/Contents}"
jdk="${JDK_HOME:-$sdk/jbr/Contents/Home}"
work=$(mktemp -d "$PWD/build/rider.XXXXXXXX")
echo "Isolated Rider profile $work"
unzip -q build/BitbucketReviews.zip -d "$work/plugins"
mkdir -p "$work/probe" "$work/plugins/probe/lib" "$work/config"
"$jdk/bin/javac" --release 21 -proc:none -cp "$sdk/lib/*:$work/plugins/BitbucketReviews/lib/*" -d "$work/probe" test/smoke/Starter.java
cp -R test/smoke/META-INF "$work/probe/"
# Discover the packaged classes, including nested classes, without coupling the probe to their names.
unzip -Z1 "$work/plugins/BitbucketReviews/lib/bitbucket-reviews.jar" |
  sed -n 's|^\(reviews/.*\)\.class$|\1|p' | tr / . > "$work/probe/review-classes.txt"
test -s "$work/probe/review-classes.txt"
(cd "$work/probe" && zip -qr "$work/plugins/probe/lib/probe.jar" .)
python3 - "$sdk" "$work" <<'PY'
import glob, json, os, subprocess, sys
sdk, work = sys.argv[1:]
with open(sdk + "/Resources/product-info.json") as f:
    launch = json.load(f)["launch"][0]
args = [s.replace("$APP_PACKAGE", os.path.dirname(sdk)) for s in launch["additionalJvmArguments"]]
classpath = os.pathsep.join(sdk + "/lib/" + jar for jar in launch["bootClassPathJarNames"])
# Resolve the ZIP using only the jars on this build's actual Rider boot path, plus the Git plugin and its modules.
subprocess.run([sdk + "/jbr/Contents/Home/bin/java", "-Djava.awt.headless=true", "-cp",
                os.pathsep.join([classpath, work + "/plugins/BitbucketReviews/lib/*", work + "/probe",
                                 sdk + "/plugins/vcs-git/lib/*",
                                 *glob.glob(sdk + "/lib/intellij.platform.vcs*.jar")]),
                "smoke.Starter"], check=True)
cmd = [sdk + "/jbr/Contents/Home/bin/java", "@" + sdk + "/bin/rider.vmoptions", *args,
       "-Djava.awt.headless=true", "-Didea.home.path=" + sdk, "-Didea.config.path=" + work + "/config",
       "-Didea.system.path=" + work + "/system", "-Didea.log.path=" + work + "/log",
       "-Didea.plugins.path=" + work + "/plugins", "-cp", classpath, "com.intellij.idea.Main", "reviewsSmoke"]
result = subprocess.run(cmd, capture_output=True, timeout=90, text=True)
with open(work + "/startup.log", "w") as f:
    f.write(result.stdout + result.stderr)
if "No valid license found" in result.stdout:
    with open(work + "/log/idea.log") as log:
        if not any("Loaded custom plugins:" in line and "Bitbucket Reviews (" in line for line in log):
            sys.exit("Rider did not discover Bitbucket Reviews")
    print("Rider discovered Bitbucket Reviews. SKIPPED factory activation: isolated profile has no Rider license.")
    sys.exit(0)
if result.returncode or "RIDER_SMOKE_PASSED" not in result.stdout:
    print((result.stdout + result.stderr)[-2300:])
    sys.exit(1)
print("Rider loaded the packaged tool window factory and rendered Markdown.")
PY
