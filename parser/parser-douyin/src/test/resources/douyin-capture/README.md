# 抖音注入脚本的离线验证

这里的两个文件**不是**单元测试（它们跑在 Node 里，不进 Gradle 测试流程），
而是「注入脚本在真实页面结构下到底会不会误判」的离线回归工具。

## 为什么需要它

`DouyinWebCaptureScript.probe()` 生成的 JS 是整个 WebView 方案的核心。
它最容易出错的地方不是「拿不到数据」，而是**拿错数据**：

- 抖音的滑块验证页会用一个铺满屏幕的 `<video>` 播放验证动画。
  页面地址是对的、video 元素存在、`currentSrc` 也是合法 http(s) ——
  只看这些条件就会把验证动画当成作品去下载。
- 页面可能把推荐位/上一个视频的数据留在全局对象里，
  `aweme_id` 不校验就会拿到别人的作品。

这两类误判在真机上表现为「下到一个几秒的黑屏视频」或「下到别的作品」，
极难定位。这个工具用 Node 的 `vm` 模块造一个最小 DOM，
把 12 种页面形态逐个喂给**当前源码里那份脚本**，逐一断言返回值。

## 怎么用

```powershell
# 1. 从 Kotlin 源码里提取 JS（脚本由 raw string 拼接，$targetId 是唯一插值）
$src = Get-Content "parser\parser-douyin\src\main\kotlin\com\ashcrest\omni\parser\douyin\DouyinWebCaptureScript.kt" -Raw -Encoding UTF8
$start = $src.IndexOf('return """')
$end = $src.IndexOf('""".trimIndent()', $start)
$js = $src.Substring($start + 13, $end - $start - 13) -replace '\$targetId', '7696865347672319930'
[System.IO.File]::WriteAllText("probe.generated.js", $js, (New-Object System.Text.UTF8Encoding($false)))

# 2. 跑断言
node probe-harness.js
```

脚本会自己读取同目录下的 `probe.generated.js`，不需要联网、不需要模拟器。
全部通过时最后一行是 `ALL PASS`，否则列出哪一条断言失败。

## 覆盖的页面形态

| 场景 | 期望 | 为什么重要 |
|---|---|---|
| `s1-normal` | `FOUND` | `_ROUTER_DATA` 里带目标作品 + 多档清晰度 |
| `s2-challenge` | `CHALLENGE_REQUIRED` | 滑块验证页 |
| `s3-auth` | `AUTH_REQUIRED` | 「登录后观看」登录墙 |
| `s4-empty` | `EMPTY` | 页面打开了但什么都没有 |
| `s5-challenge-fake-video` | `CHALLENGE_REQUIRED` | **验证码动画防御**：全屏 video 的 `__vid` 不是目标 |
| `s6-dom-vid-match` | `FOUND` | DOM 兜底的**正例**：`__vid === target` |
| `s7-dom-unbound` | `EMPTY` | DOM 兜底的反例：video 既无 `__vid` 也无已知地址 |
| `s8-wrong-page` | `EMPTY` | 页面没跳到目标作品（`modal_id` 是别的） |
| `s9-images` | `FOUND` | 图集 + 实况 |
| `s10-render-data` | `FOUND` | `RENDER_DATA`（URL 编码的 JSON） |
| `s11-window-deep` | `FOUND` | 数据藏在 `window` 上的陌生全局变量里 |
| `s12-no-address` | `EMPTY` | `aweme_id` 匹配但 `video` 里没有可用地址 |

`s1` 另有细节断言：必须拿到目标地址、必须不含别的作品的地址、
作者/封面/音乐/码率档位都要正确。

## 局限（诚实说明）

- 这是**模拟 DOM**，不是真实 WebView。它验证的是「脚本的判定逻辑」，
  不能验证「抖音当前页面结构是否还长这样」。
- 抖音随时可能改页面结构。真机出问题时，第一件事是把当时页面的
  `_ROUTER_DATA` / `window` 上相关对象 dump 出来，加成本文件里的一个场景。
- `requestDetail()`（同源 `/aweme/v1/` 自请求）在这个工具里不会真正发出去，
  只验证它不抛异常、不影响其它判定分支。
