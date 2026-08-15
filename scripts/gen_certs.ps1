# PFHAE wss (TLS) sertifikasi uretir -> server\certs\pfhae.p12 + pfhae.der
# Kullanim: powershell -ExecutionPolicy Bypass -File scripts\gen_certs.ps1
# Not: Sertifika degistirilirse shared\java\pfhae\WssTrust.java icindeki DER baytlari
# guncellenip agent+panel yeniden derlenmelidir.

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dir = Join-Path $root "server\certs"
New-Item -ItemType Directory -Path $dir -Force | Out-Null

$storePass = "pfhae2026"
$p12 = Join-Path $dir "pfhae.p12"
$der = Join-Path $dir "pfhae.der"

Write-Host "[gen_certs] keytool araniyor..."
$keytool = Get-Command keytool -ErrorAction SilentlyContinue
if (-not $keytool) {
    Write-Error "keytool bulunamadi (JDK gerekli)."
}

Write-Host "[gen_certs] kendinden imzali sertifika uretiliyor (CN=localhost)..."
& keytool -genkeypair -alias pfhae -keyalg RSA -keysize 2048 -validity 3650 `
    -dname "CN=localhost, OU=PFHAE, O=PFHAE, L=Local, ST=Test, C=TR" `
    -ext "SAN=dns:localhost,ip:127.0.0.1" `
    -keystore $p12 -storetype PKCS12 -storepass $storePass -keypass $storePass 2>&1 | Out-Host

& keytool -exportcert -alias pfhae -keystore $p12 -storepass $storePass -file $der 2>&1 | Out-Host

Write-Host "[gen_certs] tamam:"
Write-Host "  - $p12  (Node sunucu wss icin pfx kullanir)"
Write-Host "  - $der  (WssTrust.java icin DER)"
Write-Host ""
Write-Host "Sunucuyu wss ile baslatmak icin:"
Write-Host "  $env:PFHAE_TLS=1; cd server; npm start   (ya da sertifikalar varsa otomatik wss)"
