const test = require('node:test');
const assert = require('node:assert/strict');
const { randomBytes } = require('node:crypto');
const { setup, page, deferred } = require('./helpers.cjs');

test('encrypted Unicode passwords round trip with the server SM2 wire format', () => {
  const encrypt = require('../miniprogram/vendor/sm2');
  const sm2 = require('sm-crypto').sm2;
  const key = sm2.generateKeyPairHex();
  const bytes = encrypt('测试Password!29', key.publicKey, Uint8Array.from(randomBytes(64)).buffer);
  const hex = Buffer.from(bytes).toString('hex');
  assert.ok(hex.startsWith('04'));
  assert.equal(sm2.doDecrypt(hex.slice(2), key.privateKey, 1), '测试Password!29');
  assert.throws(() => encrypt('secret', key.publicKey, new ArrayBuffer(0)), /随机数/);
});

test('native crypto module runs without Node crypto, DOM or global WebCrypto', () => {
  const vm = require('node:vm');
  const fs = require('node:fs');
  const scope = { module: { exports: {} }, Uint8Array, ArrayBuffer };
  vm.runInNewContext(fs.readFileSync(require.resolve('../miniprogram/vendor/sm2'), 'utf8'), scope);
  const key = require('sm-crypto').sm2.generateKeyPairHex();
  assert.ok(scope.module.exports('password', key.publicKey, Uint8Array.from(randomBytes(64)).buffer).byteLength > 97);
});

test('content adapters preserve IDs, page metadata, media origins and facet types', () => {
  setup(undefined, { apiBase: 'https://cms.example.test' });
  const c = require('../miniprogram/utils/content');
  assert.equal(c.article({ id: '9223372036854775807', title: 'A &amp; B' }).id, '9223372036854775807');
  assert.equal(c.absoluteUrl('/uploads/image.png'), 'https://cms.example.test/uploads/image.png');
  assert.equal(c.absoluteUrl('javascript:alert(1)'), '');
  const result = c.article({ id: '1', highlightTitle: '<em>新闻</em><script>text</script>' });
  assert.equal(result.titleNodes[0].children[0].text, '新闻');
  assert.ok(result.titleNodes.every((node) => node.name === 'span'));
  assert.match(c.richText('<p>正文</p><img src="/uploads/a.png" width="800">'), /max-width:100%/);
  assert.equal(c.pageData({ content: [{ id: '1' }], page: { totalPages: '2' } }, 1, 10).hasMore, true);
  assert.equal(c.pageData({ content: [], page: { totalPages: '2' } }, 2, 10).hasMore, false);
  assert.throws(() => c.pageData({}, 1, 10));
  assert.deepEqual(
    c.facetQuery([{ field: { code: 'type', dataType: 'number' } }, { field: { code: 'language', dataType: 'string' } }], {
      type: '0',
      language: 'zh',
    }),
    { 'Q_ArrayEQ_@articleExt-mainsJson$typeKey_Int': '0', 'Q_ArrayEQ_@articleExt-mainsJson$languageKey': 'zh' },
  );
});

test('filter changes discard old responses and failed pagination retries the same page', async () => {
  setup();
  const { loadList } = require('../miniprogram/utils/page');
  const p = page('search');
  const slow = deferred();
  const old = loadList(p, true, () => slow.promise);
  await loadList(p, true, async () => ({ content: [{ id: 'new' }], page: { totalPages: '3' } }));
  slow.resolve({ content: [{ id: 'old' }] });
  await old;
  assert.equal(p.data.items[0].id, 'new');
  let requested;
  await loadList(p, false, async (number) => {
    requested = number;
    throw new Error('offline');
  });
  assert.equal(requested, 2);
  assert.equal(p.data.pageNumber, 1);
  assert.equal(p.data.items.length, 1);
  await loadList(p, false, async (number) => {
    assert.equal(number, 2);
    return { content: [{ id: 'new' }, { id: 'second' }], page: { totalPages: '2' } };
  });
  assert.equal(p.data.items.length, 2);
  assert.equal(p.data.hasMore, false);
});

test('navigation handles CMS slugs, large IDs, external origins and safe login destinations', () => {
  const { navigations } = setup(undefined, { apiBase: 'https://cms.example.test' });
  const nav = require('../miniprogram/utils/navigation');
  nav.openLink('/article/9223372036854775807-a-title');
  nav.openLink('/channel/news');
  nav.openLink('https://cms.example.test.evil.example/article/1');
  nav.afterLogin('https://evil.example');
  assert.deepEqual(navigations, [
    '/pages/article/index?id=9223372036854775807',
    '/pages/channel/index?slug=news',
    'clipboard:https://cms.example.test.evil.example/article/1',
    '/pages/member/index',
  ]);
});
