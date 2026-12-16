// AXML (Android 编译后的二进制 XML) → 标准 vector drawable XML 转换器
// 用法：pwsh -File convert-axml.ps1
//
// 素材库提供的是 AAPT2 编译后的 AXML（魔数 0x00080003），
// Android Studio / vector 工具读不了，必须先还原成纯文本 XML。

param(
    [string]$SourceDir = "D:\Android\素材\Omni素材",
    [string]$OutputDir = "D:\Android\Code\Omni\core\src\main\res\drawable"
)

$ErrorActionPreference = "Stop"

# ---------------------------------------------------------------- AXML 解析

function Read-Axml {
    param([string]$Path)

    $bytes = [System.IO.File]::ReadAllBytes($Path)

    # 校验 AXML 魔数
    if ($bytes.Length -lt 8 -or $bytes[0] -ne 0x03 -or $bytes[1] -ne 0x00 -or
        $bytes[2] -ne 0x08 -or $bytes[3] -ne 0x00) {
        throw "不是 AXML 文件：$Path"
    }

    # ---- 字符串池（固定从偏移 8 开始）----
    $spType = [BitConverter]::ToUInt16($bytes, 8)
    if ($spType -ne 0x0001) { throw "字符串池缺失：$Path" }
    $spHeaderSize = [BitConverter]::ToUInt16($bytes, 10)
    $stringCount = [BitConverter]::ToUInt32($bytes, 16)
    $spFlags = [BitConverter]::ToUInt32($bytes, 24)
    $stringsStart = [BitConverter]::ToUInt32($bytes, 28)
    $isUtf8 = [bool]($spFlags -band 0x100)

    $strings = New-Object System.Collections.Generic.List[string]
    for ($i = 0; $i -lt $stringCount; $i++) {
        $off = [BitConverter]::ToUInt32($bytes, 8 + $spHeaderSize + $i * 4)
        $pos = 8 + $stringsStart + $off
        if ($isUtf8) {
            # UTF-8 池：utf16 长度（1~2 字节）+ utf8 长度（1~2 字节）+ 数据
            $len1 = $bytes[$pos]; $pos++
            if ($len1 -band 0x80) { $len1 = (($len1 -band 0x7F) -shl 8) -bor $bytes[$pos]; $pos++ }
            $len2 = $bytes[$pos]; $pos++
            if ($len2 -band 0x80) { $len2 = (($len2 -band 0x7F) -shl 8) -bor $bytes[$pos]; $pos++ }
            $strings.Add([System.Text.Encoding]::UTF8.GetString($bytes, $pos, $len2))
        } else {
            $len = [BitConverter]::ToUInt16($bytes, $pos); $pos += 2
            $strings.Add([System.Text.Encoding]::Unicode.GetString($bytes, $pos, $len * 2))
        }
    }

    # ---- 属性名映射（AAPT 的内置属性 id → 名称）----
    # AXML 里属性的 name 指向字符串池，但有的是空串（用资源 id 引用），
    # 这些 id 是固定的，直接查表。
    $attrIds = @{
        0x01010124 = "textColor"; 0x01010125 = "textSizeHint"; 0x01010000 = "theme"
        0x01010098 = "textColorPrimary"; 0x0101011f = "width"; 0x01010120 = "height"
        0x010100af = "gravity"; 0x010100d0 = "id"; 0x010100d4 = "background"
        0x010100dd = "fillColor"; 0x01010199 = "src"; 0x0101021b = "alpha"
        # vector / path 相关
        0x01010403 = "viewportWidth"; 0x01010404 = "viewportHeight"
        0x01010405 = "pathData"; 0x01010406 = "fillAlpha"
        0x01010407 = "strokeAlpha"; 0x01010408 = "strokeWidth"
        0x01010409 = "strokeColor"; 0x0101040a = "trimPathStart"
        0x0101040b = "trimPathEnd"; 0x0101040c = "trimPathOffset"
        0x0101040d = "strokeLineCap"; 0x0101040e = "strokeLineJoin"
        0x0101040f = "strokeMiterLimit"; 0x01010410 = "fillType"
    }

    # ---- 读 XML 节点 ----
    $pos = 8 + [BitConverter]::ToUInt32($bytes, 12)  # 跳过字符串池
    $xml = New-Object System.Text.StringBuilder

    while ($pos -lt $bytes.Length - 4) {
        $chunkType = [BitConverter]::ToUInt16($bytes, $pos)
        $chunkHeaderSize = [BitConverter]::ToUInt16($bytes, $pos + 2)
        $chunkSize = [BitConverter]::ToUInt32($bytes, $pos + 4)
        if ($chunkSize -le 0) { break }

        switch ($chunkType) {
            0x0180 {  # ResourceMap
                # 跳过
            }
            0x0102 {  # START_ELEMENT
                $lineNumber = [BitConverter]::ToUInt32($bytes, $pos + 8)
                $nameIdx = [BitConverter]::ToUInt32($bytes, $pos + 20)
                $attrStart = [BitConverter]::ToUInt16($bytes, $pos + 24)
                $attrSize = [BitConverter]::ToUInt16($bytes, $pos + 26)
                $attrCount = [BitConverter]::ToUInt16($bytes, $pos + 28)
                $tagName = $strings[$nameIdx]

                $attrSb = New-Object System.Text.StringBuilder
                $attrBase = $pos + $chunkHeaderSize + $attrStart
                for ($a = 0; $a -lt $attrCount; $a++) {
                    $ap = $attrBase + $a * $attrSize
                    $nsIdx = [BitConverter]::ToUInt32($bytes, $ap)
                    $anIdx = [BitConverter]::ToUInt32($bytes, $ap + 4)
                    $aRawVal = [BitConverter]::ToUInt32($bytes, $ap + 8)
                    $aType = $bytes[$ap + 15]
                    $aData = [BitConverter]::ToUInt32($bytes, $ap + 16)

                    # 属性名：优先字符串池，空则查 id 表
                    $aname = if ($anIdx -lt $strings.Count) { $strings[$anIdx] } else { "" }
                    if ([string]::IsNullOrEmpty($aname) -and $attrIds.ContainsKey($aData)) {
                        $aname = $attrIds[$aData]
                    }
                    if ([string]::IsNullOrEmpty($aname)) { continue }

                    # 值是字符串引用还是原始值
                    $value = $null
                    if ($aRawVal -ne 0xFFFFFFFF -and $aRawVal -lt $strings.Count) {
                        $value = $strings[$aRawVal]
                    } elseif ($aType -eq 0x03) {  # TYPE_STRING
                        if ($aData -lt $strings.Count) { $value = $strings[$aData] }
                    } elseif ($aType -eq 0x01) {  # TYPE_REFERENCE
                        $value = "@0x$($aData.ToString('X8'))"
                    } elseif ($aType -eq 0x04) {  # TYPE_FLOAT
                        $value = [BitConverter]::ToSingle($bytes, $ap + 16).ToString([Globalization.CultureInfo]::InvariantCulture)
                    } elseif ($aType -eq 0x10) {  # TYPE_INT_DEC
                        $value = [string]$aData
                    } elseif ($aType -eq 0x11) {  # TYPE_INT_HEX
                        $value = "0x$($aData.ToString('X'))"
                    } elseif ($aType -eq 0x12) {  # TYPE_INT_BOOLEAN
                        $value = if ($aData -ne 0) { "true" } else { "false" }
                    }

                    if ($null -ne $value) {
                        $escaped = $value -replace '&', '&amp;' -replace '<', '&lt;' -replace '>', '&gt;' -replace '"', '&quot;'
                        [void]$attrSb.Append(" $aname=`"$escaped`"")
                    }
                }
                [void]$xml.Append("<$tagName$($attrSb.ToString())>")
            }
            0x0103 {  # END_ELEMENT
                $nameIdx = [BitConverter]::ToUInt32($bytes, $pos + 20)
                [void]$xml.Append("</$($strings[$nameIdx])>")
            }
        }
        $pos += $chunkSize
    }

    return $xml.ToString()
}

# ---------------------------------------------------------------- 主流程

if (-not (Test-Path $OutputDir)) {
    New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
}

$files = Get-ChildItem $SourceDir -Filter "*.xml"
Write-Host "发现 $($files.Count) 个图标，开始转换..." -ForegroundColor Cyan

$ok = 0
$fail = 0
$names = @()

foreach ($f in $files) {
    # Android drawable 资源名必须小写、只允许 a-z0-9_
    $base = $f.BaseName.ToLowerInvariant()

    # 特殊映射：保留语义（这些名字在代码里会用到）
    $mapped = switch ($base) {
        "picture" { "ic_file_picture" }
        "video" { "ic_file_video" }
        "music" { "ic_file_music" }
        "unknown" { "ic_file_unknown" }
        "package" { "ic_file_package" }
        "theme" { "ic_file_theme" }
        "contacts" { "ic_file_contacts" }
        default { "ic_file_$base" }
    }
    # 资源名里不能有非法字符
    $mapped = ($mapped -replace '[^a-z0-9_]', '_')

    try {
        $xmlText = Read-Axml -Path $f.FullName
        # 补上 XML 声明与换行（AAPT 输出是一行）
        $pretty = $xmlText -replace '><', ">`n<"
        $content = @"
<?xml version="1.0" encoding="utf-8"?>
$pretty
"@
        $outPath = Join-Path $OutputDir "$mapped.xml"
        [System.IO.File]::WriteAllText($outPath, $content, (New-Object System.Text.UTF8Encoding($false)))
        $ok++
        $names += $mapped
    } catch {
        Write-Host "  失败 $($f.Name): $($_.Exception.Message)" -ForegroundColor Yellow
        $fail++
    }
}

Write-Host ""
Write-Host "转换完成：成功 $ok 个，失败 $fail 个" -ForegroundColor Green
Write-Host "输出目录：$OutputDir"

# 生成 Kotlin 映射表（供代码里按扩展名查图标）
$mapFile = "D:\Android\Code\Omni\core\src\main\kotlin\com\ashcrest\omni\core\ui\icon\FileFormatIcons.kt"
$mapDir = Split-Path $mapFile -Parent
if (-not (Test-Path $mapDir)) { New-Item -ItemType Directory -Force -Path $mapDir | Out-Null }

$entries = $files | ForEach-Object {
    $n = ($_.BaseName.ToLowerInvariant() -replace '[^a-z0-9]', '_')
    "    `"$n`" to R.drawable.ic_file_$n,"
}

Write-Host "图标资源已生成，接下来生成 Kotlin 映射表..." -ForegroundColor Cyan
