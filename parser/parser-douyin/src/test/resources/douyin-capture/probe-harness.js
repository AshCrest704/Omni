// 用 Node 的 vm 模块在模拟 DOM 环境里跑注入脚本，验证三件事：
// 1. 脚本语法合法（能编译）
// 2. 各种页面状态下返回的判定协议正确
// 3. 验证码动画不会被误当成作品（__vid 绑定校验）
const fs = require('fs');
const vm = require('vm');
const path = require('path');

const dir = __dirname;
const probeSource = fs.readFileSync(path.join(dir, 'probe.generated.js'), 'utf8');
const TARGET = '7696865347672319930';

// ---- 极简 DOM 模拟：只实现脚本实际用到的 API ----
function makeElement(tag, props = {}) {
  const element = {
    tagName: tag.toUpperCase(),
    innerText: props.innerText || '',
    textContent: props.textContent || '',
    id: props.id || '',
    role: props.role || '',
    className: props.className || '',
    src: props.src || '',
    currentSrc: props.src || '',
    readyState: 1,
    videoWidth: props.videoWidth || 0,
    videoHeight: props.videoHeight || 0,
    duration: props.duration || 0,
    children: [],
    _style: props.style || {},
    getBoundingClientRect() {
      const s = this._style;
      return {width: s.width || 0, height: s.height || 0, top: 0, left: 0};
    },
    getAttribute(name) { return this[name] || null; },
    querySelectorAll() { return []; },
  };
  return element;
}

function makeWindow(scenario) {
  const bodyChildren = [];
  const document = {
    title: '抖音',
    body: makeElement('body'),
    documentElement: makeElement('html'),
    head: makeElement('head'),
    getElementById(id) {
      if (id === 'RENDER_DATA' && scenario.renderData) {
        return makeElement('script', {id: 'RENDER_DATA', textContent: scenario.renderData});
      }
      return null;
    },
    querySelector(selector) {
      if (selector === 'h1') return makeElement('h1', {innerText: '页面标题'});
      return null;
    },
    querySelectorAll(selector) {
      if (selector === 'video') return bodyChildren.filter((e) => e.tagName === 'VIDEO');
      // 验证码/登录弹窗：按 selector 里出现的关键字命中
      const matched = [];
      for (const element of bodyChildren) {
        const marks = [element.id, element.role, element.className].join(' ').toLowerCase();
        if (selector.includes('captcha') && marks.includes('captcha')) matched.push(element);
        if (selector.includes('login-panel') && marks.includes('login')) matched.push(element);
        if (selector.includes('role="dialog"') && element.role === 'dialog') matched.push(element);
      }
      return matched;
    },
    addEventListener() {},
    createElement(tag) { return makeElement(tag); },
  };
  document.body.appendChild = (element) => bodyChildren.push(element);

  const location = {
    href: scenario.href,
    pathname: new URL(scenario.href).pathname,
    search: new URL(scenario.href).search,
  };
  const window = {
    location,
    document,
    navigator: {userAgent: 'test'},
    fetch: () => Promise.reject(new Error('no network in test')),
    XMLHttpRequest: function () {},
    Node: function () {},
    getComputedStyle: (element) => ({
      display: 'block',
      visibility: 'visible',
      opacity: '1',
      ...element._style,
    }),
    URL,
    URLSearchParams,
    JSON,
    Date,
    Math,
    Number,
    String,
    Object,
    Array,
    Boolean,
    isFinite,
    decodeURIComponent,
    encodeURIComponent,
    console,
    WeakSet,
    Error,
    RegExp,
    setTimeout,
  };
  window.window = window;
  window.globalThis = window;
  return {window, document, bodyChildren};
}

function runScenario(name, scenario, repeat = 3) {
  const {window, bodyChildren} = makeWindow(scenario);
  for (const element of scenario.elements || []) bodyChildren.push(element);
  if (scenario.globals) {
    for (const [key, value] of Object.entries(scenario.globals)) window[key] = value;
  }
  const sandbox = vm.createContext(window);
  let script;
  try {
    script = new vm.Script(probeSource, {filename: 'probe.js'});
  } catch (e) {
    return {name, syntaxError: String(e)};
  }
  const results = [];
  for (let i = 0; i < repeat; i++) {
    try {
      results.push(script.runInContext(sandbox));
    } catch (e) {
      results.push({threw: String(e)});
    }
  }
  return {name, results};
}

// ---- 场景 ----
const scenarios = [];

// 1) 正常作品页：_ROUTER_DATA 带目标作品 + 多档清晰度 + 图集字段
const normalItem = {
  aweme_id: TARGET,
  desc: '目标作品',
  create_time: 1730000000,
  author: {nickname: '作者'},
  video: {
    duration: 5500,
    width: 1080,
    height: 1920,
    play_addr: {url_list: ['https://v3-web.douyinvod.com/aaa/video.mp4'], width: 1080, height: 1920},
    bit_rate: [
      {bit_rate: 5000, gear_name: '1080p', width: 1080, height: 1920, fps: 30, is_h265: true,
        play_addr: {url_list: ['https://v26-web.douyinvod.com/hi.mp4'], width: 1080, height: 1920}},
      {bit_rate: 2000, gear_name: '720p', width: 720, height: 1280,
        play_addr: {url_list: ['https://v3-web.douyinvod.com/lo.mp4'], width: 720, height: 1280}},
    ],
    cover: {url_list: ['https://p3-sign.douyinpic.com/cover.jpeg']},
  },
  music: {title: '背景音乐', play_url: {url_list: ['https://lf3.douyin.com/music.mp3']}},
};
const wrongItem = {
  aweme_id: '1111111111111111',
  desc: '别的作品',
  video: {play_addr: {url_list: ['https://x/wrong.mp4']}},
};
const routerData = {
  loaderData: {
    'video_(id)/page': {
      videoInfoRes: {item_list: [normalItem, wrongItem]},
    },
  },
};

scenarios.push({
  name: 's1-normal',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    globals: {_ROUTER_DATA: routerData},
  },
});

// 2) 验证码页（滑块）
scenarios.push({
  name: 's2-challenge',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    elements: [makeElement('div', {id: 'captcha', innerText: '请完成下列验证后继续', style: {width: 300, height: 200}})],
  },
});

// 3) 登录墙
scenarios.push({
  name: 's3-auth',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    elements: [makeElement('div', {role: 'dialog', innerText: '请先登录，登录后观看', style: {width: 300, height: 100}})],
  },
});

// 4) 空页面
scenarios.push({
  name: 's4-empty',
  scenario: {href: `https://www.douyin.com/video/${TARGET}`},
});

// 5) 验证码 + 全屏 video（__vid 不等于 target）→ 必须 CHALLENGE_REQUIRED，不能当作品
scenarios.push({
  name: 's5-challenge-fake-video',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    elements: [
      makeElement('div', {id: 'captcha', innerText: '请完成下列验证后继续', style: {width: 300, height: 200}}),
      makeElement('video', {src: 'https://cdn.test/animation.mp4?__vid=9999999999999999', style: {width: 1000, height: 1800}}),
    ],
  },
});

// 6) 无数据但 DOM 里的 video 带 __vid === target → 允许 DOM 兜底
scenarios.push({
  name: 's6-dom-vid-match',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    elements: [makeElement('video', {src: `https://cdn.test/real.mp4?__vid=${TARGET}`, style: {width: 1000, height: 1800}})],
  },
});

// 7) 无数据、DOM 里有 video 但既无 __vid 也无已知 items → 必须拒绝（验证码动画防御）
scenarios.push({
  name: 's7-dom-unbound',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    elements: [makeElement('video', {src: 'https://cdn.test/animation.mp4', style: {width: 1000, height: 1800}})],
  },
});

// 8) 页面没跳到目标作品（modal_id 是别的）→ DOM 兜底必须拒绝
scenarios.push({
  name: 's8-wrong-page',
  scenario: {
    href: 'https://www.douyin.com/?modal_id=1111111111111111',
    elements: [makeElement('video', {src: `https://cdn.test/real.mp4?__vid=${TARGET}`, style: {width: 1000, height: 1800}})],
  },
});

// 9) 图集作品
scenarios.push({
  name: 's9-images',
  scenario: {
    href: `https://www.douyin.com/note/${TARGET}`,
    globals: {
      _ROUTER_DATA: {item_list: [{
        aweme_id: TARGET, desc: '图文作品', author: {nickname: '图文作者'},
        images: [
          {url_list: ['https://p3-sign.douyinpic.com/a~tplv-dy-water.jpeg'], clip_type: 0},
          {url_list: ['https://p3-sign.douyinpic.com/b.jpeg', 'https://p9-sign.douyinpic.com/b.jpeg'], clip_type: 5,
            video: {play_addr: {url_list: ['https://v3-web.douyinvod.com/live.mp4']}}},
        ],
      }]},
    },
  },
});

// 10) RENDER_DATA（URL 编码）
scenarios.push({
  name: 's10-render-data',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    renderData: encodeURIComponent(JSON.stringify({loaderData: {page: {videoInfoRes: {item_list: [
      {aweme_id: TARGET, desc: 'RENDER_DATA 作品', video: {duration: 3000,
        play_addr: {url_list: ['https://v3-web.douyinvod.com/rd.mp4'], width: 720, height: 1280}}},
    ]}}}})),
  },
});

// 11) window 上的深层对象
scenarios.push({
  name: 's11-window-deep',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    globals: {
      __SOME_STATE__: {a: {b: {c: {item: {aweme_id: TARGET, desc: 'window 深层', video: {
        play_addr: {url_list: ['https://v3-web.douyinvod.com/deep.mp4'], width: 1080, height: 1920}}}}}}},
    },
  },
});

// 12) 只匹配 aweme_id 但 video 无可用地址 → 不能算命中
scenarios.push({
  name: 's12-no-address',
  scenario: {
    href: `https://www.douyin.com/video/${TARGET}`,
    globals: {_ROUTER_DATA: {item: {aweme_id: TARGET, desc: '空壳', video: {play_addr: {}}}}},
  },
});

// ---- 执行 ----
let failures = 0;
for (const {name, scenario} of scenarios) {
  const out = runScenario(name, scenario);
  console.log(`===== ${name} =====`);
  if (out.syntaxError) {
    console.log(`  SYNTAX ERROR: ${out.syntaxError}`);
    failures++;
    continue;
  }
  for (const result of out.results) {
    console.log(`  ${JSON.stringify(result).slice(0, 700)}`);
  }
  console.log('');
}

// ---- 断言 ----
function verdictOf(result) {
  if (!result || typeof result !== 'object') return 'NULL';
  if (result.ok === true) return 'FOUND';
  return String(result.reason || 'UNKNOWN');
}

const expectations = {
  's1-normal': 'FOUND',
  's2-challenge': 'CHALLENGE_REQUIRED',
  's3-auth': 'AUTH_REQUIRED',
  's4-empty': 'EMPTY',
  's5-challenge-fake-video': 'CHALLENGE_REQUIRED',
  's6-dom-vid-match': 'FOUND',
  's7-dom-unbound': 'EMPTY',
  's8-wrong-page': 'EMPTY',
  's9-images': 'FOUND',
  's10-render-data': 'FOUND',
  's11-window-deep': 'FOUND',
  's12-no-address': 'EMPTY',
};

console.log('===== 断言 =====');
for (const {name, scenario} of scenarios) {
  const out = runScenario(name, scenario);
  const actual = out.syntaxError ? 'SYNTAX_ERROR' : verdictOf(out.results[0]);
  const expected = expectations[name];
  const pass = actual === expected;
  if (!pass) failures++;
  console.log(`${pass ? 'PASS' : 'FAIL'}  ${name}: 期望 ${expected}, 实际 ${actual}`);
}

// s1 的细节断言：必须拿到目标作品的地址，且不能是 wrong.mp4
const normal = runScenario('s1-detail', scenarios[0].scenario).results[0];
if (normal && normal.ok) {
  const json = JSON.stringify(normal.item);
  const checks = [
    ['包含目标地址 hi.mp4', json.includes('hi.mp4')],
    ['包含备用档 lo.mp4', json.includes('lo.mp4')],
    ['不含别的作品 wrong.mp4', !json.includes('wrong.mp4')],
    ['aweme_id 正确', normal.item.aweme_id === TARGET],
    ['作者名正确', normal.item.author.nickname === '作者'],
    ['含封面', json.includes('cover.jpeg')],
    ['含音乐', json.includes('music.mp3')],
    ['码率档位 >= 2', normal.item.video.bit_rate.length >= 2],
  ];
  console.log('');
  console.log('===== s1 细节 =====');
  for (const [label, pass] of checks) {
    if (!pass) failures++;
    console.log(`${pass ? 'PASS' : 'FAIL'}  ${label}`);
  }
}

console.log('');
console.log(failures === 0 ? 'ALL PASS' : `FAILURES: ${failures}`);
process.exit(failures === 0 ? 0 : 1);
