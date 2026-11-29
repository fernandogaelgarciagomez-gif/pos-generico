# Abre DOS cajas en esta PC para probar la sincronización (Fase 12): "centro" y "norte", cada una con su propia
# carpeta de datos (-Dpos.datos), contra pos-pruebas. NUNCA toca la carpeta real del POS.
#   centro: copia de la base de esta PC (solo la primera vez)
#   norte:  carpeta vacía (pide crear su administrador)
# Uso (desde la carpeta del proyecto, después de `mvn package -DskipTests`):
#   powershell -ExecutionPolicy Bypass -File nube\probar-dos-cajas.ps1
param([switch]$Reiniciar)

$ErrorActionPreference = 'Stop'
$raiz = Split-Path -Parent $PSScriptRoot
Set-Location $raiz

$jar = Get-ChildItem target\pos-generico-*.jar | Select-Object -First 1
if (-not $jar) { throw "Falta el jar: corre 'mvn package -DskipTests' primero." }
if (-not (Test-Path target\lib)) {
    mvn -q dependency:copy-dependencies "-DoutputDirectory=target/lib" "-DincludeScope=runtime"
}
$main = (Select-String -Path pom.xml -Pattern '<main.class>(.*)</main.class>').Matches[0].Groups[1].Value
$java = Join-Path $env:JAVA_HOME 'bin\javaw.exe'
if (-not (Test-Path $java)) { $java = 'javaw.exe' }

$base = Join-Path $env:LOCALAPPDATA 'FGSistemas\POS-pruebas-nube'
if ($Reiniciar -and (Test-Path $base)) { Remove-Item $base -Recurse -Force }
$centro = Join-Path $base 'centro'
$norte = Join-Path $base 'norte'
New-Item -ItemType Directory -Force $centro, $norte | Out-Null
$real = Join-Path $env:LOCALAPPDATA 'FGSistemas\POS\pos.db'
if (-not (Test-Path (Join-Path $centro 'pos.db')) -and (Test-Path $real)) {
    Copy-Item $real (Join-Path $centro 'pos.db')
}

foreach ($caja in @(@{ n = 'centro'; d = $centro }, @{ n = 'norte'; d = $norte })) {
    Start-Process -FilePath $java -WorkingDirectory $raiz -ArgumentList @(
        "-Dpos.datos=$($caja.d)", '-Dfile.encoding=UTF-8',
        '--module-path', 'target\lib', '--add-modules', 'javafx.controls,javafx.fxml',
        '-cp', "$($jar.FullName);target\lib\*", $main)
    Write-Host "Caja $($caja.n): $($caja.d)"
    Start-Sleep -Seconds 3
}
