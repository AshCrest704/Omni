#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
AXML (Android 编译后的二进制 XML) -> 标准 vector drawable XML

素材库提供的是 AAPT2 编译产物（魔数 0x00080003），
Android Studio 与 vector 工具都读不了，必须先还原成纯文本 XML。
"""

import os
import struct
import sys

SRC = r"D:\Android\素材\Omni_grid"
DST = r"D:\Android\Code\Omni\core\src\main\res\drawable"

# AAPT 内置属性 id -> 名称（AXML 里 name 为空时靠这个还原）
ATTR_IDS = {
    0x01010403: "viewportWidth",
    0x01010404: "viewportHeight",
    0x01010405: "pathData",
    0x01010406: "fillAlpha",
    0x01010407: "strokeAlpha",
    0x01010408: "strokeWidth",
    0x01010409: "strokeColor",
    0x0101040A: "trimPathStart",
    0x0101040B: "trimPathEnd",
    0x0101040C: "trimPathOffset",
    0x0101040D: "strokeLineCap",
    0x0101040E: "strokeLineJoin",
    0x0101040F: "strokeMiterLimit",
    0x01010410: "fillType",
    0x0101011F: "width",
    0x01010120: "height",
    0x010100DD: "fillColor",
    0x0101021B: "alpha",
}

# 资源名映射：这些在代码里按语义引用，改成有意义的 ic_file_* 名字
# 枚举型属性的取值表：AAPT 把枚举编译成整数，写回 XML 时必须还原成字面量。
ENUM_ATTRS = {
    "fillType": {0: "nonZero", 1: "evenOdd"},
    "strokeLineCap": {0: "butt", 1: "round", 2: "square"},
    "strokeLineJoin": {0: "miter", 1: "round", 2: "bevel"},
}

SPECIAL = {
    # 「_phones」后缀 = 手机版图形（viewport 64、留白更大）
    "pdf_phones": "ic_file_pdf",
    "word_phones": "ic_file_doc",
    "xls_phones": "ic_file_xls",
    "ppt_phones": "ic_file_pptx",
    "txt_phones": "ic_file_txt",
    "picture_phones": "ic_file_picture",
    "video_phones": "ic_file_video",
    "musics": "ic_file_music",
    "default_phones": "ic_file_unknown",
    "apk_phones": "ic_file_apk",
    "zip_phones": "ic_file_zip",
    # 命名与旧库不同的格式
    "grid_ic_md": "ic_file_markdown",
    "number": "ic_file_numbers",
    "page": "ic_file_pages",
    "aazw3": "ic_file_azw3",
    "vcfs": "ic_file_contacts",
    "theme": "ic_file_theme",
}

def read_string_pool(buf, off):
    """解析字符串池，返回 (字符串列表, 池总长度)。"""
    ctype, hsize, size = struct.unpack_from("<HHI", buf, off)
    if ctype != 0x0001:
        raise ValueError("expect string pool at %d, got 0x%04x" % (off, ctype))
    string_count, style_count, flags, strings_start = struct.unpack_from("<IIII", buf, off + 8)
    is_utf8 = bool(flags & 0x100)

    offsets = struct.unpack_from("<%dI" % string_count, buf, off + hsize)
    base = off + strings_start
    out = []
    for o in offsets:
        p = base + o
        if is_utf8:
            # UTF-8 池：utf16 长度（1~2 字节） + utf8 长度（1~2 字节） + 数据
            n = buf[p]; p += 1
            if n & 0x80:
                n = ((n & 0x7F) << 8) | buf[p]; p += 1
            m = buf[p]; p += 1
            if m & 0x80:
                m = ((m & 0x7F) << 8) | buf[p]; p += 1
            out.append(buf[p:p + m].decode("utf-8", "replace"))
        else:
            n = struct.unpack_from("<H", buf, p)[0]; p += 2
            out.append(buf[p:p + n * 2].decode("utf-16-le", "replace"))
    return out, size


def axml_to_text(path):
    """把 AXML 还原成纯文本 vector drawable XML。"""
    with open(path, "rb") as f:
        buf = f.read()

    if len(buf) < 8 or buf[0:4] != b"\x03\x00\x08\x00":
        raise ValueError("not an AXML file")

    strings, sp_size = read_string_pool(buf, 8)

    pos = 8 + sp_size
    parts = []

    # 两遍扫描：先收集本文件里出现过的实色，供无法解析的颜色引用兜底。
    # 素材库个别图标（如 Xmind）混用了「直接色值」和「主题色引用」，
    # 引用在独立 drawable 里没有对应资源，只能用同文件的实色顶上。
    file_colors = []
    scan = pos
    while scan + 8 <= len(buf):
        ctype, hsize, size = struct.unpack_from("<HHI", buf, scan)
        if size <= 0:
            break
        if ctype == 0x0102:
            astart, asize, acount = struct.unpack_from("<HHH", buf, scan + 24)
            abase = scan + hsize + astart
            for i in range(acount):
                ap = abase + i * asize
                name_idx = struct.unpack_from("<I", buf, ap + 4)[0]
                dt = buf[ap + 15]
                dd = struct.unpack_from("<I", buf, ap + 16)[0]
                anm = strings[name_idx] if name_idx < len(strings) else ""
                if anm == "fillColor" and dt in (0x1C, 0x1D, 0x1E, 0x1F):
                    file_colors.append("#%08x" % dd if dt in (0x1D, 0x1F) else "#%06x" % (dd & 0xFFFFFF))
        scan += size
    fallback_color = file_colors[0] if file_colors else "#FF000000"

    while pos + 8 <= len(buf):
        ctype, hsize, size = struct.unpack_from("<HHI", buf, pos)
        if size <= 0:
            break

        if ctype == 0x0102:  # START_ELEMENT
            name_idx = struct.unpack_from("<I", buf, pos + 20)[0]
            attr_start, attr_size, attr_count = struct.unpack_from("<HHH", buf, pos + 24)
            tag = strings[name_idx] if name_idx < len(strings) else "?"

            attrs = []
            attr_map = {}
            abase = pos + hsize + attr_start
            for i in range(attr_count):
                ap = abase + i * attr_size
                ns_idx, name_idx2, raw_idx = struct.unpack_from("<III", buf, ap)
                dtype = buf[ap + 15]
                data = struct.unpack_from("<I", buf, ap + 16)[0]

                aname = strings[name_idx2] if name_idx2 < len(strings) else ""
                if not aname and data in ATTR_IDS:
                    aname = ATTR_IDS[data]
                if not aname:
                    continue

                # 取值：优先 raw 字符串引用，否则按类型解
                value = None
                if raw_idx != 0xFFFFFFFF and raw_idx < len(strings):
                    value = strings[raw_idx]
                elif dtype == 0x03 and data < len(strings):      # TYPE_STRING
                    value = strings[data]
                elif dtype == 0x01:                               # TYPE_REFERENCE
                    # 颜色/资源引用：素材库里个别图标（如 Xmind）用主题色引用。
                    # 直接写成 @0x... 会被 AAPT 拒绝（无法解析的资源 id）。
                    # 这里用「同文件已出现的实色」兜底，至少保证图标能渲染。
                    value = fallback_color if aname == "fillColor" else None
                elif dtype == 0x04:                               # TYPE_FLOAT
                    # 必须保留小数点：vector 的 viewportWidth/viewportHeight
                    # 在 AAPT 编译后是 float，若输出成 "40"（整数形态），
                    # 运行时 VectorGraphic 解析会报
                    # "tag requires viewportWidth > 0" 并崩溃。
                    f = struct.unpack_from("<f", buf, ap + 16)[0]
                    value = ("%g" % f)
                    if "." not in value and "e" not in value and "E" not in value:
                        value += ".0"
                elif dtype == 0x10:                               # TYPE_INT_DEC
                    value = str(data)
                elif dtype == 0x11:                               # TYPE_INT_HEX
                    value = "0x%x" % data
                elif dtype == 0x12:                               # TYPE_BOOL
                    value = "true" if data else "false"
                elif dtype == 0x1C:                               # TYPE_INT_COLOR_RGB8
                    value = "#%06x" % (data & 0xFFFFFF)
                elif dtype == 0x1D:                               # TYPE_INT_COLOR_ARGB8
                    value = "#%08x" % data
                elif dtype == 0x1E:                               # TYPE_INT_COLOR_RGB4
                    value = "#%06x" % (data & 0xFFFFFF)
                elif dtype == 0x1F:                               # TYPE_INT_COLOR_ARGB4
                    value = "#%08x" % data
                elif dtype == 0x05:                               # TYPE_DIMENSION
                    # 复用值：低 24 位是数值×256（radix 256），高 8 位是单位。
                    #
                    # **必须输出带单位的 dp**：vector 若缺 width/height，
                    # Compose 会拿 viewport 当 px 尺寸，与 Modifier.size(26.dp)
                    # 的比例冲突，绘制时报
                    # "Width and height must be greater than or equal to zero"。
                    _unit = (data >> 24) & 0xFF
                    _raw = (data & 0xFFFFFF) / 256.0
                    value = ("%gdp" % _raw) if _unit != 0x02 else ("%gsp" % _raw)
                # 枚举型属性：AAPT 编译成整数，但写回 XML 必须用枚举字面量，
                # 否则报 `'N' is incompatible with attribute X (attr) enum [...]`。
                if value is not None and aname in ENUM_ATTRS:
                    try:
                        value = ENUM_ATTRS[aname].get(int(value), value)
                    except (ValueError, TypeError):
                        pass

                if value is not None:
                    attr_map[aname] = value

            # ---- 导出工具污染修复：纯黑填充 + 描边的 path ----
            #
            # 素材源 SVG 里 logo 通常只有白色描边（fill: none）。
            # 导出 AXML 的工具把 `fill: none` 写成了 fillColor #000000，
            # 渲染时黑色实心裸露、白描边盖不住中线，与素材真实观感不符。
            # 识别特征：fillColor 纯黑且同时带 strokeColor —— 填充置透明，
            # 只保留描边，还原素材原设计。
            if tag == "path" and "strokeColor" in attr_map:
                fill = attr_map.get("fillColor")
                if fill is not None and fill.lower() in ("#000000", "#ff000000"):
                    attr_map["fillColor"] = "#00000000"

            # 按 AXML 原始属性顺序输出（attr_map 保留插入顺序）
            for aname, value in attr_map.items():
                esc = (value.replace("&", "&amp;").replace("<", "&lt;")
                            .replace(">", "&gt;").replace('"', "&quot;"))
                attrs.append('android:%s="%s"' % (aname, esc))

            if attrs:
                if tag == "vector":
                    parts.append(
                        '<vector xmlns:android="http://schemas.android.com/apk/res/android" %s>'
                        % " ".join(attrs)
                    )
                else:
                    parts.append("<%s %s>" % (tag, " ".join(attrs)))
            else:
                if tag == "vector":
                    parts.append(
                        '<vector xmlns:android="http://schemas.android.com/apk/res/android">'
                    )
                else:
                    parts.append("<%s>" % tag)


        elif ctype == 0x0103:  # END_ELEMENT
            name_idx = struct.unpack_from("<I", buf, pos + 20)[0]
            parts.append("</%s>" % (strings[name_idx] if name_idx < len(strings) else "?"))

        pos += size

    # 缩进排版：vector 根 + 缩进的 path 子元素
    out = ['<?xml version="1.0" encoding="utf-8"?>']
    depth = 0
    for p in parts:
        if p.startswith("</"):
            depth = max(0, depth - 1)
            out.append("    " * depth + p)
        else:
            out.append("    " * depth + p)
            if not p.endswith("/>"):
                depth += 1
    return "\n".join(out) + "\n"


def safe_name(base):
    """Android 资源名规范：小写、只允许 a-z0-9_。"""
    b = base.lower()
    if b in SPECIAL:
        return SPECIAL[b]
    return "ic_file_" + "".join(c if (c.isalnum() or c == "_") else "_" for c in b)


def main():
    if not os.path.isdir(DST):
        os.makedirs(DST)

    files = sorted(f for f in os.listdir(SRC) if f.lower().endswith(".xml"))
    ok = fail = 0
    generated = []

    for name in files:
        src = os.path.join(SRC, name)
        res = safe_name(os.path.splitext(name)[0])
        try:
            text = axml_to_text(src)
            with open(os.path.join(DST, res + ".xml"), "w", encoding="utf-8", newline="\n") as f:
                f.write(text)
            ok += 1
            generated.append(res)
        except Exception as e:
            print("  FAIL %-16s %s" % (name, e))
            fail += 1

    print("\nconverted %d ok, %d failed" % (ok, fail))
    print("output: %s" % DST)
    return 0 if fail == 0 else 1


if __name__ == "__main__":
    sys.exit(main())