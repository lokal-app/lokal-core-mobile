#!/usr/bin/env bash
# Sets Core's version everywhere it's kept: coreSdkVersion, the React Native package's version and
# lokalCoreSdk.nativeVersion, and the test app's pin. Refreshes the lock file.
#
#   scripts/set-version.sh <version>
#
# The release scripts run it. Core and its React Native package share one version.
set -euo pipefail

PACKAGE='@lokal-dev/react-native-core'

repo_dir="$(cd "$(dirname "$0")/.." && pwd)"
rn_dir="$repo_dir/react-native"

version=${1:-}
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] || { echo "usage: scripts/set-version.sh <version>" >&2; exit 2; }

sed -i '' "s/^coreSdkVersion=.*/coreSdkVersion=$version/" "$repo_dir/kmp/gradle.properties"
node - "$rn_dir/lokal-core-expo-sdk/package.json" "$rn_dir/expo-consumer/package.json" "$version" "$PACKAGE" <<'EOF'
const fs = require('fs');
const [packageFile, appFile, version, name] = process.argv.slice(2);
const edit = (file, change) => {
  const json = JSON.parse(fs.readFileSync(file, 'utf8'));
  change(json);
  fs.writeFileSync(file, JSON.stringify(json, null, 2) + '\n');
};
edit(packageFile, (pkg) => { pkg.version = version; pkg.lokalCoreSdk.nativeVersion = version; });
edit(appFile, (app) => { app.dependencies[name] = version; });
EOF
(cd "$rn_dir" && npm install --no-audit --no-fund > /dev/null)
