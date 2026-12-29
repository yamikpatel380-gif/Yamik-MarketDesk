param(
    [string]$JavaHome,
    [string]$SdkRoot,
    [string]$CacheRoot,
    [switch]$RunTests
)

$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$drive = (Get-Item -LiteralPath $project).PSDrive
if (-not $CacheRoot) {
    $CacheRoot = Join-Path $drive.Root 'MarketDeskBuildCache'
    if ($drive.Name -eq 'C') {
        if (Test-Path -LiteralPath 'D:\') { $CacheRoot = 'D:\MarketDeskBuildCache' }
        else { $CacheRoot = Join-Path $project '.marketdesk-build' }
    }
}
$logs = Join-Path $project 'build-logs'
New-Item -ItemType Directory -Path $logs -Force | Out-Null
$stdout = Join-Path $logs 'gradle-output.log'
$stderr = Join-Path $logs 'gradle-errors.log'
Set-Content -LiteralPath $stderr -Value ''

function Find-Java17 {
    param([string[]]$Candidates)
    foreach ($candidate in $Candidates) {
        if (-not $candidate) { continue }
        $releaseFile = Join-Path $candidate 'release'
        $compiler = Join-Path $candidate 'bin\javac.exe'
        $linker = Join-Path $candidate 'bin\jlink.exe'
        if ((Test-Path -LiteralPath $releaseFile) -and (Test-Path -LiteralPath $compiler) -and (Test-Path -LiteralPath $linker)) {
            if ((Get-Content -Raw -LiteralPath $releaseFile) -match '(?m)^JAVA_VERSION="17(?:[.+][^"]*)?"') {
                return (Resolve-Path -LiteralPath $candidate).Path
            }
        }
    }
    throw 'A complete Java 17 JDK is required. Pass -JavaHome with the installed JDK path.'
}

try {
    if ($JavaHome) {
        $env:JAVA_HOME = Find-Java17 @($JavaHome)
    } else {
        $portableRoot = Join-Path $env:LOCALAPPDATA 'MarketDeskBuild\Java17'
        $portable = Get-ChildItem -LiteralPath $portableRoot -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName
        $installed = foreach ($root in @('C:\Program Files\Java', 'C:\Program Files\Eclipse Adoptium', 'C:\Program Files\Microsoft')) {
            Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName
        }
        $env:JAVA_HOME = Find-Java17 (@($env:JAVA_HOME, $portableRoot) + @($portable) + @($installed))
    }
    $env:PATH = (Join-Path $env:JAVA_HOME 'bin') + ';' + $env:PATH
    $localProperties = Join-Path $project 'local.properties'
    if ((-not $SdkRoot) -and (Test-Path -LiteralPath $localProperties)) {
        $sdkLine = Get-Content -LiteralPath $localProperties | Where-Object { $_ -match '^sdk\.dir\s*=' } | Select-Object -First 1
        if ($sdkLine) {
            $SdkRoot = (($sdkLine -split '=', 2)[1].Trim()) -replace '\\:', ':' -replace '\\\\', '\'
            if (-not (Test-Path -LiteralPath $SdkRoot)) { $SdkRoot = $null }
        }
    }
    if (-not $SdkRoot) {
        $SdkRoot = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) |
            Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
    }
    if (-not $SdkRoot -or -not (Test-Path -LiteralPath (Join-Path $SdkRoot 'platforms\android-35\android.jar'))) {
        throw 'Use SDK Manager to install Android SDK Platform 35 or specify an existing SDK with -SdkRoot.'
    }
    if (-not (Test-Path -LiteralPath (Join-Path $SdkRoot 'build-tools\35.0.0\aapt2.exe'))) {
        throw 'Use SDK Manager to install Android SDK Build-Tools 35.0.0.'
    }
    $env:ANDROID_HOME = (Resolve-Path -LiteralPath $SdkRoot).Path
    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
    New-Item -ItemType Directory -Path $CacheRoot -Force | Out-Null
    $CacheRoot = (Resolve-Path -LiteralPath $CacheRoot).Path
    $cacheDrive = (Get-Item -LiteralPath $CacheRoot).PSDrive
    if ($null -ne $cacheDrive.Free -and $cacheDrive.Free -lt 2GB) {
        Write-Warning "Less than 2 GB is available on $($cacheDrive.Name):. An uncached build may need more space."
    }
    $env:GRADLE_USER_HOME = Join-Path $CacheRoot 'gradle'
    $env:ANDROID_USER_HOME = Join-Path $CacheRoot 'android'
    $env:TEMP = Join-Path $CacheRoot 'tmp'
    $env:TMP = $env:TEMP
    New-Item -ItemType Directory -Force -Path $env:GRADLE_USER_HOME, $env:ANDROID_USER_HOME, $env:TEMP | Out-Null

    $tasks = ' :app:assembleDebug'
    if ($RunTests) { $tasks += ' :app:testDebugUnitTest' }
    $arguments = '/d /s /c ""' + (Join-Path $project 'gradlew.bat') + '" --no-daemon --console=plain --stacktrace' + $tasks + '"'
    $process = @{
        FilePath = $env:ComSpec; ArgumentList = $arguments; WorkingDirectory = $project
        NoNewWindow = $true; Wait = $true; PassThru = $true
        RedirectStandardOutput = $stdout; RedirectStandardError = $stderr
    }
    Write-Host "Building Yamik MarketDesk with $env:JAVA_HOME. Logs are in $logs"
    $build = Start-Process @process
    Get-Content -LiteralPath $stdout
    if ($build.ExitCode -ne 0) {
        Get-Content -LiteralPath $stderr
        throw "Gradle failed with exit code $($build.ExitCode). See $stdout and $stderr."
    }
    $apk = Join-Path $project 'app\build\outputs\apk\debug\app-debug.apk'
    if (-not (Test-Path -LiteralPath $apk)) { throw "Gradle did not create the expected APK at $apk" }
    $destination = Join-Path $project 'Yamik-MarketDesk.apk'
    Copy-Item -LiteralPath $apk -Destination $destination -Force
    Write-Host "APK created at $destination"
} catch {
    Add-Content -LiteralPath $stderr -Value $_.Exception.Message
    Write-Host $_.Exception.Message -ForegroundColor Red
    exit 1
}
