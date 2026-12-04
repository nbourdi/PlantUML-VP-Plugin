# Build from source

This branch contains the sequence-diagram fix from PR #6:

- `activate` / `deactivate` become real Visual Paradigm activation bars.
- Nested activations are supported.
- `alt` / `else` and nested combined fragments are imported instead of dropped.
- Lifelines keep the order declared in PlantUML.

The released `v1.0.0` zip does **not** contain this fix. Build this branch before installing.

## Requirements

- JDK 8 or newer. JDK 17 with `--release 8` is recommended.
- Visual Paradigm installation. The build needs the jars in `<VP install>/lib`.
- `lib/plantuml.jar` from this repository (already committed).
- `zip` on Linux/macOS, or PowerShell `Compress-Archive` on Windows.

Common Visual Paradigm library folders:

- Windows: `C:\Program Files\Visual Paradigm 18.1\lib`
- Windows: `C:\Program Files (x86)\Visual Paradigm\...\lib`
- Linux/macOS: `/opt/VisualParadigm/lib`

Check your actual install path. The folder must contain the Visual Paradigm API jars used by the plugin sources.

## Build layout

A Visual Paradigm plugin zip must contain `plugin.xml` at the root:

```text
plugin-plantuml-vp-<version>/
  plugin.xml
  icons/
  lib/
    plantuml.jar
  classes/
    plugins/plantUML/...
```

## Build on Windows (PowerShell)

Run from the repository root:

```powershell
$ErrorActionPreference = "Stop"
$VP_LIB = "C:\Program Files\Visual Paradigm 18.1\lib"
$CP = "$VP_LIB\*;$PWD\lib\plantuml.jar"
$BUILD = "$PWD\build"
$CLASSES = "$BUILD\classes"
$STAGE = "$BUILD\plugin-plantuml-vp-sequence-fix"

Remove-Item -Recurse -Force $BUILD -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $CLASSES | Out-Null

$sources = Get-ChildItem src -Recurse -Filter *.java | ForEach-Object { $_.FullName }
javac --release 8 -encoding UTF-8 -cp $CP -d $CLASSES $sources

New-Item -ItemType Directory -Force "$STAGE\classes" | Out-Null
Copy-Item plugin.xml $STAGE
Copy-Item icons $STAGE -Recurse
Copy-Item lib $STAGE -Recurse
Copy-Item "$CLASSES\*" "$STAGE\classes" -Recurse

Compress-Archive -Path "$STAGE\*" -DestinationPath "$BUILD\plugin-plantuml-vp-sequence-fix.zip" -Force
Write-Host "Built: $BUILD\plugin-plantuml-vp-sequence-fix.zip"
```

If your JDK does not support `--release 8`, use JDK 8 and replace it with:

```powershell
javac -source 8 -target 8 -encoding UTF-8 -cp $CP -d $CLASSES $sources
```

## Build on Linux/macOS

Run from the repository root:

```bash
set -euo pipefail

VP_LIB="${VP_LIB:-/opt/VisualParadigm/lib}"
CP="$VP_LIB/*:$PWD/lib/plantuml.jar"
BUILD="$PWD/build"
CLASSES="$BUILD/classes"
STAGE="$BUILD/plugin-plantuml-vp-sequence-fix"

rm -rf "$BUILD"
mkdir -p "$CLASSES"

find src -name '*.java' -print0 \
  | xargs -0 javac --release 8 -encoding UTF-8 -cp "$CP" -d "$CLASSES"

mkdir -p "$STAGE/classes"
cp plugin.xml "$STAGE/"
cp -R icons "$STAGE/"
cp -R lib "$STAGE/"
cp -R "$CLASSES/." "$STAGE/classes/"

(cd "$STAGE" && zip -r "$BUILD/plugin-plantuml-vp-sequence-fix.zip" .)
echo "Built: $BUILD/plugin-plantuml-vp-sequence-fix.zip"
```

Override the library path when needed:

```bash
VP_LIB="/Applications/Visual Paradigm.app/Contents/Resources/app/lib" ./scripts/build.sh
```

If `--release 8` is unavailable:

```bash
javac -source 8 -target 8 -encoding UTF-8 -cp "$CP" -d "$CLASSES" $(find src -name '*.java')
```

## Install

1. In Visual Paradigm, open **Help → Install Plugin**.
2. Choose **Install from a zip of plugin**.
3. Select `build/plugin-plantuml-vp-sequence-fix.zip`.
4. Restart Visual Paradigm.

If an older version of the plugin is already installed, uninstall it first or replace its plugin folder, then restart.

## Verify the fix

Create a small PlantUML sequence diagram:

```plantuml
@startuml
actor User
boundary "LoginPage" as PAGE
control "AuthController" as CTRL
control "AuthService" as SVC
database "UserRepository" as REPO
entity "User" as ENT

User ->> PAGE: Login
activate PAGE
PAGE ->> CTRL: POST /login
activate CTRL
CTRL ->> SVC: authenticate()
activate SVC
SVC ->> REPO: findUserByEmail
activate REPO
REPO ->> ENT: SELECT User
activate ENT
ENT -->> REPO: User
deactivate ENT
REPO -->> SVC: User
deactivate REPO
SVC -->> CTRL: 200
deactivate SVC
CTRL -->> PAGE: 200
deactivate CTRL
PAGE -->> User: Dashboard
deactivate PAGE

alt success
  User ->> PAGE: Open dashboard
else failure
  User ->> PAGE: See error
end
@enduml
```

Import it into Visual Paradigm. Expected result:

- Activation bars appear on `Page`, `Controller`, `Service` and `Repository`.
- The `alt / else` box is imported.
- Lifelines keep PlantUML declaration order.

Visual Paradigm's open API only lets lifelines own activations. Activations on `actor` are still drawn by Visual Paradigm itself.

## Run the importer regression test

PR #6 adds `tests/SequenceDiagramImporterTest.java` and a fixture. It checks message order, autonumbering, nested fragments and activations without opening Visual Paradigm.

Compile the plugin sources and the test against `lib/plantuml.jar` plus `<VP install>/lib/*`, then run:

```bash
java -cp "$BUILD/classes:$BUILD/test-classes:$VP_LIB/*:$PWD/lib/plantuml.jar" SequenceDiagramImporterTest
```

On Windows/PowerShell, replace `:` with `;` in the classpath.

Expected output:

```text
SequenceDiagramImporter regression tests passed
```

## Known limits

- Activations on `actor` are left to Visual Paradigm.
- `group` imports as a named `seq` fragment because Visual Paradigm has no `group`.
- `par2` imports as `par`.
- Fragment operand separator lines may become fully visible only after saving and reopening the project.
