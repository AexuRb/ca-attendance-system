#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
npm run build -- --config preview/vite.config.js
target=../backend/target
(cd ../backend && mvn -q compile dependency:build-classpath -Dmdep.outputFile=target/report-preview.cp -DincludeScope=runtime)
libs=$(cat "$target/report-preview.cp")
classes="$target/report-preview-classes"
javac --release 21 -cp "$target/classes:$libs" -d "$classes" preview/*.java
java -cp "$classes:$target/classes:$libs" com.ca.attendance.export.PreviewReports "$libs" > "$target/report-preview.mf"
jar --create --file "$target/framework-preview.jar" --manifest "$target/report-preview.mf" \
  -C "$classes" . -C "$target/framework-assets" .
