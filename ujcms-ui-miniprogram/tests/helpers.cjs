const path = require('node:path');
const vm = require('node:vm');
const fs = require('node:fs');
const { createRequire } = require('node:module');
const { randomBytes } = require('node:crypto');
const root = path.resolve(__dirname, '../miniprogram');

function setup(handler = () => ({ statusCode: 200, data: {} }), overrides = {}) {
  for (const name of Object.keys(require.cache)) if (name.startsWith(root + path.sep)) delete require.cache[name];
  const storage = new Map();
  const calls = [];
  const navigations = [];
  global.wx = {
    getStorageSync: (key) => storage.get(key),
    setStorageSync: (key, value) => storage.set(key, value),
    removeStorageSync: (key) => storage.delete(key),
    request(options) {
      calls.push(options);
      Promise.resolve()
        .then(() => handler(options))
        .then(
          (response) => options.success(response),
          (error) => options.fail(error),
        );
    },
    getRandomValues(options) {
      options.success({ randomValues: Uint8Array.from(randomBytes(options.length)).buffer });
    },
    arrayBufferToBase64: (bytes) => Buffer.from(bytes).toString('base64'),
    stopPullDownRefresh() {},
    setNavigationBarTitle() {},
    showToast() {},
    navigateTo: (options) => navigations.push(options.url),
    redirectTo: (options) => navigations.push(options.url),
    switchTab: (options) => navigations.push(options.url),
    setClipboardData: (options) => navigations.push('clipboard:' + options.data),
  };
  Object.assign(require(path.join(root, 'config')), overrides);
  const api = require(path.join(root, 'utils/api'));
  return { api, calls, storage, navigations };
}
function page(name) {
  const filename = path.join(root, 'pages', name, 'index.js');
  let definition;
  vm.runInNewContext(
    fs.readFileSync(filename, 'utf8'),
    {
      require: createRequire(filename),
      Page(value) {
        definition = value;
      },
      wx: global.wx,
      getApp: () => global.getApp(),
      console,
      setInterval,
      clearInterval,
      Date,
      Promise,
      Set,
    },
    { filename },
  );
  const result = {
    ...definition,
    data: structuredClone(definition.data),
    setData(patch) {
      for (const [key, value] of Object.entries(patch)) {
        const keys = key.split('.');
        let target = this.data;
        for (const part of keys.slice(0, -1)) target = target[part];
        target[keys.at(-1)] = value;
      }
    },
    selectComponent() {
      return { answer: () => ({ captcha: 'human-answer', captchaToken: 'test-token' }), refresh() {} };
    },
  };
  return result;
}
function app() {
  const filename = path.join(root, 'app.js');
  let definition;
  vm.runInNewContext(
    fs.readFileSync(filename, 'utf8'),
    {
      require: createRequire(filename),
      App(value) {
        definition = value;
      },
      Promise,
    },
    { filename },
  );
  global.getApp = () => definition;
  return definition;
}
function deferred() {
  let resolve;
  const promise = new Promise((done) => {
    resolve = done;
  });
  return { promise, resolve };
}
const tick = () => new Promise((resolve) => setImmediate(resolve));
module.exports = { root, setup, page, app, deferred, tick };
