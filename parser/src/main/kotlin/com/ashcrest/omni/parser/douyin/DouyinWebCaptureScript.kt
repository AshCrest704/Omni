package com.ashcrest.omni.parser.douyin

/**
 * 注入到 WebView 里的探测脚本（**纯 Kotlin 字符串拼接，可在 JVM 单测里直接断言**）。
 *
 * ## 脚本来源
 *
 * 思路照抄参考实现 OmniDownloader 的
 * `DouyinVideoBrowserScript.kt`（递归搜索 + 地址过滤 + `__vid` 绑定校验）
 * 与 `AndroidDouyinPageCapture.DOUYIN_PAGE_STATE`（验证码/登录墙识别）。
 *
 * ## 关键设计
 *
 * 1. **协议**：脚本被反复执行，返回 JSON 对象；`ok:true` 表示拿到数据，
 *    `terminal:true` 表示「不用再等了」；其余情况调用方继续轮询。
 *    这样「等多久、什么时候放弃」由 Kotlin 侧控制，脚本保持无状态。
 * 2. **递归搜索**带三重上限（深度 25 / 访问数 8192 / WeakSet 防环），
 *    防止页面里自引用的大对象把主线程拖死。
 * 3. **验证码动画防御**（最关键的一条）：抖音的滑块验证页会用一个铺满屏幕的
 *    `<video>` 播放验证动画。**页面地址正确不代表这个 video 属于目标作品**，
 *    所以从 DOM 兜底取地址时必须满足其一：
 *    - URL 里带 `__vid` 且等于目标作品 ID；
 *    - 该 URL 与已经从数据里找到的作品地址（`origin+pathname+video_id`）一致。
 *    否则宁可判「需要验证」也不能把验证动画当成作品去下载。
 * 4. **页面未跳对不认**：DOM 兜底先校验 `location.pathname` 的
 *    `/video/{id}` `/note/{id}` `/slides/{id}` 或 `modal_id` 参数 === 目标 ID。
 * 5. 所有跨域/敏感信息都不读：只读当前页面自己的对象，不发任何带凭据的第三方请求。
 *    唯一的自请求是同源 `/aweme/v1/web/aweme/detail/`（失败也无副作用）。
 */
internal object DouyinWebCaptureScript {

    /**
     * 生成探测脚本。
     *
     * @param targetId 目标作品 ID，必须通过 [DouyinConstants.VALID_ID] 校验
     *（脚本会被拼进 JS 字符串，非法 ID 可能造成注入）
     */
    fun probe(targetId: String): String {
        require(DouyinConstants.VALID_ID.matches(targetId)) { "非法的抖音作品 ID：$targetId" }
        return """
        (() => {
          const target = '$targetId';
          const state = window.__omniDyCapture || (window.__omniDyCapture = {item: null, scanned: null, lastScan: 0, fetching: 0, fetchedAt: 0});

          // ---------------------------------------------------------- 基础工具
          const http = value => {
            try {
              const url = new URL(value);
              return (url.protocol === 'https:' || url.protocol === 'http:') && !url.username && !url.password;
            } catch (_) { return false; }
          };
          const urls = node => {
            if (!node || typeof node !== 'object') return [];
            const list = node.url_list || node.urlList || node.download_url_list;
            return Array.isArray(list) ? list.filter(value => typeof value === 'string' && http(value)) : [];
          };
          const addresses = node => {
            if (!node || typeof node !== 'object') return [];
            return Object.keys(node)
              .filter(key => /^(play_addr|playAddr)/.test(key))
              .map(key => [key, node[key]])
              .filter(pair => pair[1] && typeof pair[1] === 'object');
          };
          const variants = video => [video].concat((video && (video.bit_rate || video.bitRateList)) || []);
          const hasPlayable = video => variants(video).some(variant => addresses(variant).some(pair => urls(pair[1]).length > 0));
          const imageList = item => (item && (item.images || (item.image_post_info && item.image_post_info.images))) || [];
          const matches = item => !!item && typeof item === 'object' &&
            String(item.aweme_id || item.awemeId || '') === target && (hasPlayable(item.video) || imageList(item).length > 0);

          // ---------------------------------------------------------- 递归搜索
          const search = (root, maxDepth, budget) => {
            if (!root || typeof root !== 'object') return null;
            const walk = (value, depth) => {
              if (!value || typeof value !== 'object' || depth > maxDepth || budget.left <= 0) return null;
              if (budget.seen.has(value)) return null;
              budget.seen.add(value);
              budget.left -= 1;
              if (matches(value)) return value;
              // 跳过 DOM 节点：它们数量巨大且永远不含作品数据
              if (typeof Node !== 'undefined' && value instanceof Node) return null;
              let children = null;
              try { children = Object.values(value); } catch (_) { return null; }
              for (let index = 0; index < children.length; index++) {
                const hit = walk(children[index], depth + 1);
                if (hit) return hit;
              }
              return null;
            };
            try { return walk(root, 0); } catch (_) { return null; }
          };

          // ---------------------------------------------------------- 数据来源
          const renderData = () => {
            try {
              const node = document.getElementById('RENDER_DATA');
              if (!node || !node.textContent) return null;
              return JSON.parse(decodeURIComponent(node.textContent));
            } catch (_) { return null; }
          };
          const fromGlobals = () => {
            const roots = [window._ROUTER_DATA, window.__INITIAL_STATE__, window.__PLAY_INFO__,
              window.SIGI_STATE, window.__DATA__, window.__NUXT__, renderData()];
            for (let index = 0; index < roots.length; index++) {
              const hit = search(roots[index], 25, {seen: new WeakSet(), left: 8192});
              if (hit) return hit;
            }
            return null;
          };
          // 兜底：扫一遍 window 自有属性（有预算上限，且每 2 秒最多一次）
          const scanWindow = () => {
            const budget = {seen: new WeakSet(), left: 6000};
            const skip = {window: 1, self: 1, top: 1, parent: 1, frames: 1, document: 1, location: 1,
              navigator: 1, history: 1, localStorage: 1, sessionStorage: 1, indexedDB: 1, caches: 1,
              performance: 1, screen: 1, external: 1, speechSynthesis: 1, visualViewport: 1, opener: 1,
              chrome: 1, globalThis: 1, customElements: 1, scheduler: 1};
            let keys = [];
            try { keys = Object.keys(window); } catch (_) { return null; }
            for (let index = 0; index < keys.length && budget.left > 0; index++) {
              const key = keys[index];
              if (skip[key] || key.indexOf('__omni') === 0) continue;
              let value = null;
              try { value = window[key]; } catch (_) { continue; }
              if (!value || typeof value !== 'object') continue;
              const hit = search(value, 10, budget);
              if (hit) return hit;
            }
            return null;
          };

          // ---------------------------------------------------------- <video> 兜底
          const playback = () => {
            let current = null;
            try {
              const matched = location.pathname.match(/\/(?:video|note|slides)\/(\d+)/);
              current = matched ? matched[1] : new URL(location.href).searchParams.get('modal_id');
            } catch (_) { current = null; }
            // 页面没跳到目标作品时，页面上任何 video 都与目标无关
            if (current !== target) return null;
            const players = Array.prototype.slice.call(document.querySelectorAll('video')).filter(player => {
              const box = player.getBoundingClientRect();
              return box.width > 0 && box.height > 0 && http(player.currentSrc || player.src || '');
            });
            players.sort((left, right) => {
              const a = left.getBoundingClientRect();
              const b = right.getBoundingClientRect();
              return b.width * b.height - a.width * a.height;
            });
            const keyOf = value => {
              try {
                const parsed = new URL(value);
                return parsed.origin + parsed.pathname + '|' + (parsed.searchParams.get('video_id') || '');
              } catch (_) { return ''; }
            };
            const known = state.item;
            const player = players.find(candidate => {
              const source = candidate.currentSrc || candidate.src;
              let bound = null;
              try { bound = new URL(source).searchParams.get('__vid'); } catch (_) { bound = null; }
              // ① 地址自带 __vid 且等于目标；② 与已找到的作品地址一致
              if (bound) return bound === target;
              if (!known) return false;
              return variants(known.video).some(variant => addresses(variant).some(pair =>
                urls(pair[1]).some(url => keyOf(url) === keyOf(source))));
            });
            if (!player) return null;
            const source = player.currentSrc || player.src;
            const heading = document.querySelector('h1');
            return {aweme_id: target, desc: (heading && heading.innerText) || document.title || '',
              video: {duration: isFinite(player.duration) ? Math.round(player.duration * 1000) : 0,
                play_addr: {url_list: [source], width: player.videoWidth || 0, height: player.videoHeight || 0}}};
          };

          // ---------------------------------------------------------- 页面状态
          const visible = element => {
            try {
              const box = element.getBoundingClientRect();
              const style = getComputedStyle(element);
              return box.width > 0 && box.height > 0 && style.display !== 'none' &&
                style.visibility !== 'hidden' && Number(style.opacity) > 0;
            } catch (_) { return false; }
          };
          const pageState = () => {
            let text = '';
            try {
              text = Array.prototype.slice.call(document.querySelectorAll(
                '[class*="captcha"],[id*="captcha"],[role="dialog"],[class*="login-panel"]'), 0, 32)
                .filter(visible).map(node => node.innerText || '').join(' ');
            } catch (_) { text = ''; }
            let captchaFrame = false;
            try {
              captchaFrame = Array.prototype.slice.call(
                document.querySelectorAll('iframe[src*="captcha"],iframe[src*="verifycenter"]')).some(visible);
            } catch (_) { captchaFrame = false; }
            if (captchaFrame || /请完成.{0,16}验证|拖动.{0,16}滑块|按住左边按钮|验证后继续/.test(text)) return 'challenge';
            if (/登录后.{0,12}观看|请先登录|登录后查看更多/.test(text)) return 'auth';
            try { if (/^\/(?:login|passport)\b/.test(location.pathname)) return 'auth'; } catch (_) { }
            return '';
          };

          // ---------------------------------------------------------- 自请求兜底
          // 同源详情请求：WebView 里带着页面 Cookie，比纯 HTTP 成功率高；
          // 失败也无副作用（4 秒一次，最多 3 次）。
          const requestDetail = () => {
            const now = Date.now();
            if (state.fetching >= 3 || now - state.fetchedAt < 4000) return;
            state.fetching += 1;
            state.fetchedAt = now;
            fetch('/aweme/v1/web/aweme/detail/?aid=6383&device_platform=webapp&aweme_id=' + target,
              {credentials: 'same-origin'})
              .then(response => response.ok ? response.json() : null)
              .then(data => {
                const hit = search(data, 25, {seen: new WeakSet(), left: 8192});
                if (hit) state.item = hit;
              })
              .catch(() => { });
          };

          // ---------------------------------------------------------- 输出整形
          const trimAddress = address => {
            if (!address || typeof address !== 'object') return null;
            const list = urls(address).slice(0, 8);
            if (!list.length) return null;
            const out = {url_list: list};
            if (typeof address.width === 'number') out.width = address.width;
            if (typeof address.height === 'number') out.height = address.height;
            if (typeof address.data_size === 'number') out.data_size = address.data_size;
            if (typeof address.bit_rate === 'number') out.bit_rate = address.bit_rate;
            return out;
          };
          const normalizeKey = key => key.replace(/^playAddr/, 'play_addr')
            .replace('H264', '_h264').replace('H265', '_h265');
          const trimVariant = variant => {
            if (!variant || typeof variant !== 'object') return null;
            const rate = {
              bit_rate: Number(variant.bit_rate || variant.bitRate || 0) || 0,
              gear_name: String(variant.gear_name || variant.gearName || ''),
              fps: Number(variant.fps || 0) || 0,
              width: Number(variant.width || 0) || 0,
              height: Number(variant.height || 0) || 0,
              codec_type: String(variant.codec_type || variant.codecType || ''),
              isH265: variant.isH265 === true || variant.is_h265 === true ||
                String(variant.isH265 || variant.is_h265 || '') === '1'
            };
            let filled = false;
            addresses(variant).forEach(pair => {
              const trimmed = trimAddress(pair[1]);
              if (!trimmed) return;
              rate[normalizeKey(pair[0])] = trimmed;
              filled = true;
            });
            return filled ? rate : null;
          };
          const trimImage = image => {
            if (!image || typeof image !== 'object') return null;
            const merged = [].concat(urls(image), urls(image.display_image), urls(image.download_image),
              urls(image.origin_image), urls(image.owner_watermark_image));
            const list = merged.filter((value, index) => merged.indexOf(value) === index).slice(0, 8);
            if (!list.length) return null;
            const out = {url_list: list};
            if (typeof image.clip_type === 'number') out.clip_type = image.clip_type;
            if (typeof image.live_photo_type === 'number') out.live_photo_type = image.live_photo_type;
            const live = image.video;
            if (live && typeof live === 'object') {
              const mapped = {};
              let filled = false;
              addresses(live).forEach(pair => {
                const trimmed = trimAddress(pair[1]);
                if (!trimmed) return;
                mapped[normalizeKey(pair[0])] = trimmed;
                filled = true;
              });
              if (filled) out.video = mapped;
            }
            return out;
          };
          // 只输出 DouyinMapper 认识的字段（它的候选 key 与这里一一对应）
          const finish = found => {
            const video = (found && found.video) || {};
            const rates = [];
            const signatures = {};
            variants(video).forEach(variant => {
              if (rates.length >= 32) return;
              const rate = trimVariant(variant);
              if (!rate) return;
              const signature = JSON.stringify(rate);
              if (signatures[signature]) return;
              signatures[signature] = 1;
              rates.push(rate);
            });
            const images = imageList(found).slice(0, 64).map(trimImage).filter(Boolean);
            const out = {
              aweme_id: target,
              desc: String(found.desc || ''),
              author: {nickname: String((found.author && found.author.nickname) || '')},
              create_time: Number(found.create_time || 0) || 0,
              video: {
                duration: Number(video.duration || found.duration || 0) || 0,
                width: Number(video.width || 0) || 0,
                height: Number(video.height || 0) || 0,
                bit_rate: rates
              }
            };
            if (rates.length) {
              const first = rates[0];
              const playAddress = first.play_addr || first.play_addr_h264 ||
                first.play_addr_265 || first.play_addr_bytevc1;
              if (playAddress) out.video.play_addr = playAddress;
            }
            const cover = trimAddress(video.cover) || trimAddress(video.origin_cover);
            if (cover) out.video.cover = cover;
            if (images.length) out.images = images;
            const music = found.music;
            if (music && typeof music === 'object') {
              const musicUrls = urls(music.play_url || music.playUrl).slice(0, 4);
              if (musicUrls.length) {
                out.music = {title: String(music.title || music.music_name || ''), play_url: {url_list: musicUrls}};
              }
            }
            return {ok: true, item: out};
          };

          // ---------------------------------------------------------- 主流程
          let item = state.item;
          if (!item) {
            item = fromGlobals();
            if (!item) {
              const now = Date.now();
              if (now - state.lastScan > 2000) {
                state.lastScan = now;
                state.scanned = scanWindow();
              }
              item = state.scanned;
            }
          }
          if (item) state.item = item;
          if (!item) item = playback();
          if (!item) requestDetail();
          if (item) {
            try { return finish(item); } catch (_) { state.item = null; }
          }
          const page = pageState();
          if (page === 'challenge') return {ok: false, reason: 'CHALLENGE_REQUIRED', terminal: true};
          if (page === 'auth') return {ok: false, reason: 'AUTH_REQUIRED', terminal: true};
          return {ok: false, reason: 'EMPTY', terminal: false};
        })()
        """.trimIndent()
    }
}
