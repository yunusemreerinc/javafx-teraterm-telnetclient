param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$MavenRepository = (Join-Path $env:USERPROFILE '.m2\repository')
)
$ErrorActionPreference = 'Stop'
$projectRoot = [IO.Path]::GetFullPath((Split-Path $PSScriptRoot -Parent))

function Test-JavaFxJdk([string]$Path) {
    if (-not $Path) { return $false }
    foreach ($relative in @('bin\java.exe', 'bin\javac.exe', 'bin\jar.exe', 'jre\lib\ext\jfxrt.jar')) {
        if (-not (Test-Path -LiteralPath (Join-Path $Path $relative) -PathType Leaf)) { return $false }
    }
    return $true
}

if (-not $JavaHome) {
    $candidates = @()
    $javacCommand = Get-Command javac.exe -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($javacCommand) { $candidates += Split-Path (Split-Path $javacCommand.Source -Parent) -Parent }
    foreach ($programFiles in @($env:ProgramFiles, ${env:ProgramFiles(x86)})) {
        if (-not $programFiles) { continue }
        foreach ($vendor in @('Java', 'Zulu', 'BellSoft', 'Eclipse Adoptium')) {
            $vendorPath = Join-Path $programFiles $vendor
            if (Test-Path -LiteralPath $vendorPath -PathType Container) {
                $candidates += $vendorPath
                $candidates += (Get-ChildItem -LiteralPath $vendorPath -Directory | Sort-Object Name -Descending).FullName
            }
        }
    }
    $JavaHome = $candidates | Where-Object { Test-JavaFxJdk $_ } | Select-Object -First 1
}
if (-not $JavaHome) { throw 'No JavaFX-enabled JDK 8 found. Install one and pass its folder with -JavaHome, or set JAVA_HOME.' }
$JavaHome = [IO.Path]::GetFullPath($JavaHome.Trim().Trim('"'))
if (-not (Test-JavaFxJdk $JavaHome)) { throw "Not a JavaFX-enabled JDK 8: $JavaHome. The JDK must contain bin\javac.exe and jre\lib\ext\jfxrt.jar. Pass its folder with -JavaHome." }
$java = Join-Path $JavaHome 'bin\java.exe'
$javac = Join-Path $JavaHome 'bin\javac.exe'
$jar = Join-Path $JavaHome 'bin\jar.exe'
$runtime = Join-Path $JavaHome 'jre'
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
$archive = Join-Path $distRoot 'JavaFXTerminal-windows.zip'
$work = Join-Path $projectRoot ('target\windows-package-' + [Guid]::NewGuid().ToString('N'))
$classes = Join-Path $work 'classes'
$stagedBundle = Join-Path $work 'JavaFXTerminal'
$stagedArchive = Join-Path $work 'JavaFXTerminal-windows.zip'
$previous = Join-Path $work 'previous'

# All directory moves below are confined to generated output within this project.
foreach ($path in @($bundle, $archive, $work, $previous, $stagedBundle, $stagedArchive)) {
    $fullPath = [IO.Path]::GetFullPath($path)
    if (-not $fullPath.StartsWith($projectRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Build output must stay inside the project: $fullPath"
    }
}
New-Item -ItemType Directory -Force -Path $classes, (Join-Path $stagedBundle 'app\lib') | Out-Null
Write-Output "Building with JDK: $JavaHome"
foreach ($dependency in $dependencies) { Copy-Item -LiteralPath (Join-Path $MavenRepository $dependency) -Destination (Join-Path $stagedBundle 'app\lib') }
$classpath = (Get-ChildItem -LiteralPath (Join-Path $stagedBundle 'app\lib') -Filter '*.jar').FullName -join ';'
$sources = (Get-ChildItem -LiteralPath (Join-Path $projectRoot 'src\main\java') -Recurse -Filter '*.java').FullName
& $javac -encoding UTF-8 -source 1.8 -target 1.8 -cp $classpath -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }
Copy-Item -Path (Join-Path $projectRoot 'src\main\resources\*') -Destination $classes -Recurse -Force
& $jar cfe (Join-Path $stagedBundle 'app\terminal.jar') org.example.terminal.TerminalApp -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'JAR packaging failed.' }
Copy-Item -LiteralPath $runtime -Destination (Join-Path $stagedBundle 'runtime') -Recurse
Copy-Item -LiteralPath (Join-Path $projectRoot 'README.md') -Destination $stagedBundle
foreach ($notice in @('LICENSE', 'COPYRIGHT', 'THIRDPARTYLICENSEREADME.txt', 'THIRDPARTYLICENSEREADME-JAVAFX.txt')) {
    $noticePath = Join-Path $JavaHome $notice
    if (Test-Path -LiteralPath $noticePath) { Copy-Item -LiteralPath $noticePath -Destination (Join-Path $stagedBundle 'runtime') -Force }
}
& $compiler /nologo /target:winexe /reference:System.Windows.Forms.dll "/out:$(Join-Path $stagedBundle 'JavaFXTerminal.exe')" (Join-Path $PSScriptRoot 'WindowsLauncher.cs')
if ($LASTEXITCODE -ne 0) { throw 'Windows launcher compilation failed.' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
[IO.Compression.ZipFile]::CreateFromDirectory($stagedBundle, $stagedArchive)

# Publish only after compilation and ZIP creation succeed, keeping the last build.
New-Item -ItemType Directory -Force -Path $distRoot, $previous | Out-Null
$oldBundleMoved = $false; $oldArchiveMoved = $false; $newBundleMoved = $false
try {
    if (Test-Path -LiteralPath $bundle) {
        Move-Item -LiteralPath $bundle -Destination (Join-Path $previous 'JavaFXTerminal')
        $oldBundleMoved = $true
    }
    if (Test-Path -LiteralPath $archive) {
        Move-Item -LiteralPath $archive -Destination (Join-Path $previous 'JavaFXTerminal-windows.zip')
        $oldArchiveMoved = $true
    }
    Move-Item -LiteralPath $stagedBundle -Destination $bundle
    $newBundleMoved = $true
    Move-Item -LiteralPath $stagedArchive -Destination $archive
} catch {
    $publishError = $_
    if ($newBundleMoved) { Move-Item -LiteralPath $bundle -Destination $stagedBundle }
    if ($oldArchiveMoved) { Move-Item -LiteralPath (Join-Path $previous 'JavaFXTerminal-windows.zip') -Destination $archive }
    if ($oldBundleMoved) { Move-Item -LiteralPath (Join-Path $previous 'JavaFXTerminal') -Destination $bundle }
    throw "Could not replace the package. Close any running JavaFX Terminal and retry. Previous output is restored; build files remain in $work. $publishError"
}
if ($oldBundleMoved -or $oldArchiveMoved) { Write-Output "Previous package: $previous" }
Write-Output "Executable: $(Join-Path $bundle 'JavaFXTerminal.exe')"
Write-Output "Portable ZIP: $archive"
