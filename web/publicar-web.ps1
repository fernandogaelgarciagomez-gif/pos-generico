# Publica la web del dueño en Cloudflare Pages (proyecto "tienda-caro" -> https://tienda-caro.pages.dev).
# Compila contra producción (web/.env.produccion, no se sube a git) y sube la carpeta dist con wrangler 3.
# Requiere haber iniciado sesión una vez: npx wrangler@3 login
#
# Uso (desde C:\dev\pos-generico\web):
#   powershell -ExecutionPolicy Bypass -File .\publicar-web.ps1
#
# DECISION: se usa wrangler 3 desde una carpeta aparte: wrangler 4 intenta "configurar" el proyecto Vite (pide
# Vite 6) y mezcla Pages con Workers.
param([string]$Proyecto = 'tienda-caro')

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not (Test-Path .env.produccion)) {
    throw 'Falta web\.env.produccion (copiar .env.produccion.ejemplo y poner la URL y la llave de pos-produccion).'
}
npm run build:produccion
if ($LASTEXITCODE -ne 0) { throw 'No compiló la web.' }

$tmp = Join-Path ([IO.Path]::GetTempPath()) "publicar-web-$Proyecto"
if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
New-Item -ItemType Directory $tmp | Out-Null
Copy-Item dist (Join-Path $tmp 'dist') -Recurse
Push-Location $tmp
try {
    npx --yes wrangler@3 pages deploy dist --project-name $Proyecto --branch main --commit-dirty=true
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo publicar en Cloudflare Pages.' }
} finally {
    Pop-Location
}
Write-Host "Publicada en https://$Proyecto.pages.dev" -ForegroundColor Green
