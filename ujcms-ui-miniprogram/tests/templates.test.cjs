const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const { wxmlToJs } = require('miniprogram-compiler');
const { root, setup, page } = require('./helpers.cjs');

test('compiled native templates render all page states with valid event handlers', () => {
  setup();
  const warnings = [];
  const renderer = vm.runInNewContext('(function(global){' + wxmlToJs(root) + '})(global)', {
    window: {},
    global: {},
    console: { log() {}, warn: (...args) => warnings.push(args.join(' ')), error: (...args) => warnings.push(args.join(' ')) },
  });
  const common = {
    loading: false,
    ready: true,
    enabled: true,
    error: '',
    site: { name: '测试站' },
    channels: [{ id: '1', name: '新闻' }],
    items: [{ id: '9223372036854775807', title: '内容', text: '正文', replied: true }],
    focus: [{ id: '1', image: '/image.png', title: '焦点' }],
    hot: [{ id: '1' }],
    channel: { id: '1', name: '新闻', type: 1 },
    children: [{ id: '2', name: '子栏目' }],
    groups: [{ code: 'type', field: { code: 'type', name: '分类' }, dicts: [{ id: '3', value: '0', name: '选项' }] }],
    article: {
      id: '1',
      title: '文章',
      date: '2026-11-11',
      channel: { name: '新闻' },
      video: '/a.mp4',
      audio: '/a.mp3',
      tags: [{ id: '1', name: '标签' }],
    },
    body: '<p>正文</p>',
    images: [{ url: '/a.jpg' }],
    files: [{ url: '/a.pdf', name: '附件' }],
    previous: { id: '2', title: '上一篇' },
    next: { id: '3', title: '下一篇' },
    related: [{ id: '4' }],
    message: { title: '问题', text: '正文', replied: true, replyText: '回复' },
    types: [{ id: '1', name: '咨询' }],
    typesIndex: 0,
    registerEnabled: true,
    messageEnabled: true,
    captchaRequired: true,
    searched: true,
  };
  function validate(node, definition) {
    if (!node || typeof node !== 'object') return;
    for (const [key, value] of Object.entries(node.attr || {})) {
      if (/^(bind|catch)/.test(key)) assert.equal(typeof definition[value], 'function', 'Missing event handler: ' + value);
    }
    (node.children || []).forEach((child) => validate(child, definition));
  }
  const names = require('../miniprogram/app.json').pages.map((route) => route.split('/')[1]);
  for (const name of names) {
    const definition = page(name);
    const render = renderer('pages/' + name + '/index.wxml');
    for (const variant of [
      {},
      { error: '请求失败', loading: false },
      { challenge: true },
      { changePassword: true },
      { verifyMode: 3 },
      { completed: true },
      { user: { username: '会员' } },
      { loginRequired: true },
      { single: true },
      { channel: { type: 3 } },
    ]) {
      const tree = render({ ...definition.data, ...common, ...variant });
      assert.equal(tree.tag, 'wx-page');
      validate(tree, definition);
    }
  }
  assert.deepEqual(warnings, []);
});
