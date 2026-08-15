param(
    [string]$IconsDir = (Join-Path (Split-Path $PSScriptRoot -Parent) 'agent\icons')
)
# Windows varsayilan ikonlarini (imageres.dll / shell32.dll) .ico + .png olarak cikarir.
# Panelin "Agent Uret" penceresi bunlari exe ikonu olarak sunar.
# Kullanim: powershell -ExecutionPolicy Bypass -File scripts\extract_default_icons.ps1

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class IconEx {
  [DllImport("shell32.dll", CharSet=CharSet.Unicode)]
  public static extern uint ExtractIconEx(string lpszFile, int nIconIndex, out IntPtr phiconLarge, out IntPtr phiconSmall, uint nIcons);
  [DllImport("user32.dll")]
  public static extern bool DestroyIcon(IntPtr hIcon);
}
"@

$icons = @(
  @{ dll = 'imageres.dll'; idx = 3   },
  @{ dll = 'imageres.dll'; idx = 15  },
  @{ dll = 'imageres.dll'; idx = 16  },
  @{ dll = 'imageres.dll'; idx = 28  },
  @{ dll = 'imageres.dll'; idx = 109 },
  @{ dll = 'imageres.dll'; idx = 122 },
  @{ dll = 'imageres.dll'; idx = 217 },
  @{ dll = 'imageres.dll'; idx = 230 },
  @{ dll = 'shell32.dll';  idx = 3   },
  @{ dll = 'shell32.dll';  idx = 4   },
  @{ dll = 'shell32.dll';  idx = 8   },
  @{ dll = 'shell32.dll';  idx = 15  },
  @{ dll = 'shell32.dll';  idx = 43  },
  @{ dll = 'shell32.dll';  idx = 44  },
  @{ dll = 'shell32.dll';  idx = 134 },
  @{ dll = 'shell32.dll';  idx = 238 }
)

New-Item -ItemType Directory -Force -Path $IconsDir | Out-Null
$made = 0
foreach ($ic in $icons) {
    $dllPath = Join-Path (Join-Path $env:WINDIR 'System32') $ic.dll
    if (-not (Test-Path $dllPath)) { Write-Host "atlandi (dll yok): $($ic.dll)"; continue }
    [IntPtr]$lg = [IntPtr]::Zero; [IntPtr]$sm = [IntPtr]::Zero
    $cnt = [IconEx]::ExtractIconEx($dllPath, $ic.idx, [ref]$lg, [ref]$sm, 1)
    if ($cnt -le 0 -or $lg -eq [IntPtr]::Zero) {
        Write-Host ("bos: {0} #{1}" -f $ic.dll, $ic.idx)
        continue
    }
    $base = "{0}_{1:D3}" -f ($ic.dll -replace '\.dll$',''), $ic.idx
    try {
        $icon = [System.Drawing.Icon]::FromHandle($lg)
        $icoPath = Join-Path $IconsDir ($base + '.ico')
        $fs = [System.IO.File]::Create($icoPath)
        $icon.Save($fs); $fs.Close()
        $bmp = $icon.ToBitmap()
        $pngPath = Join-Path $IconsDir ($base + '.png')
        $bmp.Save($pngPath, [System.Drawing.Imaging.ImageFormat]::Png)
        Write-Host ("{0}: ico={1}B png={2}x{3}" -f $base,
            (Get-Item $icoPath).Length, $bmp.Width, $bmp.Height)
        $bmp.Dispose(); $icon.Dispose()
        $made++
    } finally {
        [void][IconEx]::DestroyIcon($lg)
    }
}
Write-Host "Tamam: $made ikon -> $IconsDir"
