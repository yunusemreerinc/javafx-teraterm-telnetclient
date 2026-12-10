param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$MavenRepository = (Join-Path $env:USERPROFILE '.m2\repository')
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
if (-not $JavaHome) { throw 'Set JAVA_HOME or pass -JavaHome with a JavaFX-enabled JDK 8.' }
$java = Join-Path $JavaHome 'bin\java.exe'
$javac = Join-Path $JavaHome 'bin\javac.exe'
$jar = Join-Path $JavaHome 'bin\jar.exe'
$runtime = Join-Path $JavaHome 'jre'
if (-not (Test-Path (Join-Path $runtime 'lib\ext\jfxrt.jar'))) { throw 'Packaging requires a JDK 8 containing JavaFX 8 (jre\lib\ext\jfxrt.jar).' }
foreach ($tool in @($java, $javac, $jar)) { if (-not (Test-Path -LiteralPath $tool)) { throw "Missing JDK tool: $tool" } }
$compiler = Join-Path $env:WINDIR 'Microsoft.NET\Framework\v4.0.30319\csc.exe'
if (-not (Test-Path -LiteralPath $compiler)) { throw 'The Windows .NET Framework C# compiler is required.' }

# Runtime dependency versions match pom.xml and Commons Net's transitive dependency.
# Run mvn compile once if these artifacts are not already in the Maven cache.
$dependencies = @(
    'commons-net\commons-net\3.13.0\commons-net-3.13.0.jar',
    'com\github\mwiede\jsch\2.28.0\jsch-2.28.0.jar',
    'commons-io\commons-io\2.21.0\commons-io-2.21.0.jar',
    'net\java\dev\jna\jna\5.16.0\jna-5.16.0.jar'
)
foreach ($dependency in $dependencies) {
    if (-not (Test-Path -LiteralPath (Join-Path $MavenRepository $dependency))) { throw "Missing dependency $dependency. Run mvn compile to download dependencies first." }
}
$distRoot = Join-Path $projectRoot 'dist'
$bundle = Join-Path $distRoot 'JavaFXTerminal'
$classes = Join-Path $projectRoot ('target\windows-package-classes-' + [Guid]::NewGuid().ToString('N'))
# Use fresh output names and refuse existing output, avoiding accidental removal.
if (Test-Path -LiteralPath $bundle) { throw "Output already exists: $bundle. Rename or remove the previous bundle before rebuilding." }
$archive = Join-Path $distRoot 'JavaFXTerminal-windows.zip'
if (Test-Path -LiteralPath $archive) { throw "Archive already exists: $archive. Rename or remove it before rebuilding." }
New-Item -ItemType Directory -Force $classes, (Join-Path $bundle 'app\lib') | Out-Null
foreach ($dependency in $dependencies) { Copy-Item -LiteralPath (Join-Path $MavenRepository $dependency) -Destination (Join-Path $bundle 'app\lib') }
$classpath = (Get-ChildItem (Join-Path $bundle 'app\lib') -Filter '*.jar').FullName -join ';'
$sources = (Get-ChildItem (Join-Path $projectRoot 'src\main\java') -Recurse -Filter '*.java').FullName
& $javac -encoding UTF-8 -source 1.8 -target 1.8 -cp $classpath -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }
Copy-Item -Path (Join-Path $projectRoot 'src\main\resources\*') -Destination $classes -Recurse -Force
& $jar cfe (Join-Path $bundle 'app\terminal.jar') org.example.terminal.TerminalApp -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'JAR packaging failed.' }
Copy-Item -LiteralPath $runtime -Destination (Join-Path $bundle 'runtime') -Recurse
Copy-Item -LiteralPath (Join-Path $projectRoot 'README.md') -Destination $bundle
foreach ($notice in @('LICENSE', 'COPYRIGHT', 'THIRDPARTYLICENSEREADME.txt', 'THIRDPARTYLICENSEREADME-JAVAFX.txt')) {
    $noticePath = Join-Path $JavaHome $notice
    if (Test-Path -LiteralPath $noticePath) { Copy-Item -LiteralPath $noticePath -Destination (Join-Path $bundle 'runtime') -Force }
}
& $compiler /nologo /target:winexe /reference:System.Windows.Forms.dll "/out:$(Join-Path $bundle 'JavaFXTerminal.exe')" (Join-Path $PSScriptRoot 'WindowsLauncher.cs')
if ($LASTEXITCODE -ne 0) { throw 'Windows launcher compilation failed.' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
[IO.Compression.ZipFile]::CreateFromDirectory($bundle, $archive)
Write-Output "Executable: $(Join-Path $bundle 'JavaFXTerminal.exe')"
Write-Output "Portable ZIP: $archive"
